"""Blocos antigos (center) e <pre> no texto de capítulo."""
from bs4 import BeautifulSoup

from utils import _texto_de_capitulo_xhtml


def _texto(html):
    return _texto_de_capitulo_xhtml(BeautifulSoup(html, "html.parser"))


def test_center_separa_linhas():
    assert _texto("<body><center>PARTE I</center><center>O começo</center></body>") == "PARTE I\nO começo"


def test_pre_preserva_as_quebras():
    assert _texto("<pre>primeiro verso\nsegundo verso</pre>") == "primeiro verso\nsegundo verso"
