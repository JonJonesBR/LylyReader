"""
artigo_web.py - Tira o texto do artigo de uma página da web já baixada (importar de um link).

Escolhe o corpo do artigo e descarta menu, rodapé, comentários, propaganda e listas de "leia também". O resultado é
gravado como um HTML simples (título, subtítulos e parágrafos), que segue pelo mesmo caminho dos livros em HTML. Nada
além da página é baixado.
"""
import html
import re

from bs4 import BeautifulSoup, NavigableString, Tag

from html_extract import decodificar_html
from utils import pedacos_de_texto

LIMITE_BYTES = 8 * 1024 * 1024  # o mesmo teto de LinkDeLivro.MAX_BYTES_PAGINA
LIMITE_DE_TAGS = 100_000  # aberturas e fechamentos; é o que pesa na memória (um verbete enorme da Wikipédia tem 33 mil)
MINIMO_DE_TEXTO = 250  # menos que isso é tela de login, aviso de cookies ou página montada por JavaScript
TAMANHO_DO_TITULO = 200
_FRASE_SOLTA = 40  # texto fora de parágrafo só conta para achar o corpo a partir deste tamanho
_NIVEIS_ACIMA = 4
_CONVITE_CURTO = 300
_MANCHETE = 35

_SEM_TEXTO = (
    "script", "style", "noscript", "template", "title", "iframe", "svg", "select", "textarea", "button", "video",
    "audio", "object", "canvas", "figcaption",
)
_RUIDO = ("nav", "footer", "aside", "header", "form", "dialog", "menu")
_PARAGRAFOS = ("p", "li", "blockquote", "pre", "dd")
_TITULOS = ("h1", "h2", "h3", "h4", "h5", "h6")

# Comentários dos leitores podem ter mais texto que o artigo: saem mesmo quando são a maior parte da página.
_COMENTARIOS = {
    "comments", "comentarios", "comments-area", "comments-section", "comments-wrapper", "comment-list", "commentlist",
    "disqus_thread", "respond",
}
_SO_PARA_LEITOR_DE_TELA = {"sr-only", "screen-reader-text", "visually-hidden"}
_NOMES_DE_RUIDO = {"widget", "widget-area", "wp-caption-text", "caption"}
_RE_RUIDO = re.compile(
    r"(?:^|[\s_-])(?:related|relacionad[oa]s?|shar(?:e|ing)|compartilh\w*|social|sidebar|newsletter|promo\w*|advert\w*"
    r"|publicidade|ads?|cookies?|consent|breadcrumbs?|pagination|paginacao|tags|menu|popup|modal|paywall|recomend\w*"
    r"|recommend\w*|outbrain|taboola|byline|infobox|navbox|hatnote|reflist|references?|toc|noprint|printfooter"
    r"|editsection|metadata|sr-only|screen-reader-text|visually-hidden|catlinks|author-(?:box|bio)|leia-(?:tambem|mais)"
    r"|read-more|skip-link|jp-relatedposts|sharedaddy)(?:$|[\s_-])"
)
_RE_CONVITE = re.compile(
    r"\W*(?:leia (?:também|mais|ainda)|veja (?:também|mais)|saiba mais|confira|clique aqui|assine|siga |receba "
    r"|read (?:more|also)|see also|related|subscribe|sign up|follow |lea también|lee también|ver más"
    r"|te puede interesar)",
    re.IGNORECASE,
)
_RE_AVISO = re.compile(
    r"\W*(?:(?:continua (?:depois|após) d?a )?publicidade|continue lendo|ouça (?:este|o) (?:artigo|texto)|compartilhe"
    r"|(?:leia|veja|ver|saiba) (?:também|mais)|(?:read|learn|see) (?:more|also)|(?:leer|ver) más|lea también"
    r"|advertisement|continue reading|listen to this article|publicidad|sigue leyendo|imprimir|voltar ao topo)\W*",
    re.IGNORECASE,
)
_RE_CREDITO = re.compile(
    r"(?:.{0,200}[—–-] Foto: .{1,80}|(?:Crédito|Legenda da foto|Image (?:source|caption)), [A-ZÀ-Ý].{0,120}(?<![.!?]))"
)
# Marcas que não existem em texto de verdade: linha de título (com o nível), começo e fim de link.
_MARCA = "\x01"
_RE_LINHA_DE_TITULO = re.compile(r"\x01([2-6])")
_RE_LINK = re.compile(r"\x02[^\x02\x03]*\x03")
_RE_SEM_TAGS = re.compile(r"<(?:(script|style)\b|!--)", re.IGNORECASE)
_RE_CONTROLE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")


