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


class _PontePokkaFalsa:
    """Imita a PokkaSynthBridge: registra a chamada e escreve um arquivo de saída."""

    chamadas = []

    @classmethod
    def synthesize(cls, texto, voz, saida):
        cls.chamadas.append((texto, voz))
        Path(saida).write_bytes(b"x" * 600)
        return True


class MotorPokkaTest(unittest.TestCase):
    def test_voz_pokka_roteia_para_o_motor_pokka(self):
        for voz in ("pokka-mini-pt-alice", "pokka-421m-en-audrey", "pokka-mini-es-paloma"):
            self.assertEqual("pokka", tts.motor_da_voz(voz))

    def test_idioma_vem_da_terceira_parte_do_id(self):
        self.assertEqual("pt", tts.idioma_da_fala("pokka-mini-pt-alice"))
        self.assertEqual("en", tts.idioma_da_fala("pokka-421m-en-audrey"))
        self.assertEqual("es", tts.idioma_da_fala("pokka-mini-es-paloma"))

    def test_pokka_e_motor_local_medido_pelo_pacote(self):
        self.assertIn("pokka", core_processor_android._MOTORES_LOCAIS)
        self.assertTrue(core_processor_android._voz_local("pokka-mini-pt-alice"))
        self.assertEqual("pokka-mini", velocidade_motores.motor_medido("pokka-mini-pt-alice", "pokka"))
        self.assertEqual("pokka-421m", velocidade_motores.motor_medido("pokka-421m-pt-alice", "pokka"))
        self.assertEqual("pokka-421m", velocidade_motores.rotulo_motor("pokka-421m-pt-alice", "pokka"))

    def test_pokka_nao_le_numeros_soltos(self):
        self.assertFalse(tts.numeros_soltos_para_voz("pokka-mini-pt-alice"))
        self.assertFalse(tts.numeros_soltos_para_voz("pokka-421m-pt-alice"))

    def test_nao_confunde_com_pocket(self):
        self.assertEqual("pocket", tts.motor_da_voz("pocket-ptbr-rafael"))
        self.assertNotEqual("pokka", tts.motor_da_voz("pocket-ptbr-rafael"))

    def test_um_trabalhador_e_blocos_de_400_caracteres(self):
        self.assertEqual(1, config_android.get_tts_workers("pokka"))
        self.assertEqual(400, config_android.get_chunk_limite("pokka"))

    def test_regra_dos_travessoes_vale_para_pokka(self):
        self.assertTrue(tts.voz_sem_travessoes("pokka-mini-pt-alice"))
        self.assertTrue(tts.voz_sem_travessoes("pokka-421m-en-audrey"))
        self.assertTrue(tts.voz_sem_travessoes("zonos3-pt-leonor"))
        self.assertFalse(tts.voz_sem_travessoes("supertonic-m1"))

    def test_converter_envia_pokka_para_a_ponte_kotlin(self):
        ponte = types.ModuleType("com.jonjonesbr.audiobookgen.tts")
        ponte.PokkaSynthBridge = _PontePokkaFalsa
        modulos = {
            "com": types.ModuleType("com"),
            "com.jonjonesbr": types.ModuleType("com.jonjonesbr"),
            "com.jonjonesbr.audiobookgen": types.ModuleType("com.jonjonesbr.audiobookgen"),
            "com.jonjonesbr.audiobookgen.tts": ponte,
        }
        _PontePokkaFalsa.chamadas = []
        with tempfile.TemporaryDirectory() as pasta, mock.patch.dict(sys.modules, modulos):
            saida = str(Path(pasta) / "bloco.wav")
            ok = asyncio.run(tts.converter_tts_auto(
                "Olá, mundo. Tudo bem?", "pokka-mini-pt-alice", saida, aplicar_pronuncias=False
            ))
        self.assertTrue(ok)
        self.assertEqual(1, len(_PontePokkaFalsa.chamadas))
        self.assertEqual("pokka-mini-pt-alice", _PontePokkaFalsa.chamadas[0][1])
        self.assertTrue(_PontePokkaFalsa.chamadas[0][0])


if __name__ == "__main__":
    unittest.main()
