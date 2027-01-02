import asyncio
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
    import audiobook_android as aa
    import audio_cache
    import config_android as cfg
    import tts
    from edge_loop_persistente import EdgeLoopPersistente
    from fabricas_audio import mp3_falso
except ImportError:  # dependências de síntese ausentes no ambiente de teste
    aa = None


@unittest.skipIf(aa is None, "módulos de síntese indisponíveis")
class EdgeLoopPersistenteTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        files_dir = os.path.join(self._tmp.name, "files")
        cache_dir = os.path.join(self._tmp.name, "cache")
        os.makedirs(files_dir, exist_ok=True)
        os.makedirs(cache_dir, exist_ok=True)
        self._estado_anterior = (
            tempfile.tempdir,
            cfg.FILES_DIR,
            cfg.CACHE_DIR,
            cfg.BASE_DIR,
            cfg.TEMP_DIR,
            cfg.CONFIG_FILE,
            cfg.HISTORICO_FILE,
            cfg.TEXTO_PRONTO,
            cfg.MOTOR_TTS_PADRAO,
            cfg.SEMAFORO_TTS,
            audio_cache.CACHE.DIR,
        )
        aa.init(files_dir, cache_dir)
        aa.encerrar_loop_edge()

    def tearDown(self):
        aa.encerrar_loop_edge()
        (
            tempfile.tempdir,
            cfg.FILES_DIR,
            cfg.CACHE_DIR,
            cfg.BASE_DIR,
            cfg.TEMP_DIR,
            cfg.CONFIG_FILE,
            cfg.HISTORICO_FILE,
            cfg.TEXTO_PRONTO,
            cfg.MOTOR_TTS_PADRAO,
            cfg.SEMAFORO_TTS,
            audio_cache.CACHE.DIR,
        ) = self._estado_anterior
        self._tmp.cleanup()

    def test_duas_chamadas_concorrentes_usam_mesmo_loop_sem_bound_to_different_event_loop(self):
        loops_vistos = []
        threads_vistas = []
        ativos = {"n": 0, "pico": 0}
        trava = threading.Lock()
        duas_dentro = threading.Event()

        class _CommunicateConcorrente:
            def __init__(self, txt, voz, **_k):
                self._txt = txt

            async def stream(self):
                loops_vistos.append(id(asyncio.get_running_loop()))
                threads_vistas.append(threading.current_thread().name)
                with trava:
                    ativos["n"] += 1
                    ativos["pico"] = max(ativos["pico"], ativos["n"])
                    if ativos["n"] >= 2:
                        duas_dentro.set()
                # Aguarda brevemente a 2ª chamada entrar para provar concorrência real no mesmo loop
                for _ in range(40):
                    if duas_dentro.is_set():
                        break
                    await asyncio.sleep(0.01)
                try:
                    yield {"type": "audio", "data": mp3_falso(2500, semente=len(self._txt))}
                finally:
                    with trava:
                        ativos["n"] -= 1

        resultados = []

        def chamar(idx: int):
            res = aa.sintetizar_paragrafo_sync(
                f"Parágrafo concorrente {idx}.",
                "pt-BR-ThalitaMultilingualNeural",
                motor="edge",
                request_id=f"req-{idx}",
            )
            resultados.append(res)

        with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateConcorrente), \
                mock.patch.object(tts.CACHE, "get", return_value=None), \
                mock.patch.object(tts.CACHE, "put"), \
                mock.patch.object(cfg, "wait_for_tts_slot", new=mock.AsyncMock()):
            t1 = threading.Thread(target=chamar, args=(1,))
            t2 = threading.Thread(target=chamar, args=(2,))
            t1.start()
            t2.start()
            t1.join(timeout=5)
            t2.join(timeout=5)

        self.assertEqual(2, len(resultados))
        self.assertTrue(all(r.get("ok") for r in resultados), resultados)
        self.assertEqual(2, len(loops_vistos))
        self.assertEqual(loops_vistos[0], loops_vistos[1])
        self.assertEqual({"lyly-edge-loop"}, set(threads_vistas))
        self.assertEqual(2, ativos["pico"])

    def test_cancelamento_libera_chamada_e_remove_sidecars(self):
        iniciou = threading.Event()
        dur_quadros = round(6 * (1152 * 10_000_000 / 44100))

        class _CommunicateTravado:
            def __init__(self, txt, voz, **_k):
                pass

            async def stream(self):
                # Emite uma frase completa antes de travar, para exercitar limpeza de sidecars no cancelamento
                yield {"type": "SentenceBoundary", "offset": 0, "duration": dur_quadros, "text": "Frase um."}
                yield {"type": "audio", "data": mp3_falso(6 * 417, semente=1)}
                iniciou.set()
                await asyncio.sleep(30)

        saida_res = []

        def chamar():
            saida_res.append(
                aa.sintetizar_paragrafo_sync(
                    "Frase um. Frase dois.",
                    "pt-BR-ThalitaMultilingualNeural",
                    motor="edge",
                    request_id="req-cancelar",
                )
            )

        with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateTravado), \
                mock.patch.object(tts.CACHE, "get", return_value=None), \
                mock.patch.object(tts.CACHE, "put"), \
                mock.patch.object(cfg, "wait_for_tts_slot", new=mock.AsyncMock()):
            t = threading.Thread(target=chamar)
            t.start()
            self.assertTrue(iniciou.wait(timeout=3.0))
            inicio = time.monotonic()
            canceladas = aa.cancelar_paragrafo("req-cancelar")
            t.join(timeout=3.0)
            duracao = time.monotonic() - inicio

        self.assertEqual(1, canceladas)
        self.assertFalse(t.is_alive())
        self.assertLess(duracao, 2.0)
        self.assertEqual(1, len(saida_res))
        self.assertFalse(saida_res[0].get("ok"))
        # Nenhum .mp3 nem sidecar (.edge_part.*) deve sobrar em TEMP_DIR
        self.assertEqual([], os.listdir(cfg.TEMP_DIR))

    def test_loop_morto_e_recriado_automaticamente(self):
        runner = EdgeLoopPersistente(nome_thread="teste-edge-loop")
        try:
            async def _ping():
                return id(asyncio.get_running_loop())

            loop_id_1 = runner.executar(_ping)
            loop1 = runner.loop_atual()
            self.assertIsNotNone(loop1)

            # Simula morte abrupta do loop (stop externo)
            loop1.call_soon_threadsafe(loop1.stop)
            deadline = time.monotonic() + 3.0
            while runner.loop_atual() is not None and time.monotonic() < deadline:
                time.sleep(0.01)
            self.assertIsNone(runner.loop_atual())

            loop_id_2 = runner.executar(_ping)
            loop2 = runner.loop_atual()
            self.assertIsNotNone(loop2)
            self.assertNotEqual(loop_id_1, loop_id_2)

            # Shutdown limpo seguido de nova execução também recria normalmente
            runner.shutdown(timeout=3.0)
            self.assertIsNone(runner.loop_atual())
            loop_id_3 = runner.executar(_ping)
            self.assertNotEqual(loop_id_2, loop_id_3)
        finally:
            runner.shutdown(timeout=3.0)

    def test_previa_e_gemini_seguem_com_loop_proprio_sem_quebrar_loop_edge(self):
        loops_persistentes = []
        loops_previa = []
        chamadas_kwargs = []

        async def fake_converter(texto, voz, saida, *_a, **kwargs):
            loop_id = id(asyncio.get_running_loop())
            chamadas_kwargs.append((voz, kwargs))
            # Garante que as primitivas de config_android funcionam em ambos os loops sem conflito
            async with cfg.get_semaforo():
                await cfg.wait_for_tts_slot("edge")
            if "Prévia" in texto:
                loops_previa.append(loop_id)
            else:
                loops_persistentes.append(loop_id)
            Path(saida).write_bytes(mp3_falso(2500, semente=1))
            return True

        motor_antes = cfg.MOTOR_TTS_PADRAO
        chaves_antes = list(cfg.GEMINI_API_KEYS)
        cfg.MOTOR_TTS_PADRAO = "edge"
        cfg.GEMINI_API_KEYS = ["CHAVE-CONVERSAO-ATIVA"]
        try:
            with mock.patch.object(tts, "converter_tts_auto", side_effect=fake_converter):
                r_edge_1 = aa.sintetizar_paragrafo_sync(
                    "Edge um.", "pt-BR-ThalitaMultilingualNeural", motor="edge"
                )
                r_gemini = aa.sintetizar_paragrafo_sync(
                    "Gemini um.", "Enceladus", motor="gemini", chave_gemini="CHAVE-LEITURA"
                )
                r_previa = aa.preview_voz_sync(
                    "pt-BR-ThalitaMultilingualNeural", "+0%", "Prévia."
                )
                r_edge_2 = aa.sintetizar_paragrafo_sync(
                    "Edge dois.", "pt-BR-ThalitaMultilingualNeural", motor="edge"
                )

            # Leitura guiada Gemini não pode mutar _cfg global de uma conversão em andamento.
            self.assertEqual("edge", cfg.MOTOR_TTS_PADRAO)
            self.assertEqual(["CHAVE-CONVERSAO-ATIVA"], cfg.GEMINI_API_KEYS)
        finally:
            cfg.MOTOR_TTS_PADRAO = motor_antes
            cfg.GEMINI_API_KEYS = chaves_antes

        self.assertTrue(r_edge_1.get("ok"), r_edge_1)
        self.assertTrue(r_gemini.get("ok"), r_gemini)
        self.assertTrue(r_previa.get("ok"), r_previa)
        self.assertTrue(r_edge_2.get("ok"), r_edge_2)
        self.assertEqual(3, len(loops_persistentes))
        self.assertEqual(1, len(set(loops_persistentes)))
        self.assertEqual(1, len(loops_previa))
        self.assertNotIn(loops_persistentes[0], loops_previa)
        gemini_kw = [kw for voz, kw in chamadas_kwargs if voz == "Enceladus"][0]
        self.assertEqual("gemini", gemini_kw.get("motor_override"))
        self.assertEqual("CHAVE-LEITURA", gemini_kw.get("chaves_gemini"))

    def test_cancelamento_por_request_id_funciona_para_gemini(self):
        iniciou = threading.Event()
        resultado = {}

        async def fake_gemini_lento(*_a, **_k):
            iniciou.set()
            await asyncio.sleep(10)
            return True

        def rodar():
            with mock.patch.object(tts, "converter_tts_auto", side_effect=fake_gemini_lento):
                resultado["res"] = aa.sintetizar_paragrafo_sync(
                    "Parágrafo Gemini cancelável.",
                    "Enceladus",
                    motor="gemini",
                    chave_gemini="CHAVE-TESTE",
                    request_id="req-gemini-1",
                )

        t = threading.Thread(target=rodar)
        t.start()
        self.assertTrue(iniciou.wait(timeout=3.0))
        canceladas = aa.cancelar_paragrafo("req-gemini-1")
        t.join(timeout=3.0)
        self.assertFalse(t.is_alive())
        self.assertEqual(1, canceladas)
        self.assertFalse(resultado["res"].get("ok"))

    def test_corrida_garantir_loop_durante_finally_da_thread_antiga(self):
        runner = EdgeLoopPersistente(nome_thread="teste-corrida-finally")
        try:
            async def _ping():
                return id(asyncio.get_running_loop())

            loop_id_1 = runner.executar(_ping)
            loop1 = runner.loop_atual()
            self.assertIsNotNone(loop1)

            entrou_close = threading.Event()
            liberar_close = threading.Event()
            orig_close = loop1.close

            def _close_lento():
                entrou_close.set()
                liberar_close.wait(timeout=3.0)
                orig_close()

            loop1.close = _close_lento
            loop1.call_soon_threadsafe(loop1.stop)
            self.assertTrue(entrou_close.wait(timeout=3.0))
            # Neste ponto o loop1 já parou (is_running == False), mas a thread antiga segue viva no finally.

            resultados = []

            def _chamar_novo():
                resultados.append(runner.executar(_ping))

            t = threading.Thread(target=_chamar_novo)
            t.start()
            time.sleep(0.05)
            self.assertTrue(t.is_alive())
            liberar_close.set()
            t.join(timeout=5.0)

            self.assertFalse(t.is_alive())
            self.assertEqual(1, len(resultados))
            self.assertNotEqual(loop_id_1, resultados[0])
        finally:
            runner.shutdown(timeout=3.0)

    def test_cancelamento_durante_runtime_error_de_submit_nao_reexecuta(self):
        runner = EdgeLoopPersistente(nome_thread="teste-cancel-submit")
        try:
            async def _ping():
                return id(asyncio.get_running_loop())

            runner.executar(_ping)
            execucoes = []

            def _criar_coro():
                async def _coro():
                    execucoes.append(1)
                    return "ok"
                return _coro()

            def _submit_que_cancela_e_falha(coro, loop):
                runner.cancelar("req-race")
                raise RuntimeError("Event loop is closed")

            with mock.patch("edge_loop_persistente.asyncio.run_coroutine_threadsafe",
                           side_effect=_submit_que_cancela_e_falha):
                with self.assertRaises(asyncio.CancelledError):
                    runner.executar(_criar_coro, request_id="req-race")

            self.assertEqual([], execucoes)
        finally:
            runner.shutdown(timeout=3.0)


if __name__ == "__main__":
    unittest.main()
