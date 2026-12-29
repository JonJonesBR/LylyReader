import asyncio
import sys
import tempfile
import types
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import config_android
import core_processor_android
import tts
from erros_tts import ErroDeChave


def _modulo_ponte_falsa(ponte):
    com = types.ModuleType("com")
    jj = types.ModuleType("com.jonjonesbr")
    ag = types.ModuleType("com.jonjonesbr.audiobookgen")
    tts_pkg = types.ModuleType("com.jonjonesbr.audiobookgen.tts")
    tts_pkg.OpenAiCompatibleSynthBridge = ponte
    return {
        "com": com,
        "com.jonjonesbr": jj,
        "com.jonjonesbr.audiobookgen": ag,
        "com.jonjonesbr.audiobookgen.tts": tts_pkg,
    }


class MotorOpenAiTest(unittest.TestCase):
    def test_voz_openai_roteia_para_motor_openai(self):
        self.assertEqual(tts.motor_da_voz("openai-alloy"), "openai")
        self.assertEqual(tts.motor_da_voz("openai-pf_dora"), "openai")

    def test_limites_e_workers_openai(self):
        self.assertEqual(config_android.get_tts_workers("openai"), 2)
        self.assertEqual(config_android.get_chunk_limite("openai"), 2000)

    def test_openai_e_motor_de_rede(self):
        self.assertIn("openai", core_processor_android._MOTORES_DE_REDE)

    def test_motivo_config_openai(self):
        self.assertTrue(tts._motivo_eh_config_openai("openai http 401: unauthorized"))
        self.assertTrue(tts._motivo_eh_config_openai("openai http 403: forbidden"))
        self.assertTrue(tts._motivo_eh_config_openai("openai url ausente"))
        self.assertTrue(tts._motivo_eh_config_openai("openai url invalida"))
        self.assertTrue(tts._motivo_eh_config_openai("openai http apenas rede local"))
        self.assertFalse(tts._motivo_eh_config_openai("openai http 429: rate limit"))
        self.assertFalse(tts._motivo_eh_config_openai("timeout"))
        self.assertFalse(tts._motivo_eh_config_openai(""))

    def test_converter_tts_auto_usa_ponte_openai_com_sucesso(self):
        ponte = mock.MagicMock()

        def fake_synth(texto, voz, saida):
            Path(saida).write_bytes(b"\xff\xfb" + b"\x00" * 600)
            return True

        ponte.synthesize.side_effect = fake_synth
        ponte.ultimoMotivo.return_value = None

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.dict(sys.modules, _modulo_ponte_falsa(ponte)), \
                mock.patch.dict(config_android.CONFIG, {"motor_tts": "openai", "ritmo": 115}):
            saida = str(Path(tmp) / "bloco.mp3")
            ok = asyncio.run(tts.converter_tts_auto("Ola mundo", "openai-alloy", saida))
            self.assertTrue(ok)
            ponte.synthesize.assert_called_once_with("Ola mundo", "openai-alloy", saida)

    def test_converter_tts_auto_aborta_em_401_openai(self):
        ponte = mock.MagicMock()
        ponte.synthesize.return_value = False
        ponte.ultimoMotivo.return_value = "openai http 401: invalid api key"

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.dict(sys.modules, _modulo_ponte_falsa(ponte)), \
                mock.patch.dict(config_android.CONFIG, {"motor_tts": "openai", "ritmo": 100}), \
                self.assertRaises(ErroDeChave) as ctx:
            saida = str(Path(tmp) / "bloco.mp3")
            asyncio.run(tts.converter_tts_auto("Ola mundo", "openai-alloy", saida))
        self.assertIn("401", str(ctx.exception))

    def test_converter_tts_auto_retorna_false_em_erro_transitorio_openai(self):
        ponte = mock.MagicMock()
        ponte.synthesize.return_value = False
        ponte.ultimoMotivo.return_value = "openai http 503: unavailable"

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.dict(sys.modules, _modulo_ponte_falsa(ponte)), \
                mock.patch.dict(config_android.CONFIG, {"motor_tts": "openai", "ritmo": 100}):
            saida = str(Path(tmp) / "bloco.mp3")
            ok = asyncio.run(tts.converter_tts_auto("Ola mundo", "openai-alloy", saida))
            self.assertFalse(ok)


if __name__ == "__main__":
    unittest.main()
