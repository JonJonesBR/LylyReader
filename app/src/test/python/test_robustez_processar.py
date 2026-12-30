import asyncio
import json
import os
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))
sys.path.insert(0, str(Path(__file__).parent))

try:
    import core_processor_android as cpa
    from fabricas_audio import mp3_falso
except ImportError:  # dependências de conversão ausentes no ambiente de teste
    cpa = None

_TEXTO_LONGO = "Frase de teste para a conversão por blocos. " * 1200  # ~50 mil caracteres


async def _converter_mp3(texto, voz, arquivo, *_a, **_k):
    with open(arquivo, "wb") as f:
        f.write(mp3_falso(3000))
    return True


def _rodar(tmp, texto, voz, motor, extra=None):
    """Roda processar com a pasta de trabalho temporária e o motor indicado."""
    patches = [
        mock.patch.object(cpa, "TEMP_DIR", tmp),
        mock.patch.object(cpa, "garantir_temp_dir", lambda: None),
        mock.patch.object(cpa, "obter_capa", lambda *_a, **_k: None),
        mock.patch.object(cpa._config, "adicionar_historico", lambda *_a, **_k: None),
        mock.patch.dict(cpa._config.CONFIG, {"motor_tts": motor}),
    ]
    for p in patches:
        p.start()
    try:
        return asyncio.run(cpa.processar(texto, voz, saida_mp3=os.path.join(tmp, "saida.mp3"),
                                         **(extra or {})))
    finally:
        for p in reversed(patches):
            p.stop()


@unittest.skipIf(cpa is None, "módulos de conversão indisponíveis")
class JuncaoDiretaTest(unittest.TestCase):
    def test_livro_longo_nao_cria_copias_intermediarias(self):
        observados = []

        async def concatenar(arquivos, saida, *_a, **_k):
            observados.extend(Path(arquivos[0]).parent.iterdir())
            Path(saida).write_bytes(mp3_falso(3000))
            return True

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.object(cpa, "concatenar_grupo_com_pausa", concatenar), \
                mock.patch.object(cpa, "converter_tts_auto", _converter_mp3):
            resultado = _rodar(tmp, _TEXTO_LONGO, "supertonic-m1", "onnx")
        self.assertTrue(resultado["ok"])
        self.assertGreater(len(observados), 100)
        self.assertFalse(any(p.name.startswith("batch_") for p in observados))

    def test_cancelamento_da_corrotina_aguarda_o_fim_da_escrita(self):
        import tts
        entrou = threading.Event()
        saiu = threading.Event()

        def juntar(*args):
            entrou.set()
            limite = time.monotonic() + 5
            while not args[-1]() and time.monotonic() < limite:
                time.sleep(0.005)
            if args[-1]():
                saiu.set()
            raise tts.JuncaoCancelada()

        async def executar():
            tarefa = asyncio.create_task(tts.concatenar_grupo_com_pausa(["a", "b"], "c", estrito=True))
            self.assertTrue(await asyncio.to_thread(entrou.wait, 3))
            tarefa.cancel()
            with self.assertRaises(asyncio.CancelledError):
                await tarefa
            self.assertTrue(saiu.is_set())

        with mock.patch.object(tts, "_juntar_direto", juntar), mock.patch("tts.shutil.which", return_value=None):
            asyncio.run(executar())


