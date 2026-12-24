"""
smart_cleaner.py - Limpeza inteligente de texto para narração TTS.
Remove sumário, notas de rodapé, dedicatórias e cabeçalhos/rodapés.
Retorna (texto_limpo, relatorio, spans_removidos).
"""
import json
import re
from typing import List, Dict, Tuple, Any

# Versão desta limpeza. Os índices de parágrafo gravados (posição, marcadores, destaques, personagens) carregam a
# versão em que foram criados; ao subir este número, a migração (migracao_limpeza.py) leva esses dados para a nova.
# Deve bater com VERSAO_DA_LIMPEZA em VersaoDaLimpeza.kt (teste VersaoDaLimpezaTest).
VERSAO_LIMPEZA = 2

# ── Padrões de Sumário ────────────────────────────────────────────────────────

_TOC_HEADER = re.compile(
    r'(?im)^\s*(sumário|table\s+of\s+contents|índice|contents|'
    r'tabla\s+de\s+contenidos|contenido|index)\s*$'
)
# Linha típica de TOC: "Capítulo 1 ........... 42" ou "Introdução ......... 5"
_TOC_LINE = re.compile(r'^.{3,80}[\s.…·]{3,}\s*\d{1,4}\s*$')
# A mesma linha fora de um sumário: só com a sequência de pontos ("Ele esperou... 10" é frase do livro)
_TOC_LINE_SOLTA = re.compile(r'^.{3,80}?(?:(?:[.·]\s?){5,}|(?:…\s?){2,})\s*\d{1,4}\s*$')

# Item de sumário sem número de página: "Capítulo 3", "Parte II", "4. A partida", "IV - O retorno", "Prólogo".
# Título solto não conta: nada o distingue de um verso ou do começo do texto.
_NUMERAL = (
    r'(?:\d{1,3}|[ivxlc]{1,7}|um|uma|dois|duas|três|quatro|cinco|seis|sete|oito|nove|dez|one|two|three|four|five|six|'
    r'seven|eight|nine|ten|uno|dos|tres|cuatro|primeir[oa]|segund[oa]|terceir[oa]|first|second|third|primer[oa]?)'
)
_ITEM_ROTULADO = re.compile(
    r'^(?:(?:cap[ií]tulo|chapter|parte|part|livro|libro|book|volume|tomo|canto|ato|act|acto|cena|se[çc][ãa]o|section|'
    r'secci[óo]n|anexo|ap[êe]ndice|appendix)\s+' + _NUMERAL + r'\b.*'
    r'|(?:pr[óo]logo|prologue|ep[íi]logo|epilogue|pref[áa]cio|preface|posf[áa]cio|introdu[çc][ãa]o|introduction|'
    r'introducci[óo]n|agradecimentos|agradecimientos|acknowledg\w+|conclus[ãa]o|conclusion|conclusi[óo]n|bibliografia|'
    r'bibliograf[íi]a|bibliography|refer[êe]ncias|references|gloss[áa]rio|glossary|glosario)'
    r'(?:\s+(?:d[aeo]s?|del|al?|à|to|of)\s.*)?'
    r'|\d{1,3}\s*[.)–—-]\s*\S.*|[IVXLC]{1,7}\s*[.)–—-]\s+\S.*)$',
    re.IGNORECASE,
)

# ── Padrões de Nota de Rodapé ─────────────────────────────────────────────────

# "[1] Texto da nota" no início de parágrafo
_FOOTNOTE_LINE = re.compile(r'^\s*\[\d{1,3}\]\s+\S')
# "1. Ver ..." e "2) Cf. ..." no início de parágrafo: só com a remissão típica de nota. "Ver", "See" e "Véase" também
# começam frase comum, então exigem um sinal de referência no resto da linha ("1. Ver Platão, p. 42.").
_FOOTNOTE_REMISSIVA = re.compile(
    r'^\s*\d{1,3}[.)]\s+(?:(?:Vide|Apud)\b|(?:Ibid(?:em)?|Idem|Id)(?:[.,]|\s*$)|Cf\.|In:|Op\.\s*cit'
    r'|Dispon[ií]vel em|(?:Ver|See|Véase)\b.*(?:\b(?:pp?|págs?|caps?|vols?|n)\.\s*\d|\b(?:nota|note)\s+\d|\(\d{4}))',
    re.IGNORECASE,
)

# ── Padrões de Dedicatória / Epígrafe ─────────────────────────────────────────

# Só a linha que é o próprio título ("Dedicatória", "Epígrafe:"); frase que começa com "Aos meus" fica.
_DEDICATION_HEADER = re.compile(
    r'(?i)^\s*(dedicatória|dedicatoria|dedication|epígrafe|epigrafe|epigraph)\s*[:.]?\s*$'
)

# ── Padrões de Cabeçalho/Rodapé (PDF) ────────────────────────────────────────

