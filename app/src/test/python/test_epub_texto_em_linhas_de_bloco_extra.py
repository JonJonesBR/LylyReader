"""Blocos antigos (center), <pre> e capítulo gigante no texto de capítulo."""
import time

from bs4 import BeautifulSoup

from utils import _texto_de_capitulo_xhtml


def _texto(html):
    return _texto_de_capitulo_xhtml(BeautifulSoup(html, "html.parser"))


def test_center_separa_linhas():
    assert _texto("<body><center>PARTE I</center><center>O começo</center></body>") == "PARTE I\nO começo"


def test_pre_preserva_as_quebras():
    assert _texto("<pre>primeiro verso\nsegundo verso</pre>") == "primeiro verso\nsegundo verso"


def test_comentario_script_e_estilo_nao_entram():
    assert _texto("<p>antes<!-- nota --><script>x()</script><style>p{}</style> depois</p>") == "antes depois"


def test_quebra_do_fonte_dentro_de_cdata_nao_parte_a_frase():
    assert _texto("<p>antes <![CDATA[um\ndois]]> depois</p>") == "antes um dois depois"
    assert _texto("<pre><![CDATA[um\ndois]]></pre>") == "um\ndois"


def test_a_arvore_nao_e_alterada():
    soup = BeautifulSoup("<div><p>um\ndois</p><br/>três</div>", "html.parser")
    antes = str(soup)
    assert _texto_de_capitulo_xhtml(soup) == "um dois\ntrês"
    assert str(soup) == antes


def test_capitulo_gigante_nao_demora():
    paragrafos = [f"Parágrafo {i} do livro." for i in range(20000)]
    soup = BeautifulSoup("<body>" + "\n".join(f"<p>{p}</p>" for p in paragrafos) + "</body>", "html.parser")
    inicio = time.monotonic()
    texto = _texto_de_capitulo_xhtml(soup)
    # Antes passava de dois minutos; o limite é folgado para máquinas lentas.
    assert time.monotonic() - inicio < 20
    assert texto.split("\n") == paragrafos
