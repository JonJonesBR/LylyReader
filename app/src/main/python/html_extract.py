"""
html_extract.py - Texto de páginas HTML guardadas no aparelho (.html, .htm, .xhtml).

h1 a h3 viram capítulos; script, style, nav e o que há no head ficam de fora. Só o arquivo é lido: imagens,
folhas de estilo e links não são baixados.
"""
import codecs
import re

from bs4 import BeautifulSoup

from utils import decodificar_texto_bruto, pedacos_de_texto

LIMITE_BYTES = 50 * 1024 * 1024  # o mesmo teto por entrada do EPUB/DOCX
_MARCA_DE_TITULO = "\x01"  # acompanha a linha do título pela extração; não existe em texto de verdade
_TAGS_FORA = ("script", "style", "nav", "title", "noscript", "template")  # o head só tem texto nestas
_RE_CHARSET = re.compile(rb"<meta[^>]+?charset\s*=\s*[\"']?\s*([\w.:-]+)", re.IGNORECASE)


def _codificacao_do_meta(dados: bytes):
    achado = _RE_CHARSET.search(dados[:65536])
    return _codificacao_conhecida(achado.group(1).decode("ascii")) if achado else None


def _codificacao_conhecida(declarada: str):
    try:
        nome = codecs.lookup(declarada).name
    except (LookupError, ValueError):
        return None
    # Um <meta> lido como ASCII não pode estar em UTF-16/32.
    if nome.startswith(("utf-16", "utf-32")):
        return None
    # Como nos navegadores: quem declara latin-1 ou ASCII costuma ter gravado em cp1252.
    return "cp1252" if nome in ("iso8859-1", "ascii") else nome


def decodificar_html(dados: bytes, charset=None) -> str:
    """Texto da página. charset é o informado pelo servidor e, como nos navegadores, vale mais que o do <meta>."""
    com_bom = dados.startswith((codecs.BOM_UTF8, codecs.BOM_UTF16_LE, codecs.BOM_UTF16_BE))
    codificacao = None if com_bom else _codificacao_conhecida(charset or "") or _codificacao_do_meta(dados)
    if codificacao:
        try:
            return dados.decode(codificacao, errors="replace")
        except (LookupError, ValueError):  # nome que o Python conhece, mas não é de texto ("base64", "idna")
            pass
    return decodificar_texto_bruto(dados)


def _marcar_titulo(tag) -> str:
    texto = " ".join("".join(pedacos_de_texto(tag, _TAGS_FORA)).split())
    return f"\n{_MARCA_DE_TITULO}{texto}\n"


def extrair_blocos(caminho: str) -> list:
    """Lista de (parágrafo, eh_titulo_de_capitulo), na ordem da página."""
    with open(caminho, "rb") as entrada:
        dados = entrada.read(LIMITE_BYTES + 1)
    if len(dados) > LIMITE_BYTES:
        raise ValueError("invalido: HTML grande demais")
    soup = BeautifulSoup(decodificar_html(dados).replace(_MARCA_DE_TITULO, ""), "html.parser")
    blocos = []
    titulos = dict.fromkeys(("h1", "h2", "h3"), _marcar_titulo)
    for linha in "".join(pedacos_de_texto(soup, _TAGS_FORA, titulos)).split("\n"):
        texto = " ".join(linha.replace(_MARCA_DE_TITULO, "").split())
        if texto:
            blocos.append((texto, _MARCA_DE_TITULO in linha))
    if not blocos:
        raise ValueError("vazio: HTML sem texto")
    return blocos
