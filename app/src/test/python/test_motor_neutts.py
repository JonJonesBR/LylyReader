import sys
import unittest
from pathlib import Path

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import config_android
import core_processor_android
import tts
import velocidade_motores


class MotorNeuTtsTest(unittest.TestCase):
    def test_vozes_neutts_roteiam_para_o_motor_neutts(self):
        for voz in (
            "neutts-ptbr-camila",
            "neutts-ptbr-lara",
            "neutts-ptbr-bianca",
            "neutts-ptbr-bruno",
            "neutts-ptbr-lucas",
            "neutts-ptbr-mateus",
            "neutts-ptbr-sofia",
            "neutts-ptbr-rafael",
            "neutts-en-nora",
            "neutts-es-javier",
            "neutts-clone-12345678-1234-1234-1234-1234567890ab",
        ):
            self.assertEqual("neutts", tts.motor_da_voz(voz))

    def test_idioma_vem_do_id_da_voz(self):
        self.assertEqual("pt", tts.idioma_da_fala("neutts-ptbr-camila"))
        self.assertEqual("pt", tts.idioma_da_fala("neutts-ptbr-sofia"))
        self.assertEqual("en", tts.idioma_da_fala("neutts-en-arthur"))
        self.assertEqual("es", tts.idioma_da_fala("neutts-es-valeria"))

    def test_neutts_e_motor_local_e_medido(self):
        self.assertIn("neutts", core_processor_android._MOTORES_LOCAIS)
        self.assertEqual("neutts", velocidade_motores.motor_medido("neutts-ptbr-sofia", "neutts"))
        self.assertEqual("neutts", velocidade_motores.rotulo_motor("neutts-ptbr-sofia", "neutts"))

    def test_workers_e_limite_de_bloco_neutts(self):
        self.assertEqual(1, config_android.get_tts_workers("neutts"))
        self.assertEqual(config_android.POCKET_CHUNK_LIMITE, config_android.get_chunk_limite("neutts"))


if __name__ == "__main__":
    unittest.main()