def _percorrer(raiz):
    """Tudo o que há dentro de raiz, na ordem da página. Segue só contents: _remover não mexe nas ligações internas do
    bs4 (descendants e get_text ainda passariam pelo que saiu)."""
    pilha = list(reversed(raiz.contents))
    while pilha:
        no = pilha.pop()
        yield no
        if isinstance(no, Tag):
            pilha.extend(reversed(no.contents))


def _tags(raiz) -> list:
    return [no for no in _percorrer(raiz) if isinstance(no, Tag)]


class _Pesos:
    """Quanto texto cada tag guarda: de artigo (parágrafos, fora de links), no total e dentro de links; e quantos
    parágrafos há dentro dela."""

    def __init__(self, raiz):
        self._pesos = {id(raiz): [0, 0, 0, 0]}
        onde = {id(raiz): (False, False)}
        tags = []
        for no in _percorrer(raiz):
            pai = id(no.parent)
            em_paragrafo, em_link = onde[pai]
            if isinstance(no, Tag):
                onde[id(no)] = (em_paragrafo or no.name in _PARAGRAFOS, em_link or no.name == "a")
                self._pesos[id(no)] = [0, 0, 0, 0]
                tags.append(no)
            elif type(no) is NavigableString:
                self._contar(self._pesos[pai], len(no.strip()), em_paragrafo, em_link)
        # A ordem inversa do documento garante que cada tag já somou as de dentro.
        for tag in reversed(tags):
            pai = self._pesos[id(tag.parent)]
            for i, valor in enumerate(self._pesos[id(tag)]):
                pai[i] += valor
            pai[3] += tag.name in _PARAGRAFOS

    @staticmethod
    def _contar(pesos, tamanho, em_paragrafo, em_link):
        pesos[1] += tamanho
        if em_link:
            pesos[2] += tamanho
        elif em_paragrafo or tamanho >= _FRASE_SOLTA:
            pesos[0] += tamanho

    def corpo(self, tag) -> int:
        return self._pesos[id(tag)][0]

    def total(self, tag) -> int:
        return self._pesos[id(tag)][1]

    def parte_em_links(self, tag) -> float:
        _, total, em_links, _ = self._pesos[id(tag)]
        return em_links / total if total else 0.0

    def tem_paragrafos(self, tag) -> bool:
        return self._pesos[id(tag)][3] > 0


def _tags_demais(pagina: str) -> bool:
    """Estimativa sem montar a árvore: o que há dentro de scripts, estilos e comentários não vira tag. O teto geral
    segura a página que tenta enganar a conta."""
    if pagina.count("<") > 3 * LIMITE_DE_TAGS:
        return True
    total, inicio = 0, 0
    while abre := _RE_SEM_TAGS.search(pagina, inicio):
        fim = f"</{abre.group(1)}\\s*>" if abre.group(1) else "-->"
        fecha = re.compile(fim, re.IGNORECASE).search(pagina, abre.end())
        if fecha is None:
            break
        total += pagina.count("<", inicio, abre.start())
        inicio = fecha.end()
    return total + pagina.count("<", inicio) > LIMITE_DE_TAGS


def _classes(tag) -> list:
    classes = tag.get("class") or []
    return (classes if isinstance(classes, str) else " ".join(classes)).lower().split()


def _id(tag) -> str:
    return (tag.get("id") or "").strip().lower()


def _eh_comentarios(tag) -> bool:
    return tag.name not in _TITULOS and not _COMENTARIOS.isdisjoint([*_classes(tag), _id(tag)])


def _acima(tag, nomes: tuple):
    """A tag mais próxima com um desses nomes, só alguns níveis acima: é onde fica o cabeçalho de um artigo."""
    for _ in range(_NIVEIS_ACIMA):
        tag = tag.parent
        if tag is None or tag.name in nomes:
            return tag
    return None


def _no_cabecalho_do_artigo(tag) -> bool:
    """Não vale o cabeçalho de uma seção do artigo: o título dele abre um capítulo."""
    cabecalho = _acima(tag, ("header",))
    dono = _acima(cabecalho, ("article", "section")) if cabecalho else None
    return dono is not None and dono.name == "article"


def _eh_corpo_declarado(tag) -> bool:
    return tag.name in ("article", "main") or tag.get("role") == "main" or "articleBody" in (tag.get("itemprop") or "")


