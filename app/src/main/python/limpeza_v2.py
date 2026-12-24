# CÓPIA CONGELADA da limpeza da versão 2 (VERSAO_LIMPEZA = 2 em smart_cleaner.py).
# Não edite este arquivo: ele reproduz exatamente os parágrafos que os índices gravados na versão 2 apontam.
# Mudanças de limpeza vão para smart_cleaner.py (nova versão). Inclui também narration_normalizer (limpar_para_tela),
# para não depender dos módulos vivos.
"""
limpeza_v2.py - Cópia congelada da limpeza de texto v2 (ver o comentário acima).
Usada só por migracao_limpeza.py para reconstruir os parágrafos de uma versão antiga.
"""
import json
import re
from typing import Any, List, Tuple

# Linha/parágrafo inteiro composto só por dígitos, com ou sem espaço/tab entre eles:
# número de página solto ("42") ou separador decorativo remanescente de conversão
# PDF→EPUB (fonte com glifo decorativo que virou dígitos "soltos" na extração, ex.:
# "6 9 6" repetido centenas de vezes num livro real em vez de um "❧"). Nunca tem valor
# narrativo. Limite de 10 chars extras evita apagar números de telefone/ISBN por engano
# (esses têm mais dígitos e costumam ter outros separadores).
_LINHA_SO_NUMEROS = re.compile(r"^\d[\d \t]{0,10}$")

# Mesmo artefato de "6 9 6", mas GRUDADO no meio/fim de um parágrafo com texto real (o
# glifo decorativo virou dígitos soltos na extração, mas o <p> original também tinha prosa
# — ex.: "...levava a palavras 6 9 6" ou "exclamou, 6 9 6 elevando a voz..."). Precisa de
# 2+ dígitos ISOLADOS (cada um cercado por espaço/tab, nunca colados a outro dígito) para
# não confundir com um número de verdade ("42", "1990", "100 200" como preços) — nenhum
# desses tem dígito isolado sozinho entre espaços.
_DIGITOS_ISOLADOS_NO_MEIO_DO_TEXTO = re.compile(r"(?<!\d)\d(?:[ \t]\d){1,}(?!\d)")


def eh_apenas_numeros(texto: str) -> bool:
    """True quando `texto` (uma linha ou parágrafo inteiro, já sem espaços nas pontas)
    não tem nada além de dígitos e espaços — ver `_LINHA_SO_NUMEROS`."""
    return bool(_LINHA_SO_NUMEROS.fullmatch(texto.strip()))


def remover_digitos_isolados(texto: str) -> str:
    """Remove o artefato "6 9 6" (ou similar) de QUALQUER posição do texto, mesmo grudado
    em prosa real — ver `_DIGITOS_ISOLADOS_NO_MEIO_DO_TEXTO`. Não colapsa os espaços
    remanescentes (chamador decide se precisa)."""
    return _DIGITOS_ISOLADOS_NO_MEIO_DO_TEXTO.sub("", texto)


# Ligaduras tipográficas que PDFs e alguns EPUBs trazem como um caractere só ("ﬁm" em vez de "fim"):
# a tela e a fala não reconhecem a palavra e o TTS lê errado ou pula.
_LIGADURAS = {
    "\ufb00": "ff", "\ufb01": "fi", "\ufb02": "fl", "\ufb03": "ffi", "\ufb04": "ffl", "\ufb05": "st", "\ufb06": "st",
}
# Chamada de nota no meio do texto: algarismos sobrescritos ("palavra¹²") e número entre colchetes
# grudado no fim de palavra ou pontuação ("disse[12]."). Lidos em voz alta, viram "um dois" no meio da frase.
# Exceção: unidade de medida ("10 m²", "5 cm³"), em que o sobrescrito é o expoente.
_NOTA_SOBRESCRITA = re.compile(r"(?<!\b[kcdm]m)(?<!\bm)[\u00b9\u00b2\u00b3\u2070\u2074-\u2079]+")
_NOTA_ENTRE_COLCHETES = re.compile(r"(?<=[\w.,;:!?\"'\)\]\u00bb])\[\d{1,3}\]")


def sanitize_text_noise(text: str) -> str:
    """Tira só o ruído de extração que nunca vira texto útil.

    Não mexe em aspas, links, e-mails, travessões nem em pontuação colada: isso é do autor.
    A conversão dessas coisas para fala fica em text_normalizer.
    """
    text = text.replace("\u00a0", " ").replace("\u202f", " ")  # espaço não separável
    text = text.replace("\u00ad", "")  # hífen invisível de quebra de linha
    for ligadura, letras in _LIGADURAS.items():
        text = text.replace(ligadura, letras)
    text = _NOTA_SOBRESCRITA.sub("", text)
    text = _NOTA_ENTRE_COLCHETES.sub("", text)
    text = text.replace("\uf0fe", "").replace("\ufffe", "")
    text = re.sub(r"[\u200b-\u200d\u2060\ufeff]", "", text)  # caracteres de largura zero
    text = re.sub(r"(?m)^[ \t]*\d[\d \t]{0,10}[ \t]*$", "", text)
    text = remover_digitos_isolados(text)
    # Espaço antes de pontuação sai, mas " ..." fica: as reticências são uma palavra à parte.
    text = re.sub(r"[ \t]+(?!\.\.)([,.;:!?])", r"\1", text)
    return re.sub(r"[ \t]{2,}", " ", text)


def limpar_para_tela(text: str) -> str:
    """Texto que a tela mostra: sai o ruído, o resto fica como o autor escreveu.

    Junta a palavra partida por hífen no fim da linha e tira a quebra no meio da frase.
    Não expande abreviação, número nem símbolo: isso é só da fala.
    """
    text = sanitize_text_noise(text)
    text = re.sub(r"(?m)^\s*([*_=-])\1{2,}\s*$", "", text)  # linha decorativa
    text = re.sub(r"(?<=\w)-[ \t]*\n[ \t]*(?=\w)", "", text)
    text = re.sub(r"(?<=\w)[ \t]*\n[ \t]*(?=\w)", " ", text)
    text = re.sub(r"[ \t]+\n", "\n", text)
    text = re.sub(r"\n{3,}", "\n\n", text)
    text = re.sub(r"(?<!\w)_([^_\n]+)_(?!\w)", r"\1", text)  # _itálico_ vira texto simples
    return re.sub(r"[ \t]{2,}", " ", text).strip()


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

    limpos = [limpar_para_tela("\n".join(linhas_paragrafo)) for linhas_paragrafo in resultado]

    for term in normalize_blacklist(blacklist):
        pattern = re.compile(re.escape(term), re.IGNORECASE)
        for i in range(len(limpos)):
            texto, removidas = pattern.subn("", limpos[i])
            if removidas > 0:
                total_removidas += removidas
                limpos[i] = re.sub(r"[ \t]{2,}", " ", texto).strip()

    return limpos, total_removidas
