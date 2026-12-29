import sys
from pathlib import Path
import unittest

sys.path.insert(0, str(Path(__file__).parents[2] / "main" / "python"))

import tts
import core_processor_android


class MotorMossTest(unittest.TestCase):
    def test_voz_ptbr_rota_para_moss(self):
        self.assertEqual("moss", tts.motor_da_voz("moss-ptbr-1"))
        self.assertEqual("pt", tts.idioma_da_fala("moss-ptbr-1"))

    def test_moss_e_motor_local(self):
        self.assertIn("moss", core_processor_android._MOTORES_LOCAIS)


if __name__ == "__main__":
    unittest.main()
