"""Extração de estrutura de parágrafos, estilos inline leves e limpeza de cabeçalhos/rodapés de PDF."""

from __future__ import annotations

import collections
import re
from typing import Iterable

TIPO_CORPO = "p"
TIPO_TITULO = "h1"
TIPO_SUBTITULO = "h2"
TIPO_CITACAO = "q"
TIPO_SEPARADOR = "hr"
TIPO_LISTA = "li"

_RE_SEPARADOR = re.compile(r"^[\s*\-—–=~•#·.]{3,}$")
_RE_CAPITULO = re.compile(
    r"^(?:cap[ií]tulo|chapter|parte|part|pr[oó]logo|ep[ií]logo|prologue|epilogue|livro|book)\b.{0,60}$",
    re.IGNORECASE,
)
_RE_ROMANO = re.compile(r"^[IVXLCDM]{1,7}\.?$")
_RE_NUM_PAGINA = re.compile(r"^(?:[-—–•\s]*\d{1,4}[-—–•\s]*|(?:p[aá]g(?:ina)?\.?|page|p\.)\s*\d{1,4})$", re.IGNORECASE)
_RE_LISTA = re.compile(r"^(?:[•▪◦*]\s+|\d{1,3}[.)]\s+).+")
_RE_ESPACOS = re.compile(r"\s+")
_RE_NOTA_COLCHETES = re.compile(r"\[\d{1,3}\]")
_RE_NOTA_SOBRESCRITO = re.compile(r"[¹²³⁴⁵⁶⁷⁸⁹⁰]+")
_UNIDADES_MEDIDA = frozenset({"m", "km", "cm", "mm", "dm", "hm", "dam"})

_TAGS_ITALICO = frozenset({"em", "i", "cite", "emphasis"})
_TAGS_NEGRITO = frozenset({"strong", "b"})
_TAGS_NOTA = frozenset({"sup"})
_CLASSES_TITULO = ("title", "titulo", "chapter", "capitulo", "heading", "cabecalho")
_CLASSES_CITACAO = ("quote", "blockquote", "epigraph", "epigrafe", "letter", "carta", "cite")


def eh_separador_cena(texto: str) -> bool:
    limpo = texto.strip()
    return bool(limpo) and bool(_RE_SEPARADOR.match(limpo)) and not any(c.isalnum() for c in limpo)


def inferir_tipo_bloco(texto: str, eh_titulo: bool = False, tag_nome: str = "", classes: Iterable[str] = ()) -> str:
    """Classifica o tipo estrutural de um bloco ('p', 'h1', 'h2', 'q', 'hr', 'li')."""
    limpo = texto.strip()
    if not limpo:
        return TIPO_CORPO
    if eh_separador_cena(limpo):
        return TIPO_SEPARADOR
    nome = (tag_nome or "").lower()
    if eh_titulo or nome in ("h1", "h2"):
        return TIPO_TITULO
    if nome in ("h3", "h4"):
        return TIPO_SUBTITULO
    if nome == "blockquote":
        return TIPO_CITACAO
    if nome == "li":
        return TIPO_LISTA
    cls_str = " ".join(str(c).lower() for c in classes)
    if any(k in cls_str for k in _CLASSES_CITACAO):
        return TIPO_CITACAO
    if len(limpo) <= 90 and (any(k in cls_str for k in _CLASSES_TITULO) or _RE_CAPITULO.match(limpo)):
        return TIPO_TITULO
    if len(limpo) <= 220 and _RE_LISTA.match(limpo):
        return TIPO_LISTA
    return TIPO_CORPO