@unittest.skipIf(cpa is None, "módulos de conversão indisponíveis")
class CancelamentoPosJuncaoTest(unittest.TestCase):
    _SENTINELA = b"mp3 de conversao anterior"

    def _temporarios_saida(self, tmp):
        return [nome for nome in os.listdir(tmp) if nome.startswith(".lyly-")]

    def _cancela_na_juncao(self, tmp, saida, existia_antes):
        progresso = []

        async def concatenar(arquivos, destino, *_a, **_k):
            self.assertNotEqual(os.path.abspath(destino), os.path.abspath(saida))
            with open(destino, "wb") as f:
                f.write(mp3_falso(3000))  # MP3 parcial, ainda sem ID3
            cpa.cancelar()
            return True

        if existia_antes:
            Path(saida).write_bytes(self._SENTINELA)
        with mock.patch.object(cpa, "concatenar_grupo_com_pausa", concatenar), \
                mock.patch.object(cpa, "converter_tts_auto", _converter_mp3):
            resultado = _rodar(
                tmp, "Texto curto de teste para o cancelamento.", "supertonic-m1", "onnx",
                extra={"progress_cb": lambda pct, msg: progresso.append((pct, msg))},
            )
        return resultado, progresso

    def test_mp3_parcial_criado_pela_execucao_e_apagado(self):
        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "saida.mp3")
            resultado, progresso = self._cancela_na_juncao(tmp, saida, existia_antes=False)
            self.assertFalse(resultado["ok"])
            self.assertFalse(os.path.exists(saida))
            self.assertEqual([], self._temporarios_saida(tmp))
            self.assertFalse(any(pct == 100 for pct, _ in progresso))

    def test_mp3_de_conversao_anterior_nao_e_apagado(self):
        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "saida.mp3")
            resultado, progresso = self._cancela_na_juncao(tmp, saida, existia_antes=True)
            self.assertFalse(resultado["ok"])
            self.assertEqual(self._SENTINELA, Path(saida).read_bytes())
            self.assertEqual([], self._temporarios_saida(tmp))
            self.assertFalse(any(pct == 100 for pct, _ in progresso))

    def test_falha_apos_gravar_parte_preserva_sentinela(self):
        progresso = []

        async def concatenar_falha(arquivos, destino, *_a, **_k):
            with open(destino, "wb") as f:
                f.write(b"parcial")
            return False

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "saida.mp3")
            Path(saida).write_bytes(self._SENTINELA)
            with mock.patch.object(cpa, "concatenar_grupo_com_pausa", concatenar_falha), \
                    mock.patch.object(cpa, "converter_tts_auto", _converter_mp3):
                resultado = _rodar(
                    tmp, "Texto curto de teste para falha parcial.", "supertonic-m1", "onnx",
                    extra={"progress_cb": lambda pct, msg: progresso.append((pct, msg))},
                )
            self.assertFalse(resultado["ok"])
            self.assertEqual(self._SENTINELA, Path(saida).read_bytes())
            self.assertEqual([], self._temporarios_saida(tmp))
            self.assertFalse(any(pct == 100 for pct, _ in progresso))

    def test_cancelamento_durante_id3_preserva_sentinela(self):
        progresso = []

        async def concatenar_ok(arquivos, destino, *_a, **_k):
            with open(destino, "wb") as f:
                f.write(mp3_falso(3000))
            return True

        def id3_cancela(destino, **_k):
            with open(destino, "ab") as f:
                f.write(b"id3-parcial")
            cpa.cancelar()

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "saida.mp3")
            Path(saida).write_bytes(self._SENTINELA)
            with mock.patch.object(cpa, "concatenar_grupo_com_pausa", concatenar_ok), \
                    mock.patch.object(cpa, "adicionar_metadados_e_capitulos_mp3", id3_cancela), \
                    mock.patch.object(cpa, "converter_tts_auto", _converter_mp3):
                resultado = _rodar(
                    tmp, "Texto curto de teste para cancelamento no ID3.", "supertonic-m1", "onnx",
                    extra={"progress_cb": lambda pct, msg: progresso.append((pct, msg))},
                )
            self.assertFalse(resultado["ok"])
            self.assertEqual(self._SENTINELA, Path(saida).read_bytes())
            self.assertEqual([], self._temporarios_saida(tmp))
            self.assertFalse(any(pct == 100 for pct, _ in progresso))

    def test_erro_na_troca_preserva_sentinela_e_remove_temporario(self):
        progresso = []

        async def concatenar_ok(arquivos, destino, *_a, **_k):
            with open(destino, "wb") as f:
                f.write(mp3_falso(3000))
            return True

        real_replace = os.replace

        def replace_falha_no_destino(src, dst):
            if os.path.abspath(dst) == os.path.abspath(saida):
                raise OSError("disco cheio")
            return real_replace(src, dst)

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "saida.mp3")
            Path(saida).write_bytes(self._SENTINELA)
            with mock.patch.object(cpa, "concatenar_grupo_com_pausa", concatenar_ok), \
                    mock.patch.object(cpa, "adicionar_metadados_e_capitulos_mp3", lambda *_a, **_k: None), \
                    mock.patch.object(cpa, "converter_tts_auto", _converter_mp3), \
                    mock.patch.object(cpa.os, "replace", side_effect=replace_falha_no_destino):
                resultado = _rodar(
                    tmp, "Texto curto de teste para erro na troca.", "supertonic-m1", "onnx",
                    extra={"progress_cb": lambda pct, msg: progresso.append((pct, msg))},
                )
            self.assertFalse(resultado["ok"])
            self.assertEqual(self._SENTINELA, Path(saida).read_bytes())
            self.assertEqual([], self._temporarios_saida(tmp))
            self.assertFalse(any(pct == 100 for pct, _ in progresso))

    def test_sucesso_publica_no_destino_uma_vez_e_remove_temporario(self):
        progresso = []
        novo_conteudo = mp3_falso(3000)

        async def concatenar_ok(arquivos, destino, *_a, **_k):
            with open(destino, "wb") as f:
                f.write(novo_conteudo)
            return True

        def id3_verifica(destino, **_k):
            # Antes de os.replace, o destino ainda mantém a sentinela.
            self.assertEqual(self._SENTINELA, Path(os.path.join(os.path.dirname(destino), "saida.mp3")).read_bytes())

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "saida.mp3")
            Path(saida).write_bytes(self._SENTINELA)
            with mock.patch.object(cpa, "concatenar_grupo_com_pausa", concatenar_ok), \
                    mock.patch.object(cpa, "adicionar_metadados_e_capitulos_mp3", id3_verifica), \
                    mock.patch.object(cpa, "converter_tts_auto", _converter_mp3), \
                    mock.patch.object(cpa.os, "replace", wraps=os.replace) as replace_spy:
                resultado = _rodar(
                    tmp, "Texto curto de teste para publicacao final.", "supertonic-m1", "onnx",
                    extra={"progress_cb": lambda pct, msg: progresso.append((pct, msg))},
                )
            self.assertTrue(resultado["ok"])
            self.assertEqual(saida, resultado["caminho"])
            self.assertEqual(novo_conteudo, Path(saida).read_bytes())
            self.assertEqual([], self._temporarios_saida(tmp))
            self.assertEqual(1, sum(1 for c in replace_spy.call_args_list if c.args[1] == saida))
            self.assertTrue(any(pct == 100 for pct, _ in progresso))

    def test_falha_no_historico_apos_publicacao_mantem_audio(self):
        novo_conteudo = mp3_falso(3000)

        async def concatenar_ok(arquivos, destino, *_a, **_k):
            with open(destino, "wb") as f:
                f.write(novo_conteudo)
            return True

        def historico_falha(*_a, **_k):
            raise RuntimeError("falha no historico")

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "saida.mp3")
            with mock.patch.object(cpa, "concatenar_grupo_com_pausa", concatenar_ok), \
                    mock.patch.object(cpa, "adicionar_metadados_e_capitulos_mp3", lambda *_a, **_k: None), \
                    mock.patch.object(cpa, "converter_tts_auto", _converter_mp3), \
                    mock.patch.object(cpa._config, "adicionar_historico", historico_falha):
                resultado = _rodar(
                    tmp, "Texto curto de teste para historico falhando.", "supertonic-m1", "onnx"
                )
            self.assertTrue(resultado["ok"])
            self.assertEqual(novo_conteudo, Path(saida).read_bytes())
            self.assertEqual([], self._temporarios_saida(tmp))