# Linha repetida em muitas páginas detectada externamente; aqui apenas linhas
# muito curtas que parecem numeração de página isolada
_PAGE_NUMBER = re.compile(
    r'^\s*(?:[-–—]\s*)?(?:(?:p[aá]gina|page|p[áa]g\.?)\s*)?'
    r'\d{1,4}(?:\s*(?:/|de|of)\s*\d{1,4})?(?:\s*[-–—])?\s*$',
    re.IGNORECASE,
)
_DECORATIVE_LINE = re.compile(r'^\s*([*_=-])\1{2,}\s*$')

# Fala (começa com travessão ou aspas) ou frase (termina com pontuação final): não é cabeçalho nem item de sumário
_FALA_OU_FRASE = re.compile(r'^[-–—"“«]|[.!?…]["”»)]?$')


def _classificar_linha(linha: str) -> str | None:
    """Retorna categoria da linha se não-narrativa, ou None se narrativa."""
    s = linha.strip()
    if not s:
        return None
    if _TOC_HEADER.match(s):
        return "sumário"
    if len(s) <= 120 and _TOC_LINE_SOLTA.match(s):
        return "sumário"
    if _FOOTNOTE_LINE.match(s) or _FOOTNOTE_REMISSIVA.match(s):
        return "nota_rodape"
    if _DEDICATION_HEADER.match(s):
        return "dedicatoria"
    if _PAGE_NUMBER.match(s):
        return "paginacao"
    if _DECORATIVE_LINE.match(s):
        return "decoracao"
    return None


def _item_de_sumario(s: str) -> bool:
    """Linha com cara de item de sumário: com número de página, ou rotulada/numerada e sem cara de fala ou frase."""
    if len(s) > 100:
        return False
    if _TOC_LINE.match(s):
        return True
    if len(s) > 80 or s[-1] in ",;:" or _FALA_OU_FRASE.search(s):
        return False
    return bool(_ITEM_ROTULADO.match(s))


def _detectar_bloco_toc(linhas: List[str]) -> List[bool]:
    """
    Marca linhas de sumário: o cabeçalho (Sumário, Índice...) e os itens seguidos, desde que haja pelo menos 2.
    O bloco para na primeira linha que não é claramente um item, ou que repete um já visto (é o título no texto).
    Na dúvida a linha fica: ler um título a mais é melhor que perder texto do livro.
    """
    marcadas = [False] * len(linhas)
    i = 0
    while i < len(linhas):
        if not _TOC_HEADER.match(linhas[i].strip()):
            i += 1
            continue
        vistos = set()
        itens = []
        j = i + 1
        while j < len(linhas):
            s = linhas[j].strip()
            if s:
                if not _item_de_sumario(s):
                    break
                chave = re.sub(r"\d{1,4}$", "", s).rstrip(" \t.…·").casefold() if _TOC_LINE.match(s) else s.casefold()
                if chave in vistos:
                    break
                vistos.add(chave)
                itens.append(j)
            j += 1
        if len(itens) >= 2:
            for k in range(i, itens[-1] + 1):
                marcadas[k] = True
            i = itens[-1] + 1
        else:
            i += 1
    return marcadas


def _detectar_cabecalhos_rodape_pdf(linhas: List[str]) -> List[bool]:
    """
    Detecta cabeçalhos/rodapés repetidos em PDF.
    Uma linha é considerada header/footer se aparece em ≥5% das linhas.
    """
    if len(linhas) < 20:
        return [False] * len(linhas)

    from collections import Counter
    # Conta frequência de cada linha (normalizada)
    contagem = Counter(l.strip() for l in linhas if l.strip())
    total_nao_vazias = sum(1 for l in linhas if l.strip())
    threshold = max(3, total_nao_vazias * 0.05)  # aparece em ≥5% das linhas

    marcadas = []
    for linha in linhas:
        s = linha.strip()
        # Linha curta (< 60 chars) que aparece muitas vezes = header/footer
        if s and len(s) < 60 and contagem[s] >= threshold and not _FALA_OU_FRASE.search(s):
            marcadas.append(True)
        else:
            marcadas.append(False)
    return marcadas


