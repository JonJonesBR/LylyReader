import asyncio
import sys
import tempfile
import types
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parents[2] / "main" / "python"))

import config_android
import core_processor_android
import tts
import velocidade_motores


class _PonteZonosFalsa:
    """Imita a ZonosSynthBridge: registra a chamada e escreve um arquivo de saída."""

    chamadas = []

    @classmethod
    def synthesize(cls, texto, voz, saida):
        cls.chamadas.append((texto, voz))
        Path(saida).write_bytes(b"x" * 600)
        return True


class MotorZonosTest(unittest.TestCase):
    def test_voz_zonos_roteia_para_o_motor_zonos(self):
        for voz in ("zonos3-pt-leonor", "zonos3-en-savannah", "zonos3-es-ximena"):
            self.assertEqual("zonos", tts.motor_da_voz(voz))

    def test_idioma_vem_da_segunda_parte_do_id(self):
        self.assertEqual("pt", tts.idioma_da_fala("zonos3-pt-thiago"))
        self.assertEqual("en", tts.idioma_da_fala("zonos3-en-jett"))
        self.assertEqual("es", tts.idioma_da_fala("zonos3-es-rodrigo"))

    def test_zonos_e_motor_local_medido_e_nao_le_numeros_soltos(self):
        self.assertIn("zonos", core_processor_android._MOTORES_LOCAIS)
        self.assertEqual("zonos", velocidade_motores.motor_medido("zonos3-pt-leonor", "zonos"))
        self.assertTrue(core_processor_android._voz_local("zonos3-pt-leonor"))
        self.assertFalse(tts.numeros_soltos_para_voz("zonos3-pt-leonor"))

    def test_um_trabalhador_e_blocos_de_400_caracteres(self):
        self.assertEqual(1, config_android.get_tts_workers("zonos"))
        self.assertEqual(400, config_android.get_chunk_limite("zonos"))

    def test_regra_dos_travessoes_vale_para_zonos_e_nao_muda_as_outras(self):
        self.assertTrue(tts.voz_sem_travessoes("zonos3-pt-leonor"))
        self.assertTrue(tts.voz_sem_travessoes("moss-ptbr-1"))
        self.assertTrue(tts.voz_sem_travessoes("pocket-ptbr-rafael"))
        self.assertTrue(tts.voz_sem_travessoes("kokoro-pf-dora"))
        self.assertFalse(tts.voz_sem_travessoes("supertonic-m1"))
        self.assertFalse(tts.voz_sem_travessoes("pt-BR-FranciscaNeural"))

    def test_converter_envia_zonos_para_a_ponte_kotlin(self):
        ponte = types.ModuleType("com.jonjonesbr.audiobookgen.tts")
        ponte.ZonosSynthBridge = _PonteZonosFalsa
        modulos = {
            "com": types.ModuleType("com"),
            "com.jonjonesbr": types.ModuleType("com.jonjonesbr"),
            "com.jonjonesbr.audiobookgen": types.ModuleType("com.jonjonesbr.audiobookgen"),
            "com.jonjonesbr.audiobookgen.tts": ponte,
        }
        _PonteZonosFalsa.chamadas = []
        with tempfile.TemporaryDirectory() as pasta, mock.patch.dict(sys.modules, modulos):
            saida = str(Path(pasta) / "bloco.wav")
            ok = asyncio.run(tts.converter_tts_auto(
                "Olá, mundo. Tudo bem?", "zonos3-pt-leonor", saida, aplicar_pronuncias=False
            ))
        self.assertTrue(ok)
        self.assertEqual(1, len(_PonteZonosFalsa.chamadas))
        self.assertEqual("zonos3-pt-leonor", _PonteZonosFalsa.chamadas[0][1])
        self.assertTrue(_PonteZonosFalsa.chamadas[0][0])


if __name__ == "__main__":
    unittest.main()