def _parece_ruido(tag) -> bool:
    if tag.has_attr("hidden") or tag.get("aria-hidden") == "true":
        return True
    classes = _classes(tag)
    if tag.name in _TITULOS:
        return not _SO_PARA_LEITOR_DE_TELA.isdisjoint(classes)
    if tag.name in _RUIDO:
        # O cabeçalho do artigo traz a linha-fina; o da página, só o logotipo e o menu.
        return tag.name != "header" or _acima(tag, ("article",)) is None
    # O id de uma seção ou de um parágrafo costuma vir do título ("como-compartilhar"): só vale o nome inteiro.
    inteiro = tag.name in ("section", "p") or "section" in classes
    # Dentro de um título ele é a âncora do próprio título (<h2><span id="Impacto_social">, na Wikipédia).
    nome_da_caixa = "" if _acima(tag, _TITULOS) else _id(tag)
    pelo_id = (_RE_RUIDO.fullmatch if inteiro else _RE_RUIDO.search)(nome_da_caixa) is not None
    return pelo_id or not _NOMES_DE_RUIDO.isdisjoint(classes) or any(_RE_RUIDO.search(nome) for nome in classes)


def _eh_convite(tag, pesos) -> bool:
    """Parágrafo ou lista que só leva a outras páginas ("Leia também: ...", manchetes relacionadas)."""
    if tag.name in ("ul", "ol"):
        itens = len(tag.find_all("li", recursive=False))
        return itens > 1 and pesos.parte_em_links(tag) >= 0.9 and pesos.total(tag) >= _MANCHETE * itens
    if tag.name not in _PARAGRAFOS or pesos.tem_paragrafos(tag) or not 0 < pesos.total(tag) < _CONVITE_CURTO:
        return False
    return pesos.parte_em_links(tag) >= 0.5 and _RE_CONVITE.match(_texto(tag)) is not None


def _texto(tag) -> str:
    return _uma_linha("".join(pedacos_de_texto(tag)))


def _remover(tags):
    """Tira as tags da árvore, um pai de cada vez: o decompose do bs4 procura cada tag entre todas as irmãs."""
    fora = {id(tag) for tag in tags}
    pais = {id(tag.parent): tag.parent for tag in tags}
    for pai in pais.values():
        pai.contents = [no for no in pai.contents if id(no) not in fora]


def _limpar(corpo):
    """Tira o que não é artigo. O que guarda metade ou mais do texto fica: é a moldura da página, não ruído
    (há site com a página inteira dentro de um <form> ou de uma <div class="with-sidebar">)."""
    _remover([t for t in _tags(corpo) if t.name in _SEM_TEXTO or _eh_comentarios(t)])
    pesos = _Pesos(corpo)
    metade = pesos.corpo(corpo) / 2
    _remover([
        tag for tag in _tags(corpo)
        if not _eh_corpo_declarado(tag) and _parece_ruido(tag) and (pesos.corpo(tag) < metade or not metade)
    ])
    pesos = _Pesos(corpo)
    _remover([tag for tag in _tags(corpo) if _eh_convite(tag, pesos)])


def _achar_artigo(corpo):
    """A tag que o site declara como artigo; sem ela, a menor que ainda guarda quase todo o texto."""
    pesos = _Pesos(corpo)
    total = pesos.corpo(corpo)
    declaradas = [tag for tag in _tags(corpo) if _eh_corpo_declarado(tag)]
    # Do mais preciso ao mais amplo: o corpo do artigo, o artigo, a parte principal da página.
    for serve in (lambda t: t.get("itemprop"), lambda t: t.name == "article", lambda t: True):
        melhor = max(filter(serve, declaradas), key=pesos.corpo, default=None)
        if melhor is not None and pesos.corpo(melhor) * 2 >= total:
            return melhor
    atual = corpo
    while True:
        filhas = [filha for filha in atual.children if isinstance(filha, Tag)]
        maior = max(filhas, key=pesos.corpo, default=None)
        if maior is None or maior.name in _PARAGRAFOS or pesos.corpo(maior) < 0.85 * pesos.corpo(atual):
            return atual
        atual = maior


def _uma_linha(texto: str) -> str:
    return " ".join(_RE_CONTROLE.sub("", texto).split())


def _eh_o_titulo(h1: str, declarado: str) -> bool:
    if not h1 or h1 not in declarado:
        return False
    depois = declarado[len(h1):].lstrip()[:1] if declarado.startswith(h1) else ""
    return len(h1) * 2 >= len(declarado) or depois in tuple("|–—-·»")


