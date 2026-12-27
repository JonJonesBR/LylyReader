import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).resolve().parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import audiobook_android
import config_android
import tts
from text_processor import NarrationStyler


class PreviaComEstiloTest(unittest.TestCase):
    """A prévia aplica o mesmo estilo de narração que a conversão aplica ao texto."""

    def _texto_enviado(self, texto, estilo, aplicar=True):
        enviado = []

        async def falso(texto_recebido, voz, saida, velocidade, *, aplicar_pronuncias):
            self.assertEqual(aplicar, aplicar_pronuncias)
            enviado.append(texto_recebido)
            with open(saida, "wb") as arquivo:
                arquivo.write(b"0" * 600)
            return True

        with tempfile.TemporaryDirectory() as pasta, \
                mock.patch.object(config_android, "TEMP_DIR", pasta, create=True), \
                mock.patch.object(tts, "converter_tts_auto", falso):
            resultado = audiobook_android.preview_voz_sync("Kore", "+0%", texto, estilo, aplicar)
            self.assertTrue(resultado["ok"])
            self.assertTrue(os.path.basename(resultado["caminho"]).startswith("preview_"))
        return enviado[0]

    def test_rascunho_nao_recebe_o_dicionario_novamente(self):
        self.assertEqual("Ana chegou.", self._texto_enviado("Ana chegou.", "padrao", aplicar=False))

    def test_aplica_o_estilo_escolhido(self):
        texto = "Ele abriu a porta, mas de repente tudo ficou escuro. Ninguém respondeu."
        self.assertEqual(NarrationStyler.apply(texto, "terror"), self._texto_enviado(texto, "terror"))

    def test_estilo_padrao_nao_muda_o_texto(self):
        texto = "Uma frase simples, mas completa."
        self.assertEqual(texto, self._texto_enviado(texto, "padrao"))


if __name__ == "__main__":
    unittest.main()
