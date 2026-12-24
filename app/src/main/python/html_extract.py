"""
html_extract.py - Texto de páginas HTML guardadas no aparelho (.html, .htm, .xhtml).

h1 a h3 viram capítulos; script, style, nav e o que há no head ficam de fora. Só o arquivo é lido: imagens,
folhas de estilo e links não são baixados.
"""
import codecs
import re

from bs4 import BeautifulSoup, CData, NavigableString

from utils import _TAGS_DE_BLOCO_EPUB, decodificar_texto_bruto

LIMITE_BYTES = 50 * 1024 * 1024  # o mesmo teto por entrada do EPUB/DOCX
_MARCA_DE_TITULO = "\x01"  # acompanha a linha do título pela extração; não existe em texto de verdade
_TAGS_FORA = ("script", "style", "nav", "title", "noscript", "template")  # o head só tem texto nestas
_RE_ESPACOS = re.compile(r"[ \t\r\n\f\v]+")
_RE_CHARSET = re.compile(rb"<meta[^>]+?charset\s*=\s*[\"']?\s*([\w.:-]+)", re.IGNORECASE)


def _codificacao_do_meta(dados: bytes):
    achado = _RE_CHARSET.search(dados[:65536])
    if not achado:
        return None
    try:
        nome = codecs.lookup(achado.group(1).decode("ascii")).name
    except LookupError:
        return None
    # Um <meta> lido como ASCII não pode estar em UTF-16/32.
    if nome.startswith(("utf-16", "utf-32")):
        return None
    # Como nos navegadores: quem declara latin-1 ou ASCII costuma ter gravado em cp1252.
    return "cp1252" if nome in ("iso8859-1", "ascii") else nome


def _decodificar(dados: bytes) -> str:
    com_bom = dados.startswith((codecs.BOM_UTF8, codecs.BOM_UTF16_LE, codecs.BOM_UTF16_BE))
    codificacao = None if com_bom else _codificacao_do_meta(dados)
    if codificacao:
        try:
            return dados.decode(codificacao, errors="replace")
        except (LookupError, ValueError):  # nome que o Python conhece, mas não é de texto ("base64", "idna")
            pass
    return decodificar_texto_bruto(dados)


def _pedacos(raiz, marcar_titulos: bool) -> list:
    """Texto visível em pedaços, com "\n" nas fronteiras de bloco, numa passada só e sem recursão pela árvore.
    Não usa o _texto_de_capitulo_xhtml do EPUB: num arquivo grande, inserir as quebras na árvore leva minutos."""
    pedacos = []
    pilha = [(filho, False) for filho in reversed(raiz.contents)]
    while pilha:
        no, em_pre = pilha.pop()
        if no is None:  # fim de um bloco
            pedacos.append("\n")
        elif isinstance(no, NavigableString):
            if type(no) in (NavigableString, CData):
                # Em <pre> a quebra do fonte é quebra de linha de verdade.
                pedacos.append(str(no) if em_pre else _RE_ESPACOS.sub(" ", no))
        elif marcar_titulos and no.name in ("h1", "h2", "h3"):
            texto = " ".join("".join(_pedacos(no, False)).split())
            pedacos.append(f"\n{_MARCA_DE_TITULO}{texto}\n")
        elif no.name not in _TAGS_FORA:
            if no.name == "br" or no.name in _TAGS_DE_BLOCO_EPUB:
                pedacos.append("\n")
            if no.name in _TAGS_DE_BLOCO_EPUB:
                pilha.append((None, False))
            pilha.extend((filho, em_pre or no.name == "pre") for filho in reversed(no.contents))
    return pedacos


def extrair_blocos(caminho: str) -> list:
    """Lista de (parágrafo, eh_titulo_de_capitulo), na ordem da página."""
    with open(caminho, "rb") as entrada:
        dados = entrada.read(LIMITE_BYTES + 1)
    if len(dados) > LIMITE_BYTES:
        raise ValueError("invalido: HTML grande demais")
    soup = BeautifulSoup(_decodificar(dados).replace(_MARCA_DE_TITULO, ""), "html.parser")
    blocos = []
    for linha in "".join(_pedacos(soup, True)).split("\n"):
        texto = " ".join(linha.replace(_MARCA_DE_TITULO, "").split())
        if texto:
            blocos.append((texto, _MARCA_DE_TITULO in linha))
    if not blocos:
        raise ValueError("vazio: HTML sem texto")
    return blocos