def _titulo_da_pagina(soup) -> str:
    og = soup.find("meta", attrs={"property": "og:title"})
    declarado = _uma_linha(og.get("content") or "") if og else ""
    titulos = [_uma_linha(h1.get_text()) for h1 in soup.find_all("h1", limit=5)]
    if declarado:
        # "Título | Nome do site" ou "Autor: título": o h1 traz só o título (e o do logotipo, só o nome do site).
        return max((h1 for h1 in titulos if _eh_o_titulo(h1, declarado)), key=len, default=declarado)
    da_aba = _uma_linha(soup.title.get_text()) if soup.title else ""
    # O primeiro h1 pode ser o logotipo: vale o que também aparece no título da aba.
    return next((h1 for h1 in titulos if h1 and h1 in da_aba), da_aba or next(filter(None, titulos), ""))


def _marcar(tag) -> str:
    # A linha-fina no cabeçalho do artigo às vezes é um h2: é texto, não o começo de um capítulo.
    marca = "" if _no_cabecalho_do_artigo(tag) else f"{_MARCA}{max(2, int(tag.name[1]))}"
    return f"\n{marca}{_texto(tag)}\n"


def _marcar_link(tag) -> str:
    linhas = "".join(pedacos_de_texto(tag, (), dict.fromkeys(_TITULOS, _marcar))).split("\n")
    # Só as linhas de texto comum: o link que abraça um cartão inteiro pode ter um título dentro.
    return "\n".join(ln if not ln.strip() or ln.startswith(_MARCA) else f"\x02{ln}\x03" for ln in linhas)


def _so_links(linha: str) -> bool:
    resto = _RE_LINK.sub("", linha)
    return len(resto) < len(linha) and not any(letra.isalnum() for letra in resto)


def _sem_links_no_fim(linhas: list) -> list:
    """Depois do texto costumam vir assuntos e botões, cada um só um link."""
    fim = len(linhas)
    while fim and (not linhas[fim - 1].strip() or _so_links(linhas[fim - 1])):
        fim -= 1
    return linhas[:fim]


def _blocos(artigo, titulo: str) -> list:
    """(nível, texto) na ordem da página; nível 0 é parágrafo. Título sem nada embaixo não entra."""
    blocos = []
    troca = dict.fromkeys(_TITULOS, _marcar)
    troca["a"] = _marcar_link
    for linha in _sem_links_no_fim("".join(pedacos_de_texto(artigo, (), troca)).split("\n")):
        marca = _RE_LINHA_DE_TITULO.match(linha)
        nivel = int(marca.group(1)) if marca else 0
        texto = _uma_linha(linha[marca.end():] if marca else linha)
        # O título já abre o livro; no começo da página ele costuma vir de novo.
        repetido = texto.casefold() == titulo.casefold() and (nivel or len(blocos) < 5)
        if not texto or _eh_sobra(texto) or repetido:
            continue
        while nivel and blocos and blocos[-1][0] >= nivel:
            blocos.pop()
        blocos.append((nivel, texto))
    while blocos and blocos[-1][0]:
        blocos.pop()
    return blocos


def _eh_sobra(texto: str) -> bool:
    return bool(_RE_AVISO.fullmatch(texto) or _RE_CREDITO.fullmatch(texto))


def _montar(titulo: str, blocos: list) -> str:
    linhas = [f"<h1>{html.escape(titulo)}</h1>"] if titulo else []
    for nivel, texto in blocos:
        tag = f"h{nivel}" if nivel else "p"
        linhas.append(f"<{tag}>{html.escape(texto)}</{tag}>")
    cabeca = f'<head><meta charset="utf-8"><title>{html.escape(titulo)}</title></head>'
    return f"<!DOCTYPE html>\n<html>{cabeca}<body>\n" + "\n".join(linhas) + "\n</body></html>\n"


def extrair_artigo(caminho: str, destino: str, charset=None):
    """Grava em destino o artigo da página de caminho e devolve o título ("" quando a página não tem um).
    None: a página não tem um texto para ler. charset é o que o servidor informou, se informou."""
    with open(caminho, "rb") as entrada:
        dados = entrada.read(LIMITE_BYTES + 1)
    if len(dados) > LIMITE_BYTES:
        return None
    pagina = _RE_CONTROLE.sub("", decodificar_html(dados, charset))
    if _tags_demais(pagina):
        return None
    soup = BeautifulSoup(pagina, "html.parser")
    titulo = _titulo_da_pagina(soup)[:TAMANHO_DO_TITULO].strip()
    corpo = soup.body or soup
    _limpar(corpo)
    blocos = _blocos(_achar_artigo(corpo), titulo)
    if sum(len(texto) for nivel, texto in blocos if not nivel) < MINIMO_DE_TEXTO:
        return None
    with open(destino, "w", encoding="utf-8") as saida:
        saida.write(_montar(titulo, blocos))
    return titulo
