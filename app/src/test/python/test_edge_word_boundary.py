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
    import audiobook_android as aa
    import audio_cache
    import config_android as cfg
    import tts
    from fabricas_audio import mp3_falso
except ImportError:  # dependências de síntese ausentes no ambiente de teste
    aa = None


@unittest.skipIf(aa is None, "módulos de síntese indisponíveis")
class EdgeWordBoundaryTest(unittest.TestCase):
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
            cfg._RATE_LOCK,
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
            cfg._RATE_LOCK,
            audio_cache.CACHE.DIR,
        ) = self._estado_anterior
        self._tmp.cleanup()

    def test_guiada_edge_preserva_word_boundary_em_ms_ao_reler_do_cache(self):
        kwargs_vistos = []

        class _CommunicatePalavras:
            def __init__(self, txt, voz, **kwargs):
                kwargs_vistos.append(dict(kwargs))

            async def stream(self):
                # 10_000 ticks = 1 ms
                yield {"type": "WordBoundary", "offset": 500_000, "duration": 2_200_000, "text": "Olá"}
                yield {"type": "WordBoundary", "offset": 3_000_000, "duration": 4_100_000, "text": "mundo"}
                yield {"type": "audio", "data": mp3_falso(2500, semente=1)}

        with mock.patch.object(tts.edge_tts, "Communicate", _CommunicatePalavras), \
                mock.patch.object(cfg, "wait_for_tts_slot", new=mock.AsyncMock()):
            res = aa.sintetizar_paragrafo_sync(
                "Olá mundo.",
                "pt-BR-ThalitaMultilingualNeural",
                motor="edge",
                request_id="req-wb-1",
            )

            self.assertTrue(res.get("ok"), res)
            # Só o cache persiste entre as duas leituras.
            audio = Path(res["caminho"])
            original = audio.read_bytes()
            audio.unlink()
            Path(str(audio) + ".words.json").unlink()
            releitura = aa.sintetizar_paragrafo_sync(
                "Olá mundo.",
                "pt-BR-ThalitaMultilingualNeural",
                motor="edge",
                request_id="req-wb-2",
            )

        self.assertTrue(releitura.get("ok"), releitura)
        self.assertEqual(original, Path(releitura["caminho"]).read_bytes())
        self.assertEqual(1, len(kwargs_vistos))
        self.assertEqual("WordBoundary", kwargs_vistos[0].get("boundary"))

        esperadas = [
            {"inicio_ms": 50, "fim_ms": 270, "texto": "Olá"},
            {"inicio_ms": 300, "fim_ms": 710, "texto": "mundo"},
        ]
        self.assertEqual(esperadas, res.get("palavras"))

        self.assertEqual(esperadas, releitura.get("palavras"))
        sidecar = Path(releitura["caminho"] + ".words.json")
        self.assertTrue(sidecar.exists())
        self.assertEqual(esperadas, json.loads(sidecar.read_text(encoding="utf-8")))

    def test_guiada_edge_nao_duplica_palavras_apos_falha_de_tentativa(self):
        tentativa = {"n": 0}

        class _CommunicateRetry:
            def __init__(self, txt, voz, **kwargs):
                tentativa["n"] += 1
                self._n = tentativa["n"]

            async def stream(self):
                if self._n == 1:
                    yield {"type": "WordBoundary", "offset": 0, "duration": 1_000_000, "text": "Falsa"}
                    raise RuntimeError("queda simulada")
                yield {"type": "WordBoundary", "offset": 0, "duration": 1_500_000, "text": "Certa"}
                yield {"type": "audio", "data": mp3_falso(2000, semente=2)}

        with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateRetry), \
                mock.patch.object(tts.CACHE, "get", return_value=None), \
                mock.patch.object(tts.CACHE, "put"), \
                mock.patch.object(cfg, "wait_for_tts_slot", new=mock.AsyncMock()), \
                mock.patch.object(tts.asyncio, "sleep", new=mock.AsyncMock()):
            res = aa.sintetizar_paragrafo_sync(
                "Certa.",
                "pt-BR-ThalitaMultilingualNeural",
                motor="edge",
                request_id="req-wb-retry",
            )

        self.assertTrue(res.get("ok"), res)
        self.assertEqual([{"inicio_ms": 0, "fim_ms": 150, "texto": "Certa"}], res.get("palavras"))

    def test_guiada_edge_cache_hit_degrada_sem_erro_e_sem_sidecar(self):
        with mock.patch.object(tts.CACHE, "get", return_value=mp3_falso(2000, semente=3)):
            res = aa.sintetizar_paragrafo_sync(
                "Texto em cache.",
                "pt-BR-ThalitaMultilingualNeural",
                motor="edge",
                request_id="req-wb-cache",
            )

        self.assertTrue(res.get("ok"), res)
        self.assertIsNone(res.get("palavras"))
        self.assertFalse(Path(res["caminho"] + ".words.json").exists())

    def test_audiobook_continua_sem_word_boundary_e_preserva_sentence_boundary(self):
        kwargs_vistos = []

        class _CommunicateAudiobook:
            def __init__(self, txt, voz, **kwargs):
                kwargs_vistos.append(dict(kwargs))

            async def stream(self):
                yield {"type": "SentenceBoundary", "offset": 0, "duration": 5_000_000, "text": "Frase um."}
                yield {"type": "audio", "data": mp3_falso(2500, semente=4)}

        saida = os.path.join(self._tmp.name, "audiobook_bloco.mp3")
        with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateAudiobook), \
                mock.patch.object(tts.CACHE, "get", return_value=None), \
                mock.patch.object(tts.CACHE, "put"), \
                mock.patch.object(cfg, "wait_for_tts_slot", new=mock.AsyncMock()):
            ok = asyncio.run(
                tts.converter_tts_bloco(
                    "Frase um.",
                    "pt-BR-ThalitaMultilingualNeural",
                    saida,
                    tentativas=1,
                )
            )

        self.assertTrue(ok)
        self.assertEqual(1, len(kwargs_vistos))
        self.assertNotIn("boundary", kwargs_vistos[0])
        self.assertFalse(Path(saida + ".words.json").exists())