def extrair_texto_e_estilos_html(tag) -> tuple[str, list[list]]:
    """Extrai texto normalizado e spans inline `[inicio, fim, codigo]` ('i', 'b', 'n') de um nó BeautifulSoup."""
    partes: list[str] = []
    estilos_brutos: list[tuple[int, int, str]] = []
    comprimento = 0
    ultimo_espaco = True

    def _emitir_texto(bruto: str, estilos_ativos: set[str]) -> None:
        nonlocal comprimento, ultimo_espaco
        if not bruto:
            return
        # Normaliza sequências de espaços em um único espaço sem deixar espaço no início.
        tokens = _RE_ESPACOS.split(bruto)
        for idx, tok in enumerate(tokens):
            if idx > 0 and not ultimo_espaco and comprimento > 0:
                partes.append(" ")
                comprimento += 1
                ultimo_espaco = True
            if tok:
                if ultimo_espaco and comprimento > 0 and not partes[-1].endswith(" "):
                    partes.append(" ")
                    comprimento += 1
                pos_ini = comprimento
                partes.append(tok)
                comprimento += len(tok)
                ultimo_espaco = False
                for codigo in estilos_ativos:
                    estilos_brutos.append((pos_ini, comprimento, codigo))
        if bruto[-1].isspace() and comprimento > 0 and not ultimo_espaco:
            ultimo_espaco = True

    if not hasattr(tag, "children"):
        bruto = tag.get_text() if hasattr(tag, "get_text") else str(tag)
        return " ".join(bruto.split()).strip(), []

    def _caminhar(no, estilos_ativos: set[str]) -> None:
        if type(no).__name__ in ("Comment", "ProcessingInstruction", "Declaration", "Doctype", "CData"):
            return
        if isinstance(no, str):
            _emitir_texto(str(no), estilos_ativos)
            return
        nome = (getattr(no, "name", None) or "").lower()
        novos = set(estilos_ativos)
        if nome in _TAGS_ITALICO:
            novos.add("i")
        if nome in _TAGS_NEGRITO:
            novos.add("b")
        if nome in _TAGS_NOTA:
            novos.add("n")
        else:
            attrs = getattr(no, "attrs", None) or {}
            style = str(attrs.get("style") or "").lower()
            if "italic" in style:
                novos.add("i")
            if "bold" in style:
                novos.add("b")
            epub_type = str(attrs.get("epub:type") or attrs.get("role") or "").lower()
            if "noteref" in epub_type or "footnote" in epub_type:
                novos.add("n")
        for filho in getattr(no, "children", ()):
            _caminhar(filho, novos)

    _caminhar(tag, set())
    texto = "".join(partes).strip()
    if not texto or not estilos_brutos:
        return texto, []

    # Funde spans contíguos do mesmo tipo (separados no máximo por 1 espaço).
    por_tipo: dict[str, list[list[int]]] = {}
    for ini, fim, cod in estilos_brutos:
        ini = max(0, min(ini, len(texto)))
        fim = max(ini, min(fim, len(texto)))
        if fim <= ini:
            continue
        lista = por_tipo.setdefault(cod, [])
        if lista and ini <= lista[-1][1] + 1:
            lista[-1][1] = max(lista[-1][1], fim)
        else:
            lista.append([ini, fim])

    resultado: list[list] = []
    for cod, intervalos in por_tipo.items():
        for ini, fim in intervalos:
            # Não polui um parágrafo inteiro de itálico/negrito só quando for citação já estilizada;
            # mantém spans reais de ênfase e pensamento.
            resultado.append([ini, fim, cod])
    resultado.sort(key=lambda item: (item[0], item[1], item[2]))
    return texto, resultado


