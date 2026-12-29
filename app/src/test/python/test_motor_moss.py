import sys
from pathlib import Path
import unittest

sys.path.insert(0, str(Path(__file__).parents[2] / "main" / "python"))

import tts
import core_processor_android


class MotorMossTest(unittest.TestCase):
    def test_voz_ptbr_rota_para_moss(self):
        for voz in ("moss-ptbr-1", "moss-ptbr-4", "moss-ptbr-iasmin"):
            self.assertEqual("moss", tts.motor_da_voz(voz))
            self.assertEqual("pt", tts.idioma_da_fala(voz))

    def test_moss_e_motor_local(self):
        self.assertIn("moss", core_processor_android._MOTORES_LOCAIS)


if __name__ == "__main__":
    unittest.main()
