import sys
import unittest
from pathlib import Path

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

try:
    import tts
except ImportError:  # dependências de conversão ausentes no ambiente de teste
    tts = None


@unittest.skipIf(tts is None, "dependências de conversão ausentes")
class NumerosSoltosPorVozTest(unittest.TestCase):
    """O audiobook expande números soltos nas mesmas vozes que a leitura guiada (TtsSynthesizer.kt):
    Pocket e Supertonic. Os demais motores leem dígitos e ficam como estão."""

    def test_pocket_e_supertonic_expandem(self):
        self.assertTrue(tts.numeros_soltos_para_voz("pocket-pt-br-ana"))
        self.assertTrue(tts.numeros_soltos_para_voz("supertonic-F1-pt"))

    def test_demais_motores_nao_expandem(self):
        for voz in ("pt-BR-FranciscaNeural", "piper-pt-br-faber", "phonon-ptbr-1", "kitten-nano-pt-1",
                    "tinyvoca-haple-1", "android::pt-BR"):
            with self.subTest(voz=voz):
                self.assertFalse(tts.numeros_soltos_para_voz(voz))


if __name__ == "__main__":
    unittest.main()