@unittest.skipIf(cpa is None, "módulos de conversão indisponíveis")
class CancelamentoNoInicioTest(unittest.TestCase):
    """O Python zera a marca de parada ao começar: um Cancelar dado logo antes só vale se o app o repetir."""

    def setUp(self):
        self.addCleanup(cpa._reset_cancelar)

    def _converter(self, tmp, progress_cb):
        with mock.patch.object(cpa, "converter_tts_auto", _converter_mp3):
            return _rodar(tmp, _TEXTO_LONGO, "supertonic-m1", "onnx", extra={"progress_cb": progress_cb})

    def test_cancelar_antes_do_inicio_para_e_apaga_quando_o_app_repete(self):
        with tempfile.TemporaryDirectory() as tmp:
            cpa.cancelar_e_descartar()
            resultado = self._converter(tmp, lambda _pct, _msg: cpa.cancelar_e_descartar())
            self.assertFalse(resultado["ok"])
            self.assertFalse(os.path.exists(cpa._job_dir(resultado["job"])))
            self.assertFalse(os.path.exists(os.path.join(tmp, "saida.mp3")))

    def test_cancelar_antigo_nao_derruba_a_proxima_conversao(self):
        with tempfile.TemporaryDirectory() as tmp:
            cpa.cancelar_e_descartar()
            resultado = self._converter(tmp, lambda _pct, _msg: None)
            self.assertTrue(resultado["ok"])


