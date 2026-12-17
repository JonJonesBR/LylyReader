"""EPUB: âncoras do TOC fora de <p>, capítulos vazios e falas curtas (terceira análise)."""
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path


PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

from audiobook_android import _eh_texto_narravel, _extrair_epub  # noqa: E402

_OPF = """<?xml version="1.0"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0">
  <manifest>
    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
    <item id="c1" href="texto.xhtml" media-type="application/xhtml+xml"/>
  </manifest>
  <spine><itemref idref="c1"/></spine>
</package>"""


def _epub(caminho: Path, texto: str, nav_itens=None) -> None:
    with zipfile.ZipFile(caminho, "w") as zf:
        zf.writestr("mimetype", "application/epub+zip")
        zf.writestr("content.opf", _OPF)
        if nav_itens is not None:
            itens = "".join(f'<li><a href="{href}">{titulo}</a></li>' for href, titulo in nav_itens)
            zf.writestr(
                "nav.xhtml",
                '<html xmlns:epub="http://www.idpf.org/2007/ops"><body>'
                f'<nav epub:type="toc"><ol>{itens}</ol></nav></body></html>',
            )
        else:
            zf.writestr("nav.xhtml", "<html><body></body></html>")
        zf.writestr("texto.xhtml", texto)


def _extrair(texto: str, nav_itens=None) -> dict:
    with tempfile.TemporaryDirectory() as td:
        caminho = Path(td) / "livro.epub"
        _epub(caminho, texto, nav_itens)
        return _extrair_epub(str(caminho))


def _texto_do_capitulo(resultado: dict, idx: int) -> list:
    return [p["texto"] for p in resultado["paragrafos"] if p["capitulo_idx"] == idx]


class AncorasDoTocTest(unittest.TestCase):
    def test_ancora_em_heading_abre_o_capitulo_no_paragrafo_seguinte(self):
        resultado = _extrair(
            "<html><body>"
            '<h2 id="c1">Capitulo Um</h2><p>Texto do primeiro capitulo, longo o bastante.</p>'
            '<h2 id="c2">Capitulo Dois</h2><p>Texto do segundo capitulo, longo o bastante.</p>'
            "</body></html>",
            nav_itens=[("texto.xhtml#c1", "Capitulo Um"), ("texto.xhtml#c2", "Capitulo Dois")],
        )
        self.assertTrue(resultado["ok"])
        self.assertEqual(["Capitulo Um", "Capitulo Dois"], [c["titulo"] for c in resultado["capitulos"]])
        self.assertEqual(["Texto do segundo capitulo, longo o bastante."], _texto_do_capitulo(resultado, 1))

    def test_ancora_em_div_ou_section_que_envolve_os_paragrafos(self):
        resultado = _extrair(
            "<html><body>"
            '<section id="parte1"><p>Primeiro trecho do livro, longo o bastante.</p></section>'
            '<div id="parte2"><div><p>Segundo trecho do livro, longo o bastante.</p></div></div>'
            "</body></html>",
            nav_itens=[("texto.xhtml#parte1", "Parte Um"), ("texto.xhtml#parte2", "Parte Dois")],
        )
        self.assertEqual(["Parte Um", "Parte Dois"], [c["titulo"] for c in resultado["capitulos"]])
        self.assertEqual(["Segundo trecho do livro, longo o bastante."], _texto_do_capitulo(resultado, 1))

    def test_ancora_em_p_ou_a_dentro_dele_continua_funcionando(self):
        resultado = _extrair(
            "<html><body>"
            '<p id="c1">Primeiro capitulo comeca aqui, longo o bastante.</p>'
            '<p><a id="c2"></a>Segundo capitulo comeca aqui, longo o bastante.</p>'
            "</body></html>",
            nav_itens=[("texto.xhtml#c1", "Um"), ("texto.xhtml#c2", "Dois")],
        )
        self.assertEqual(["Um", "Dois"], [c["titulo"] for c in resultado["capitulos"]])

    def test_duas_ancoras_antes_do_mesmo_paragrafo_nao_deixam_capitulo_vazio(self):
        resultado = _extrair(
            "<html><body>"
            '<h1 id="p1">Parte Um</h1><h2 id="c1">Capitulo Um</h2>'
            "<p>Texto do primeiro capitulo, longo o bastante.</p>"
            "</body></html>",
            nav_itens=[("texto.xhtml#p1", "Parte Um"), ("texto.xhtml#c1", "Capitulo Um")],
        )
        self.assertEqual(["Parte Um: Capitulo Um"], [c["titulo"] for c in resultado["capitulos"]])


class HeadingsSemTocTest(unittest.TestCase):
    def test_headings_seguidos_viram_um_capitulo_so(self):
        resultado = _extrair(
            "<html><body>"
            "<h1>Parte Um</h1><h2>Capitulo Um</h2><p>Texto do primeiro capitulo, longo o bastante.</p>"
            "<h2>Capitulo Dois</h2><p>Texto do segundo capitulo, longo o bastante.</p>"
            "</body></html>",
        )
        titulos = [c["titulo"] for c in resultado["capitulos"]]
        self.assertEqual(["Parte Um: Capitulo Um", "Capitulo Dois"], titulos)
        for idx in range(len(titulos)):
            self.assertTrue(_texto_do_capitulo(resultado, idx), f"capítulo {titulos[idx]} ficou vazio")


class FalasCurtasTest(unittest.TestCase):
    def test_falas_curtas_com_letra_sao_narradas(self):
        for fala in ("Oi.", "Ah!", "Não", "É.", "Sim", "Eu"):
            self.assertTrue(_eh_texto_narravel(fala), fala)

    def test_separadores_e_numeral_romano_solto_ficam_fora(self):
        for ruido in ("***", "* *", "—", "II", "IV.", "X", "§"):
            self.assertFalse(_eh_texto_narravel(ruido), ruido)

    def test_fala_curta_entra_no_texto_do_epub(self):
        resultado = _extrair(
            "<html><body><h1>Capitulo</h1>"
            "<p>Ele bateu na porta e esperou a resposta.</p><p>Oi.</p><p>***</p><p>Ah!</p>"
            "</body></html>",
        )
        textos = [p["texto"] for p in resultado["paragrafos"]]
        self.assertIn("Oi.", textos)
        self.assertIn("Ah!", textos)
        self.assertNotIn("***", textos)


if __name__ == "__main__":
    unittest.main()
