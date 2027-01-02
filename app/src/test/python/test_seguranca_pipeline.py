import io
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import audiobook_android as aa  # noqa: E402
import cover_art  # noqa: E402

try:
    import doc_extract  # noqa: E402
except ImportError:
    doc_extract = None

try:
    from PIL import Image as _PILImage
except ImportError:
    _PILImage = None


def _png_minimo(largura: int = 32, altura: int = 32) -> bytes:
    buf = io.BytesIO()
    img = _PILImage.new("RGB", (largura, altura), (40, 80, 120))
    # Preenche pixels variados para garantir > 1000 bytes no PNG/JPEG.
    pix = img.load()
    for y in range(altura):
        for x in range(largura):
            pix[x, y] = ((x * 7 + y * 13) % 256, (x * 11) % 256, (y * 17) % 256)
    img.save(buf, format="PNG", compress_level=0)
    return buf.getvalue()


class VerificarEpubStreamingTest(unittest.TestCase):
    def test_recusa_entrada_nao_xml_com_cabecalho_mentiroso(self):
        class ZipCabecalhoMentiroso:
            def __init__(self, _path):
                self._info = mock.Mock(filename="images/grande.bin", file_size=1)

            def __enter__(self):
                return self

            def __exit__(self, *exc):
                return False

            def infolist(self):
                return [self._info]

            def open(self, _info):
                return io.BytesIO(b"A" * 4000)

        with mock.patch("zipfile.ZipFile", ZipCabecalhoMentiroso), \
                mock.patch.object(aa._LeitorZipSeguro, "LIMITE_ENTRADA", 1000):
            with self.assertRaises(aa.ArquivoSuspeitoError):
                aa.verificar_epub_antes_do_ebooklib("bomba.epub")

    def test_cover_art_seleciona_cover_image_sem_pillow_nem_ebooklib(self):
        payload = b"\x89PNG" + (b"X" * 2048)
        container = (
            '<?xml version="1.0"?>'
            '<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
            '<rootfiles><rootfile full-path="OEBPS/content.opf" '
            'media-type="application/oebps-package+xml"/></rootfiles></container>'
        )
        opf = (
            '<?xml version="1.0"?>'
            '<package xmlns="http://www.idpf.org/2007/opf" version="3.0">'
            '<manifest>'
            '<item id="img1" href="images/hero.png" media-type="image/png" properties="cover-image"/>'
            '</manifest><spine/></package>'
        )
        with tempfile.TemporaryDirectory() as td:
            epub_path = Path(td) / "livro.epub"
            with zipfile.ZipFile(epub_path, "w") as zf:
                zf.writestr("META-INF/container.xml", container)
                zf.writestr("OEBPS/content.opf", opf)
                zf.writestr("OEBPS/images/hero.png", payload)

            with mock.patch.dict(sys.modules, {"ebooklib": None, "ebooklib.epub": None}), \
                    mock.patch.object(cover_art, "_processar_imagem", side_effect=lambda b: b):
                capa = cover_art.extrair_capa_epub(str(epub_path))

        self.assertEqual(payload, capa)


@unittest.skipIf(_PILImage is None, "Pillow indisponível no ambiente local")
class CoverArtDiretoZipTest(unittest.TestCase):
    def test_extrai_capa_epub3_cover_image_sem_ebooklib(self):
        img_bytes = _png_minimo(80, 80)
        self.assertGreater(len(img_bytes), 1000)
        container = (
            '<?xml version="1.0"?>'
            '<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
            '<rootfiles><rootfile full-path="OEBPS/content.opf" '
            'media-type="application/oebps-package+xml"/></rootfiles></container>'
        )
        opf = (
            '<?xml version="1.0"?>'
            '<package xmlns="http://www.idpf.org/2007/opf" version="3.0">'
            '<manifest>'
            '<item id="img1" href="images/hero.png" media-type="image/png" properties="cover-image"/>'
            '</manifest><spine/></package>'
        )
        with tempfile.TemporaryDirectory() as td:
            epub_path = Path(td) / "livro3.epub"
            with zipfile.ZipFile(epub_path, "w") as zf:
                zf.writestr("META-INF/container.xml", container)
                zf.writestr("OEBPS/content.opf", opf)
                zf.writestr("OEBPS/images/hero.png", img_bytes)

            with mock.patch.dict(sys.modules, {"ebooklib": None, "ebooklib.epub": None}):
                capa = cover_art.extrair_capa_epub(str(epub_path))

        self.assertIsNotNone(capa)
        self.assertTrue(capa.startswith(b"\xff\xd8"))  # JPEG processado

    def test_extrai_capa_epub2_meta_cover_sem_ebooklib(self):
        img_bytes = _png_minimo(80, 80)
        opf = (
            '<?xml version="1.0"?>'
            '<package xmlns="http://www.idpf.org/2007/opf" version="2.0">'
            '<metadata><meta name="cover" content="capa-id"/></metadata>'
            '<manifest>'
            '<item id="capa-id" href="capa.png" media-type="image/png"/>'
            '</manifest><spine/></package>'
        )
        with tempfile.TemporaryDirectory() as td:
            epub_path = Path(td) / "livro2.epub"
            with zipfile.ZipFile(epub_path, "w") as zf:
                zf.writestr("content.opf", opf)
                zf.writestr("capa.png", img_bytes)

            with mock.patch.dict(sys.modules, {"ebooklib": None, "ebooklib.epub": None}):
                capa = cover_art.extrair_capa_epub(str(epub_path))

        self.assertIsNotNone(capa)
        self.assertTrue(capa.startswith(b"\xff\xd8"))

    def test_capa_acima_do_limite_retorna_none(self):
        img_bytes = _png_minimo(80, 80)
        self.assertGreater(len(img_bytes), 2000)
        with tempfile.TemporaryDirectory() as td:
            epub_path = Path(td) / "grande.epub"
            with zipfile.ZipFile(epub_path, "w") as zf:
                zf.writestr("cover.png", img_bytes)

            with mock.patch.object(cover_art, "_LIMITE_CAPA_BYTES", 1500):
                capa = cover_art.extrair_capa_epub(str(epub_path))

        self.assertIsNone(capa)


@unittest.skipIf(doc_extract is None, "olefile indisponível no ambiente local")
class DocExtractLimiteStreamTest(unittest.TestCase):
    def test_recusa_stream_acima_do_limite_por_get_size(self):
        ole = mock.MagicMock()
        ole.get_size.return_value = 2000
        with mock.patch.object(doc_extract, "_LIMITE_STREAM_BYTES", 1000):
            with self.assertRaises(doc_extract.DocParseError):
                doc_extract._ler_stream_limitado(ole, "WordDocument")

    def test_recusa_stream_acima_do_limite_quando_get_size_mente(self):
        ole = mock.MagicMock()
        ole.get_size.return_value = 10
        ole.openstream.return_value = io.BytesIO(b"X" * 1500)
        with mock.patch.object(doc_extract, "_LIMITE_STREAM_BYTES", 1000):
            with self.assertRaises(doc_extract.DocParseError):
                doc_extract._ler_stream_limitado(ole, "WordDocument")


if __name__ == "__main__":
    unittest.main()