@unittest.skipIf(cpa is None, "módulos de conversão indisponíveis")
class ProgressoAtomicoEAgrupadoTest(unittest.TestCase):
    def test_salvar_progresso_nao_deixa_temporario_e_grava_json(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(cpa, "TEMP_DIR", tmp):
            jh = "0123456789abcdef"
            os.makedirs(cpa._job_dir(jh), exist_ok=True)
            cpa._salvar_progresso(jh, {2, 0, 1})
            pf = os.path.join(cpa._job_dir(jh), "progress.json")
            self.assertFalse(os.path.exists(pf + ".tmp"))
            with open(pf, encoding="utf-8") as f:
                self.assertEqual([0, 1, 2], json.load(f)["completed"])

    def test_gravacoes_sao_agrupadas_mas_a_final_e_completa(self):
        chamadas = []
        original = cpa._salvar_progresso

        def contar(jh, completed, duracoes=None, ajustes=None):
            chamadas.append(len(completed))
            original(jh, completed, duracoes, ajustes=ajustes)

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.object(cpa, "_salvar_progresso", contar), \
                mock.patch.object(cpa, "converter_tts_auto", _converter_mp3):
            resultado = _rodar(tmp, _TEXTO_LONGO, "supertonic-m1", "onnx")
        blocos = resultado["metricas"]["blocos_total"]
        self.assertGreater(blocos, 30)
        # Antes eram ~1 gravação por bloco; agora são agrupadas (mais forçadas no fim da síntese).
        self.assertLess(len(chamadas), blocos)
        self.assertEqual(blocos, chamadas[-1])


@unittest.skipIf(cpa is None, "módulos de conversão indisponíveis")
class ErroInesperadoNoBlocoTest(unittest.TestCase):
    def test_erro_inesperado_do_motor_vira_falha_e_o_retry_conclui(self):
        chamadas = {"n": 0}

        async def converter_falha_uma_vez(texto, voz, arquivo, *_a, **_k):
            chamadas["n"] += 1
            if chamadas["n"] == 1:
                raise RuntimeError("falha simulada do motor")
            return await _converter_mp3(texto, voz, arquivo)

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.object(cpa, "converter_tts_auto", converter_falha_uma_vez), \
                mock.patch.object(cpa, "concatenar_grupo_com_pausa", _concatenar_falso), \
                self.assertLogs(cpa.logger, level="ERROR"):
            resultado = _rodar(tmp, "Frase curta de teste.", "supertonic-m1", "onnx")
        self.assertTrue(resultado.get("ok"), resultado)
        self.assertGreaterEqual(chamadas["n"], 2)


@unittest.skipIf(cpa is None, "módulos de conversão indisponíveis")
class LimpezaDeVocabularioAposConversaoTest(unittest.TestCase):
    def tearDown(self):
        import text_normalizer
        text_normalizer.esquecer_vocabularios()
        cpa._reset_cancelar()

    def test_processar_libera_vocabulario_da_conversao_preservando_outros_livros(self):
        import text_normalizer
        text_normalizer.esquecer_vocabularios()
        text_normalizer.registrar_vocabulario("guiada", "casa lobo estrada")

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.object(cpa, "converter_tts_auto", _converter_mp3), \
                mock.patch.object(cpa, "concatenar_grupo_com_pausa", _concatenar_falso):
            resultado = _rodar(tmp, "Frase curta de teste com palavra exclusiva.", "supertonic-m1", "onnx")

        self.assertTrue(resultado.get("ok"), resultado)
        self.assertNotIn("conversao", text_normalizer._vocabularios)
        self.assertIn("guiada", text_normalizer._vocabularios)

    def test_processar_cancelado_tambem_libera_vocabulario_da_conversao(self):
        import text_normalizer
        text_normalizer.esquecer_vocabularios()
        text_normalizer.registrar_vocabulario("guiada", "casa lobo estrada")

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.object(cpa, "converter_tts_auto", _converter_mp3):
            resultado = _rodar(
                tmp, _TEXTO_LONGO, "supertonic-m1", "onnx",
                extra={"progress_cb": lambda _pct, _msg: cpa.cancelar_e_descartar()},
            )

        self.assertFalse(resultado.get("ok"))
        self.assertNotIn("conversao", text_normalizer._vocabularios)
        self.assertIn("guiada", text_normalizer._vocabularios)


async def _concatenar_falso(arquivos, saida, *_a, **_k):
    with open(saida, "wb") as f:
        f.write(mp3_falso(3000))
    return True


if __name__ == "__main__":
    unittest.main()
