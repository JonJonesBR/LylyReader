"""A capa do MP3 sai do próprio EPUB (antes era sempre a capa gerada: obter_capa(None, ...))."""
import asyncio
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

try:
    import core_processor_android as cpa
except ImportError:  # dependências de conversão ausentes no ambiente local
    cpa = None


@unittest.skipIf(cpa is None, "módulos de conversão indisponíveis")
class CapaDoEpubNoMp3Test(unittest.TestCase):
    def _processar_arquivo(self, caminho: str) -> dict:
        capturado = {}

        async def processar_falso(**kwargs):
            capturado.update(kwargs)
            return {"ok": True}

        with mock.patch.object(cpa, "extrair_texto_limpo", lambda *_a, **_k: "Texto do livro para converter."), \
                mock.patch.object(cpa, "processar", processar_falso):
            asyncio.run(cpa.processar_arquivo(caminho_arquivo=caminho, voz="voz"))
        return capturado

    def test_epub_manda_o_proprio_arquivo_para_a_capa(self):
        with tempfile.TemporaryDirectory() as tmp:
            epub = os.path.join(tmp, "livro.epub")
            Path(epub).write_bytes(b"x")
            capturado = self._processar_arquivo(epub)
        self.assertEqual(epub, capturado.get("caminho_epub_capa"))

    def test_outros_formatos_continuam_com_capa_gerada(self):
        with tempfile.TemporaryDirectory() as tmp:
            txt = os.path.join(tmp, "livro.txt")
            Path(txt).write_text("Texto do livro.", encoding="utf-8")
            capturado = self._processar_arquivo(txt)
        self.assertIsNone(capturado.get("caminho_epub_capa"))

    def test_processar_repassa_o_epub_ao_nucleo(self):
        capturado = {}

        async def nucleo_falso(*_a, **kwargs):
            capturado.update(kwargs)
            return {"ok": True}

        with mock.patch.object(cpa, "_processar_nucleo", nucleo_falso):
            asyncio.run(cpa.processar(texto="Texto.", voz="voz", caminho_epub_capa="/livros/a.epub"))
        self.assertEqual("/livros/a.epub", capturado.get("caminho_epub_capa"))


if __name__ == "__main__":
    unittest.main()