def limpar_cabecalhos_rodapes_pdf(paginas_linhas: list[list[str]]) -> list[list[str]]:
    """Remove cabeçalhos/rodapés repetitivos e números de página soltos de páginas extraídas de PDF.

    Uma linha curta (<= 80 chars) que aparece como primeira ou última linha em >= 3 páginas
    e em >= 30% das páginas é tratada como cabeçalho/rodapé corrente e removida.
    """
    n_paginas = len(paginas_linhas)
    if n_paginas < 3:
        return [
            [ln for ln in linhas if not _RE_NUM_PAGINA.match(ln.strip())]
            for linhas in paginas_linhas
        ]

    topo_counts: collections.Counter[str] = collections.Counter()
    base_counts: collections.Counter[str] = collections.Counter()
    for linhas in paginas_linhas:
        limpas = [ln.strip() for ln in linhas if ln.strip()]
        if not limpas:
            continue
        primeira = _normalizar_chave_borda(limpas[0])
        ultima = _normalizar_chave_borda(limpas[-1])
        if primeira:
            topo_counts[primeira] += 1
        if ultima and len(limpas) > 1:
            base_counts[ultima] += 1

    limiar = max(3, int(n_paginas * 0.30))
    cabecalhos = {k for k, v in topo_counts.items() if v >= limiar}
    rodapes = {k for k, v in base_counts.items() if v >= limiar}

    saida: list[list[str]] = []
    for linhas in paginas_linhas:
        limpas = [ln.strip() for ln in linhas if ln.strip()]
        if limpas and _normalizar_chave_borda(limpas[0]) in cabecalhos:
            limpas = limpas[1:]
        if limpas and _normalizar_chave_borda(limpas[-1]) in rodapes:
            limpas = limpas[:-1]
        limpas = [ln for ln in limpas if not _RE_NUM_PAGINA.match(ln)]
        saida.append(limpas)
    return saida


def _normalizar_chave_borda(linha: str) -> str:
    limpa = linha.strip()
    if not limpa or len(limpa) > 80:
        return ""
    # Remove números variáveis de página no cabeçalho/rodapé ("Capítulo 1 — 42" → "capítulo —").
    chave = re.sub(r"\d+", "", limpa).strip(" -—–|·•\t").lower()
    chave = _RE_ESPACOS.sub(" ", chave)
    return chave if len(chave) >= 2 else ""


def _precedido_por_unidade(texto: str, pos: int) -> bool:
    fim = pos
    ini = fim
    while ini > 0 and texto[ini - 1].isalpha():
        ini -= 1
    if ini == fim:
        return False
    return texto[ini:fim].lower() in _UNIDADES_MEDIDA


def remover_marcadores_nota_para_fala(texto: str) -> str:
    """Remove marcadores numéricos de nota (`[1]`, `¹`) apenas na voz, preservando `m²`/`km²`."""
    if not texto:
        return texto
    s = _RE_NOTA_COLCHETES.sub("", texto)
    s = _RE_NOTA_SOBRESCRITO.sub(
        lambda m: m.group(0) if _precedido_por_unidade(s, m.start()) else "",
        s,
    )
    s = re.sub(r" {2,}", " ", s)
    s = re.sub(r" ([.,;:!?])", r"\1", s)
    return s.strip()


def limpar_linhas_separadoras_para_fala(texto: str) -> str:
    """Remove linhas puramente separadoras (`* * *`, `— — —`) para que não sejam lidas em voz alta."""
    if not texto:
        return texto
    linhas_limpas = []
    for linha in texto.splitlines():
        if inferir_tipo_bloco(linha) == "hr":
            continue
        linhas_limpas.append(linha)
    return "\n".join(linhas_limpas)


def ajustar_pausas_editoriais(
    chunks: list[str],
    pausas_blocos: list[int],
    pausa_padrao_ms: int,
) -> list[int]:
    """Dá uma pausa um pouco mais solene após blocos de título/subtítulo no audiobook."""
    if not chunks or len(pausas_blocos) != len(chunks):
        return list(pausas_blocos)
    pausa_titulo = max(int(pausa_padrao_ms * 1.5), 950)
    ajustadas = list(pausas_blocos)
    for i, bloco in enumerate(chunks):
        if inferir_tipo_bloco(bloco) in ("h1", "h2"):
            ajustadas[i] = max(ajustadas[i], pausa_titulo)
    return ajustadas
