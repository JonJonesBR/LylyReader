import sys
import unittest
from pathlib import Path

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import tts
import config_android
import core_processor_android


class MotorPhononTest(unittest.TestCase):
    def test_voz_phonon_roteia_para_o_motor_phonon(self):
        self.assertEqual(tts.motor_da_voz("phonon-ptbr-01"), "phonon")

    def test_idioma_vem_do_id_da_voz(self):
        self.assertEqual(tts.idioma_da_fala("phonon-ptbr-01"), "pt")
        self.assertEqual(tts.idioma_da_fala("phonon-en-01"), "en")
        self.assertEqual(tts.idioma_da_fala("phonon-es-01"), "es")

    def test_voz_do_pacote_so_portugues_e_pt_e_motor_phonon(self):
        self.assertEqual(tts.motor_da_voz("phonon-pt-isadora"), "phonon")
        self.assertEqual(tts.idioma_da_fala("phonon-pt-isadora"), "pt")
        self.assertEqual(tts.idioma_da_fala("phonon-pt-davi"), "pt")

    def test_modelo_da_voz_separa_os_pacotes_de_phonon_e_pokka(self):
        self.assertEqual(tts.modelo_da_voz("phonon-ptbr-isadora"), "phonon-40m")
        self.assertEqual(tts.modelo_da_voz("phonon-en-zoey"), "phonon-40m")
        self.assertEqual(tts.modelo_da_voz("phonon-pt-isadora"), "phonon-40m-pt")
        self.assertEqual(tts.modelo_da_voz("pokka-mini-pt-alice"), "pokka-mini")
        self.assertEqual(tts.modelo_da_voz("pokka-421m-pt-alice"), "pokka-421m")
        self.assertEqual(tts.modelo_da_voz("supertonic-m1"), "")

    def test_phonon_e_motor_local(self):
        self.assertIn("phonon", core_processor_android._MOTORES_LOCAIS)

    def test_voz_tinyvoca_usa_a_ponte_kokoro_em_pt(self):
        self.assertEqual(tts.motor_da_voz("tinyvoca-semfence-f"), "kokoro")
        self.assertEqual(tts.idioma_da_fala("tinyvoca-haple-m"), "pt")

    def test_outras_vozes_nao_mudam(self):
        self.assertEqual(tts.motor_da_voz("pocket-en-alba"), "pocket")


if __name__ == "__main__":
    unittest.main()
