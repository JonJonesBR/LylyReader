import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

from bs4 import BeautifulSoup

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

from utils import _texto_de_capitulo_xhtml, _textos_epub_com_ebooklib  # noqa: E402


def _linhas(xhtml: str) -> list:
    """Linhas do texto de um capítulo (o mesmo passo do EPUB, sem o ebooklib)."""
    soup = BeautifulSoup(xhtml, "html.parser")
    return _texto_de_capitulo_xhtml(soup).split("\n")


class TextoDeCapituloEmLinhasDeBlocoTest(unittest.TestCase):
    def test_italico_no_meio_da_frase_fica_em_uma_linha(self):
        self.assertEqual(
            _linhas("<html><body><p>Ele disse <i>aquilo</i> de novo, sem pressa.</p></body></html>"),
            ["Ele disse aquilo de novo, sem pressa."],
        )

    def test_spans_separados_por_espaco_nao_quebram_a_frase(self):
        self.assertEqual(
            _linhas('<html><body><p><span>Por favor!</span> <span>Vin pensou</span></p></body></html>'),
            ["Por favor! Vin pensou"],
        )

    def test_capitular_em_span_nao_separa_a_primeira_letra(self):
        self.assertEqual(
            _linhas("<html><body><p><span>N</span>o começo da história, havia um mar.</p></body></html>"),
            ["No começo da história, havia um mar."],
        )

    def test_br_quebra_linha(self):
        self.assertEqual(
            _linhas("<html><body><p>Primeira linha<br/>Segunda linha</p></body></html>"),
            ["Primeira linha", "Segunda linha"],
        )

    def test_texto_solto_em_div_vira_uma_linha(self):
        self.assertEqual(
            _linhas("<html><body><div>Texto solto dentro da div, sem parágrafo.</div></body></html>"),
            ["Texto solto dentro da div, sem parágrafo."],
        )

    def test_paragrafos_distintos_continuam_separados(self):
        self.assertEqual(
            _linhas("<html><body><p>Um parágrafo.</p><p>Outro parágrafo.</p></body></html>"),
            ["Um parágrafo.", "Outro parágrafo."],
        )

    def test_quebra_de_linha_do_fonte_vira_espaco_dentro_do_bloco(self):
        self.assertEqual(
            _linhas("<html><body><p>Vin\n    pensou\n  em <em>voz</em>\nalta.</p></body></html>"),
            ["Vin pensou em voz alta."],
        )

    def test_texto_de_bloco_aninhado_nao_vira_linha_extra_nem_perde_palavras(self):
        self.assertEqual(
            _linhas("<html><body><div><p>Abre <span>o</span> bloco.</p>\n<p>Fecha.</p></div></body></html>"),
            ["Abre o bloco.", "Fecha."],
        )


def _construir_epub_com_italico(caminho: Path) -> None:
    """EPUB mínimo com um capítulo: itálico e capitular em <span> no meio do parágrafo."""
    container = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>"""
    opf = """<?xml version="1.0"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="id">teste-sintetico</dc:identifier>
    <dc:title>Livro sintético</dc:title>
    <dc:language>pt</dc:language>
  </metadata>
  <manifest>
    <item id="c1" href="cap1.xhtml" media-type="application/xhtml+xml"/>
  </manifest>
  <spine>
    <itemref idref="c1"/>
  </spine>
</package>"""
    cap1 = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head></head><body>
<p><span>Por favor!</span> <span>Vin pensou</span> em <i>voltar</i> para casa.</p>
<p><span>N</span>o dia seguinte, a chuva parou.</p>
</body></html>"""
    with zipfile.ZipFile(caminho, "w") as zf:
        zf.writestr("mimetype", "application/epub+zip")
        zf.writestr("META-INF/container.xml", container)
        zf.writestr("content.opf", opf)
        zf.writestr("cap1.xhtml", cap1)


class TextosEpubPeloEbooklibTest(unittest.TestCase):
    def test_epub_com_italico_e_capitular_gera_frases_inteiras(self):
        with tempfile.TemporaryDirectory() as td:
            caminho = Path(td) / "livro.epub"
            _construir_epub_com_italico(caminho)
            textos = _textos_epub_com_ebooklib(str(caminho))

        self.assertEqual(
            textos,
            ["Por favor! Vin pensou em voltar para casa.\nNo dia seguinte, a chuva parou."],
        )


if __name__ == "__main__":
    unittest.main()