def smart_clean_for_tts(
    texto: str,
    formato: str,
    idioma: str = "pt"
) -> Tuple[str, List[Dict[str, Any]], List[Tuple[int, int]]]:
    """
    Limpa texto para narração TTS.

    Args:
        texto:   Texto bruto extraído do arquivo.
        formato: Extensão do arquivo: "epub", "pdf", "txt", "docx", "md".

    Returns:
        Tupla (texto_limpo, relatorio, spans_removidos):
          - texto_limpo:    Texto após remoção dos trechos não-narrativos.
          - relatorio:      Lista de dicts {"tipo": str, "linhas": int}.
          - spans_removidos: Lista de (inicio_char, fim_char) no texto original.
    """
    linhas = texto.splitlines()
    n = len(linhas)

    # Máscara: True = remover esta linha
    remover = [False] * n

    # 1. Detectar blocos de TOC
    toc_mask = _detectar_bloco_toc(linhas)
    for i in range(n):
        if toc_mask[i]:
            remover[i] = True

    # 2. Detectar cabeçalhos/rodapés (apenas para PDF)
    if formato.lower() == "pdf":
        hf_mask = _detectar_cabecalhos_rodape_pdf(linhas)
        for i in range(n):
            if hf_mask[i]:
                remover[i] = True

    # 3. Classificar linhas individualmente
    tipos_removidos: Dict[str, int] = {}
    for i, linha in enumerate(linhas):
        if not remover[i]:
            tipo = _classificar_linha(linha)
            if tipo:
                remover[i] = True
                tipos_removidos[tipo] = tipos_removidos.get(tipo, 0) + 1

    # 4. Construir spans removidos (em chars do texto original)
    #    e montar texto limpo
    spans: List[Tuple[int, int]] = []
    linhas_limpas: List[str] = []
    char_offset = 0

    for i, linha in enumerate(linhas):
        comprimento = len(linha) + 1  # +1 pelo \n
        if remover[i]:
            spans.append((char_offset, char_offset + comprimento))
            tipo = _classificar_linha(linha) or "sumário"
            tipos_removidos[tipo] = tipos_removidos.get(tipo, 0) + 1
        else:
            linhas_limpas.append(linha)
        char_offset += comprimento

    from narration_normalizer import normalize_for_narration
    texto_limpo = normalize_for_narration("\n".join(linhas_limpas), idioma)

    relatorio = [
        {"tipo": tipo, "linhas": qtd}
        for tipo, qtd in tipos_removidos.items()
        if qtd > 0
    ]

    return texto_limpo, relatorio, spans


def normalize_blacklist(blacklist: Any) -> List[str]:
    """Convert a JSON string or wrapped collection into a native string list."""
    if not blacklist:
        return []

    parsed = blacklist
    if isinstance(blacklist, str):
        try:
            parsed = json.loads(blacklist)
        except (TypeError, ValueError):
            return []

    try:
        values = list(parsed)
    except TypeError:
        return []

    return [str(value).strip() for value in values if str(value).strip()]


def smart_clean_paragraphs_for_tts(
    paragrafos: List[str],
    formato: str,
    idioma: str = "pt",
    blacklist: Any = None
) -> Tuple[List[str], int]:
    """Clean paragraphs while preserving their original structural positions."""
    from narration_normalizer import normalize_for_narration

    linhas = []
    indices = []
    for indice, paragrafo in enumerate(paragrafos):
        for linha in str(paragrafo).splitlines() or [""]:
            linhas.append(linha)
            indices.append(indice)

    remover = _detectar_bloco_toc(linhas)
    if formato.lower() == "pdf":
        hf_mask = _detectar_cabecalhos_rodape_pdf(linhas)
        remover = [toc or hf for toc, hf in zip(remover, hf_mask)]

    resultado = [[] for _ in paragrafos]
    total_removidas = 0
    for posicao, (indice, linha) in enumerate(zip(indices, linhas)):
        if _classificar_linha(linha) or remover[posicao]:
            total_removidas += 1
        else:
            resultado[indice].append(linha)

    limpos = [normalize_for_narration("\n".join(linhas_paragrafo), idioma) for linhas_paragrafo in resultado]

    for term in normalize_blacklist(blacklist):
        pattern = re.compile(re.escape(term), re.IGNORECASE)
        for i in range(len(limpos)):
            texto, removidas = pattern.subn("", limpos[i])
            if removidas > 0:
                total_removidas += removidas
                limpos[i] = re.sub(r"[ \t]{2,}", " ", texto).strip()

    return limpos, total_removidas


def smart_clean_paragraphs_json(
    paragrafos_json: str,
    formato: str,
    idioma: str = "pt",
    blacklist: Any = None
) -> str:
    """
    `smart_clean_paragraphs_for_tts` com entrada e saída em JSON: a lista de parágrafos atravessa a ponte
    Java↔Python como uma string só (antes, elemento por elemento, nas duas direções).
    Retorna {"paragrafos": [...], "removidas": int}.
    """
    paragrafos = json.loads(paragrafos_json) if paragrafos_json else []
    limpos, removidas = smart_clean_paragraphs_for_tts(paragrafos, formato, idioma, blacklist)
    return json.dumps({"paragrafos": limpos, "removidas": removidas}, ensure_ascii=False)


def remove_global_occurrences(paragrafos: List[str], trecho: str) -> Tuple[List[str], int]:
    """Remove a literal word or phrase from every paragraph, case-insensitively."""
    trecho = str(trecho).strip()
    if not trecho:
        return [str(p) for p in paragrafos], 0
    pattern = re.compile(re.escape(trecho), re.IGNORECASE)
    total = 0
    resultado = []
    for paragrafo in paragrafos:
        texto, removidas = pattern.subn("", str(paragrafo))
        total += removidas
        resultado.append(re.sub(r"[ \t]{2,}", " ", texto).strip())
    return resultado, total
