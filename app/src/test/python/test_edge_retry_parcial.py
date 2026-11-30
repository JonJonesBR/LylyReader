import asyncio
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))
sys.path.insert(0, str(Path(__file__).parent))

try:
    import config_android as _config
    import core_processor_android as cpa
    import tts
    from mutagen.mp3 import MP3
    from orcamento_retry import OrcamentoRetry
    from fabricas_audio import mp3_falso, _TAMANHO_QUADRO
except ImportError:  # dependências de síntese ausentes no ambiente de teste
    tts = None
    cpa = None


# Em fabricas_audio.mp3_falso: MPEG-1 Layer III, 128 kbps, 44.1 kHz, 1152 amostras/quadro (~26,1224 ms/quadro).
_TICKS_POR_QUADRO = 1152 * 10_000_000 / 44100


def _audio_n_quadros(n_quadros: int, com_id3: bool = False, semente: int = 1) -> bytes:
    return mp3_falso(n_quadros * _TAMANHO_QUADRO, com_id3=com_id3, semente=semente)


@unittest.skipIf(tts is None, "módulos de síntese indisponíveis")
class EdgeRetryParcialTest(unittest.TestCase):
    def setUp(self):
        tts._limpar_edge_ipv4()
        tts.zerar_diagnostico_edge()

    def tearDown(self):
        tts._limpar_edge_ipv4()
        tts.zerar_diagnostico_edge()

    def test_falha_no_meio_refaz_apenas_restante_e_audio_final_fica_integro(self):
        texto = (
            "Primeira frase do bloco. "
            "Segunda frase do bloco. "
            "Terceira frase do bloco. "
            "Quarta frase do bloco."
        )
        chamadas = []
        # 10 quadros por frase (4170 bytes/frase) -> duração exata e previsível
        q_por_frase = 10
        dur_frase = round(q_por_frase * _TICKS_POR_QUADRO)

        class _CommunicateMeioFalha:
            def __init__(self, txt, voz, **_kwargs):
                self._txt = txt
                chamadas.append(txt)
                self._chamada = len(chamadas)

            async def stream(self):
                if self._chamada == 1:
                    # Entrega Frase 1 + Frase 2 completas (com ID3v2) e metade da Frase 3 + quadro truncado
                    yield {"type": "SentenceBoundary", "offset": 0, "duration": dur_frase, "text": "Primeira frase do bloco."}
                    yield {"type": "audio", "data": _audio_n_quadros(q_por_frase, com_id3=True, semente=1)}
                    yield {"type": "SentenceBoundary", "offset": dur_frase, "duration": dur_frase, "text": "Segunda frase do bloco."}
                    yield {"type": "audio", "data": _audio_n_quadros(q_por_frase, com_id3=False, semente=2)}
                    # Frase 3 começa, recebe só 4 quadros completos + 100 bytes truncados e cai
                    yield {"type": "SentenceBoundary", "offset": 2 * dur_frase, "duration": dur_frase, "text": "Terceira frase do bloco."}
                    yield {"type": "audio", "data": _audio_n_quadros(4, com_id3=False, semente=3) + b"\xff\xfb\x90\x00" + b"\x01" * 96}
                    raise asyncio.TimeoutError("queda simulada no meio")

                # Na 2ª chamada deve receber apenas as frases 3 e 4 (com ID3v2 próprio que precisa ser pulado na junção)
                yield {"type": "SentenceBoundary", "offset": 0, "duration": dur_frase, "text": "Terceira frase do bloco."}
                yield {"type": "audio", "data": _audio_n_quadros(q_por_frase, com_id3=True, semente=4)}
                yield {"type": "SentenceBoundary", "offset": dur_frase, "duration": dur_frase, "text": "Quarta frase do bloco."}
                yield {"type": "audio", "data": _audio_n_quadros(q_por_frase, com_id3=False, semente=5)}

        cache_salvo = {}
        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "bloco.mp3")
            with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateMeioFalha), \
                    mock.patch.object(tts.CACHE, "get", side_effect=lambda t, v, e: cache_salvo.get((t, v, e))), \
                    mock.patch.object(tts.CACHE, "put", side_effect=lambda t, v, e, b: cache_salvo.__setitem__((t, v, e), b)), \
                    mock.patch.object(_config, "wait_for_tts_slot", new=mock.AsyncMock()), \
                    mock.patch.object(tts.asyncio, "sleep", new=mock.AsyncMock()):
                ok = asyncio.run(
                    tts.converter_tts_bloco(texto, "pt-BR-ThalitaMultilingualNeural", saida, tentativas=3)
                )

            self.assertTrue(ok)
            self.assertEqual(2, len(chamadas))
            self.assertEqual(texto, chamadas[0])
            self.assertEqual("Terceira frase do bloco. Quarta frase do bloco.", chamadas[1])

            # Nenhum arquivo temporário/sidecar deve sobrar após concluir
            for suf in (".edge_part.mp3", ".edge_part.json", ".edge_try.mp3", ".edge_tmp.mp3"):
                self.assertFalse(os.path.exists(saida + suf))

            # Integridade MP3: exatamente 40 quadros completos (20 das frases 1-2 + 20 das frases 3-4), sem bytes truncados
            dados_finais = Path(saida).read_bytes()
            _offset, quadros = tts._mapear_quadros_mp3(dados_finais)
            self.assertEqual(40, len(quadros))
            self.assertEqual(len(dados_finais), quadros[-1][1])

            duracao_esperada_s = (40 * 1152) / 44100
            self.assertAlmostEqual(duracao_esperada_s, MP3(saida).info.length, places=2)

            # Cache gravado na chave do texto original completo
            self.assertIn((texto, "pt-BR-ThalitaMultilingualNeural", "edge:+0%:+0Hz"), cache_salvo)
            self.assertEqual(1, tts.obter_diagnostico_edge()["retomadas_parciais"])

    def test_retomada_entre_chamadas_e_multiplas_quedas_parciais(self):
        texto = "Um.\n\nDois.   Três. Quatro."
        chamadas = []
        q = 6
        dur = round(q * _TICKS_POR_QUADRO)

        class _CommunicateMultiQueda:
            def __init__(self, txt, voz, **_kwargs):
                chamadas.append(txt)
                self._n = len(chamadas)

            async def stream(self):
                if self._n == 1:
                    yield {"type": "SentenceBoundary", "offset": 0, "duration": dur, "text": "Um."}
                    yield {"type": "audio", "data": _audio_n_quadros(q, com_id3=False, semente=1)}
                    raise OSError("queda 1")
                if self._n == 2:
                    yield {"type": "SentenceBoundary", "offset": 0, "duration": dur, "text": "Dois."}
                    yield {"type": "audio", "data": _audio_n_quadros(q, com_id3=False, semente=2)}
                    # Frase 3 só recebeu metadata e áudio insuficiente -> NÃO deve ser marcada como concluída
                    yield {"type": "SentenceBoundary", "offset": dur, "duration": dur, "text": "Três."}
                    yield {"type": "audio", "data": _audio_n_quadros(2, com_id3=False, semente=9)}
                    raise asyncio.TimeoutError("queda 2")
                yield {"type": "SentenceBoundary", "offset": 0, "duration": dur, "text": "Três."}
                yield {"type": "audio", "data": _audio_n_quadros(q, com_id3=False, semente=3)}
                yield {"type": "SentenceBoundary", "offset": dur, "duration": dur, "text": "Quatro."}
                yield {"type": "audio", "data": _audio_n_quadros(q, com_id3=False, semente=4)}

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "bloco.mp3")
            with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateMultiQueda), \
                    mock.patch.object(tts.CACHE, "get", return_value=None), \
                    mock.patch.object(tts.CACHE, "put"), \
                    mock.patch.object(_config, "wait_for_tts_slot", new=mock.AsyncMock()), \
                    mock.patch.object(tts.asyncio, "sleep", new=mock.AsyncMock()):
                # 1ª chamada (como rodada inicial com 1 tentativa): falha após "Um.", não cria arquivo final
                ok1 = asyncio.run(tts.converter_tts_bloco(texto, "pt-BR-FranciscaNeural", saida, tentativas=1))
                self.assertFalse(ok1)
                self.assertFalse(os.path.exists(saida))

                # 2ª chamada (como rodada global): retoma de "Dois.   Três. Quatro.", cai após "Dois." e fecha na 3ª
                ok2 = asyncio.run(tts.converter_tts_bloco(texto, "pt-BR-FranciscaNeural", saida, tentativas=2))
                self.assertTrue(ok2)

            self.assertEqual([texto, "Dois.   Três. Quatro.", "Três. Quatro."], chamadas)
            dados_finais = Path(saida).read_bytes()
            _, quadros = tts._mapear_quadros_mp3(dados_finais)
            self.assertEqual(24, len(quadros))
            self.assertEqual(len(dados_finais), quadros[-1][1])

    def test_orcamento_retry_esgotado_interrompe_antes_da_proxima_tentativa_parcial(self):
        texto = "Frase inicial. Frase restante."
        chamadas = []
        q = 6
        dur = round(q * _TICKS_POR_QUADRO)
        agora = [100.0]

        orcamento = OrcamentoRetry(total_s=10.0, relogio=lambda: agora[0])
        orcamento.iniciar()

        class _CommunicateConsomeOrcamento:
            def __init__(self, txt, voz, **_kwargs):
                chamadas.append(txt)

            async def stream(self):
                yield {"type": "SentenceBoundary", "offset": 0, "duration": dur, "text": "Frase inicial."}
                yield {"type": "audio", "data": _audio_n_quadros(q, com_id3=False, semente=1)}
                # Simula o orçamento esgotando durante esta tentativa
                agora[0] = 115.0
                raise asyncio.TimeoutError("lento")

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "bloco.mp3")
            with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateConsomeOrcamento), \
                    mock.patch.object(tts.CACHE, "get", return_value=None), \
                    mock.patch.object(tts.CACHE, "put"), \
                    mock.patch.object(_config, "wait_for_tts_slot", new=mock.AsyncMock()), \
                    mock.patch.object(tts.asyncio, "sleep", new=mock.AsyncMock()) as sleep_mock:
                ok = asyncio.run(
                    tts.converter_tts_bloco(
                        texto, "pt-BR-FranciscaNeural", saida,
                        tentativas=4, orcamento_retry=orcamento,
                    )
                )

            self.assertFalse(ok)
            self.assertEqual(1, len(chamadas))
            sleep_mock.assert_not_awaited()
            self.assertFalse(os.path.exists(saida))

    def test_texto_diferente_ignora_sidecar_antigo(self):
        texto_original = "Frase A. Frase B."
        texto_sanitizado = "Frase A limpa. Frase B."
        q = 6
        dur = round(q * _TICKS_POR_QUADRO)
        chamadas = []

        class _Communicate:
            def __init__(self, txt, voz, **_kwargs):
                chamadas.append(txt)
                self._n = len(chamadas)

            async def stream(self):
                if self._n == 1:
                    yield {"type": "SentenceBoundary", "offset": 0, "duration": dur, "text": "Frase A."}
                    yield {"type": "audio", "data": _audio_n_quadros(q, com_id3=False, semente=1)}
                    raise OSError("queda")
                yield {"type": "audio", "data": _audio_n_quadros(q * 2, com_id3=False, semente=2)}

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "bloco.mp3")
            with mock.patch.object(tts.edge_tts, "Communicate", _Communicate), \
                    mock.patch.object(tts.CACHE, "get", return_value=None), \
                    mock.patch.object(tts.CACHE, "put"), \
                    mock.patch.object(_config, "wait_for_tts_slot", new=mock.AsyncMock()):
                ok1 = asyncio.run(tts.converter_tts_bloco(texto_original, "pt-BR-FranciscaNeural", saida, tentativas=1))
                self.assertFalse(ok1)
                ok2 = asyncio.run(tts.converter_tts_bloco(texto_sanitizado, "pt-BR-FranciscaNeural", saida, tentativas=1))
                self.assertTrue(ok2)

            self.assertEqual([texto_original, texto_sanitizado], chamadas)

    def test_cancelled_error_preserva_parcial_e_remove_try_mp3(self):
        texto = "Primeira frase. Segunda frase."
        q = 6
        dur = round(q * _TICKS_POR_QUADRO)
        chamadas = []

        class _CommunicateCancelado:
            def __init__(self, txt, voz, **_kwargs):
                chamadas.append(txt)
                self._n = len(chamadas)

            async def stream(self):
                if self._n == 1:
                    yield {"type": "SentenceBoundary", "offset": 0, "duration": dur, "text": "Primeira frase."}
                    yield {"type": "audio", "data": _audio_n_quadros(q, com_id3=False, semente=1)}
                    raise asyncio.CancelledError()
                yield {"type": "SentenceBoundary", "offset": 0, "duration": dur, "text": "Segunda frase."}
                yield {"type": "audio", "data": _audio_n_quadros(q, com_id3=False, semente=2)}

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "bloco.mp3")
            with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateCancelado), \
                    mock.patch.object(tts.CACHE, "get", return_value=None), \
                    mock.patch.object(tts.CACHE, "put"), \
                    mock.patch.object(_config, "wait_for_tts_slot", new=mock.AsyncMock()):
                with self.assertRaises(asyncio.CancelledError):
                    asyncio.run(tts.converter_tts_bloco(texto, "pt-BR-FranciscaNeural", saida, tentativas=2))

                self.assertTrue(os.path.exists(saida + ".edge_part.mp3"))
                self.assertTrue(os.path.exists(saida + ".edge_part.json"))
                self.assertFalse(os.path.exists(saida + ".edge_try.mp3"))
                self.assertFalse(os.path.exists(saida))

                # Chamada seguinte retoma apenas a segunda frase
                ok = asyncio.run(tts.converter_tts_bloco(texto, "pt-BR-FranciscaNeural", saida, tentativas=1))
                self.assertTrue(ok)
                self.assertEqual([texto, "Segunda frase."], chamadas)

    def test_bloco_curto_com_restante_vazio_nao_entra_em_loop_nem_chama_communicate_vazio(self):
        texto = "Curto."
        dur_curto = round(1 * _TICKS_POR_QUADRO)
        dur_ok = round(6 * _TICKS_POR_QUADRO)

        for erro in (asyncio.TimeoutError("timeout"), OSError("queda")):
            with self.subTest(erro=type(erro).__name__):
                chamadas = []

                class _CommunicateCurto:
                    def __init__(self, txt, voz, **_kwargs):
                        chamadas.append(txt)
                        self._n = len(chamadas)

                    async def stream(self):
                        if self._n == 1:
                            # 1 quadro = 417 bytes (<= 500), cobrindo 100% do texto curto
                            yield {"type": "SentenceBoundary", "offset": 0, "duration": dur_curto, "text": "Curto."}
                            yield {"type": "audio", "data": _audio_n_quadros(1, com_id3=False, semente=1)}
                            raise erro
                        yield {"type": "SentenceBoundary", "offset": 0, "duration": dur_ok, "text": "Curto."}
                        yield {"type": "audio", "data": _audio_n_quadros(6, com_id3=False, semente=2)}

                with tempfile.TemporaryDirectory() as tmp:
                    saida = os.path.join(tmp, "curto.mp3")
                    with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateCurto), \
                            mock.patch.object(tts.CACHE, "get", return_value=None), \
                            mock.patch.object(tts.CACHE, "put"), \
                            mock.patch.object(_config, "wait_for_tts_slot", new=mock.AsyncMock()), \
                            mock.patch.object(tts.asyncio, "sleep", new=mock.AsyncMock()):
                        ok = asyncio.run(
                            tts.converter_tts_bloco(texto, "pt-BR-FranciscaNeural", saida, tentativas=2)
                        )
                    self.assertTrue(ok)
                    # Nunca chama Communicate("") e refaz o texto completo após limpar o parcial curto
                    self.assertEqual([texto, texto], chamadas)

    def test_falha_entre_replaces_nao_duplica_frase(self):
        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "bloco.mp3")
            part_mp3, part_meta, _ = tts._caminhos_parciais_edge(saida)
            chave = tts._chave_parcial_edge("Um. Dois. Três.", "pt-BR-FranciscaNeural", "+0%", "+0Hz")
            fatia1 = _audio_n_quadros(4, com_id3=False, semente=1)
            fatia2 = _audio_n_quadros(4, com_id3=False, semente=2)

            self.assertTrue(tts._salvar_parcial_edge(part_mp3, part_meta, chave, 3, fatia1))

            orig_replace = os.replace

            def replace_falha_no_meta(src, dst):
                if dst == part_meta:
                    raise OSError("disco cheio no meta")
                orig_replace(src, dst)

            with mock.patch.object(tts.os, "replace", side_effect=replace_falha_no_meta):
                salvou = tts._salvar_parcial_edge(part_mp3, part_meta, chave, 9, fatia2)

            self.assertFalse(salvou)
            self.assertEqual(len(fatia1), os.path.getsize(part_mp3))
            self.assertEqual(3, tts._carregar_parcial_edge(part_mp3, part_meta, chave, 15))

            # Simula também queda abrupta (sem except) deixando bytes extras não confirmados no meta
            Path(part_mp3).write_bytes(fatia1 + fatia2)
            offset_carregado = tts._carregar_parcial_edge(part_mp3, part_meta, chave, 15)
            self.assertEqual(3, offset_carregado)
            self.assertEqual(len(fatia1), os.path.getsize(part_mp3))

    def test_sobra_apenas_de_pontuacao_finaliza_sem_chamar_communicate(self):
        texto = 'Primeira frase. "..."'
        q = 6
        dur = round(q * _TICKS_POR_QUADRO)
        chamadas = []

        class _CommunicatePontuacao:
            def __init__(self, txt, voz, **_kwargs):
                chamadas.append(txt)

            async def stream(self):
                yield {"type": "SentenceBoundary", "offset": 0, "duration": dur, "text": "Primeira frase."}
                yield {"type": "audio", "data": _audio_n_quadros(q, com_id3=False, semente=1)}
                raise asyncio.TimeoutError("queda após frase")

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "bloco.mp3")
            with mock.patch.object(tts.edge_tts, "Communicate", _CommunicatePontuacao), \
                    mock.patch.object(tts.CACHE, "get", return_value=None), \
                    mock.patch.object(tts.CACHE, "put"), \
                    mock.patch.object(_config, "wait_for_tts_slot", new=mock.AsyncMock()), \
                    mock.patch.object(tts.asyncio, "sleep", new=mock.AsyncMock()):
                ok = asyncio.run(tts.converter_tts_bloco(texto, "pt-BR-FranciscaNeural", saida, tentativas=3))

            self.assertTrue(ok)
            self.assertEqual(1, len(chamadas))
            _, quadros = tts._mapear_quadros_mp3(Path(saida).read_bytes())
            self.assertEqual(q, len(quadros))

        # Também testa NoAudioReceived quando o sidecar já tinha conteúdo válido e restou só pontuação
        class NoAudioReceived(Exception):
            pass

        with tempfile.TemporaryDirectory() as tmp:
            saida = os.path.join(tmp, "bloco_no_audio.mp3")
            part_mp3, part_meta, _ = tts._caminhos_parciais_edge(saida)
            chave = tts._chave_parcial_edge(texto, "pt-BR-FranciscaNeural", "+0%", "+0Hz")
            tts._salvar_parcial_edge(part_mp3, part_meta, chave, 15, _audio_n_quadros(q, com_id3=False, semente=1))

            # Simula cenário onde _restante_sem_fala não barrou antes e NoAudioReceived veio do Communicate
            class _CommunicateNoAudio:
                def __init__(self, txt, voz, **_kwargs):
                    pass

                async def stream(self):
                    raise NoAudioReceived("No audio received")
                    yield  # pragma: no cover

            with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateNoAudio), \
                    mock.patch.object(tts.CACHE, "get", return_value=None), \
                    mock.patch.object(tts.CACHE, "put"), \
                    mock.patch.object(_config, "wait_for_tts_slot", new=mock.AsyncMock()):
                # Entrada normal já finaliza sem chamar Communicate
                ok_direto = asyncio.run(tts.converter_tts_bloco(texto, "pt-BR-FranciscaNeural", saida, tentativas=1))
                self.assertTrue(ok_direto)

            # E forçando a entrada no loop (ex.: _restante_sem_fala False na entrada, True no except), NoAudioReceived finaliza
            tts._salvar_parcial_edge(part_mp3, part_meta, chave, 15, _audio_n_quadros(q, com_id3=False, semente=1))
            respostas_sem_fala = iter([False, False, True])
            with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateNoAudio), \
                    mock.patch.object(tts.CACHE, "get", return_value=None), \
                    mock.patch.object(tts.CACHE, "put"), \
                    mock.patch.object(tts, "_restante_sem_fala", side_effect=lambda _t: next(respostas_sem_fala)), \
                    mock.patch.object(_config, "wait_for_tts_slot", new=mock.AsyncMock()):
                ok_no_audio = asyncio.run(tts.converter_tts_bloco(texto, "pt-BR-FranciscaNeural", saida, tentativas=1))
                self.assertTrue(ok_no_audio)

    @unittest.skipIf(cpa is None, "core_processor_android indisponível")
    def test_propagacao_orcamento_retry_pelo_gather_no_core_processor(self):
        orcamentos_vistos = []

        async def _converter_falso(texto, voz, arquivo, *_a, **_k):
            orcamentos_vistos.append(tts._ORCAMENTO_RETRY_ATUAL.get())
            if len(orcamentos_vistos) == 1:
                return False  # falha na rodada inicial (sem orçamento ativo)
            with open(arquivo, "wb") as f:
                f.write(_audio_n_quadros(6, com_id3=False, semente=1))
            return True

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.object(cpa, "TEMP_DIR", tmp), \
                mock.patch.object(cpa, "garantir_temp_dir", lambda: None), \
                mock.patch.object(cpa, "converter_tts_auto", _converter_falso), \
                mock.patch.object(cpa, "obter_capa", lambda *_a, **_k: None), \
                mock.patch.object(cpa._config, "adicionar_historico", lambda *_a, **_k: None), \
                mock.patch.object(cpa, "_ORCAMENTO_RETRY_S", 30.0), \
                mock.patch.dict(cpa._config.CONFIG, {"motor_tts": "edge"}):
            res = asyncio.run(cpa.processar(
                "Texto curto de teste para propagação.", "pt-BR-FranciscaNeural",
                saida_mp3=os.path.join(tmp, "saida.mp3"),
            ))

        self.assertTrue(res.get("ok"), res)
        self.assertEqual(2, len(orcamentos_vistos))
        self.assertIsNone(orcamentos_vistos[0])
        self.assertIsInstance(orcamentos_vistos[1], OrcamentoRetry)
        self.assertIsNone(tts._ORCAMENTO_RETRY_ATUAL.get())


if __name__ == "__main__":
    unittest.main()
