"""
text_normalizer.py - Normalização de texto pré-G2P para TTS.

Ponto de entrada único da normalização, com cobertura para casos críticos de
audiobook: moedas, números, abreviações, siglas, símbolos, datas, ordinais,
unidades.

Chamado antes de qualquer G2P, em todos os pipelines (local e remoto).
"""

from __future__ import annotations

import contextlib
import contextvars
import difflib
import re
import unicodedata
from typing import List


# ═══════════════════════════════════════════════════════════════════════════════
#  Constantes
# ═══════════════════════════════════════════════════════════════════════════════

_MESES_PT = (
    "", "janeiro", "fevereiro", "março", "abril", "maio", "junho",
    "julho", "agosto", "setembro", "outubro", "novembro", "dezembro",
)

_UNIDADES_PT = (
    "zero", "um", "dois", "três", "quatro", "cinco", "seis", "sete", "oito", "nove"
)

_TEENS_PT = (
    "dez", "onze", "doze", "treze", "quatorze", "quinze",
    "dezesseis", "dezessete", "dezoito", "dezenove",
)

_DEZENAS_PT = (
    "", "", "vinte", "trinta", "quarenta", "cinquenta",
    "sessenta", "setenta", "oitenta", "noventa",
)

_CENTENAS_PT = (
    "", "cento", "duzentos", "trezentos", "quatrocentos",
    "quinhentos", "seiscentos", "setecentos", "oitocentos", "novecentos",
)

_ORDINAIS_PT_M = (
    "", "primeiro", "segundo", "terceiro", "quarto", "quinto",
    "sexto", "sétimo", "oitavo", "nono", "décimo",
)

_ORDINAIS_PT_F = (
    "", "primeira", "segunda", "terceira", "quarta", "quinta",
    "sexta", "sétima", "oitava", "nona", "décima",
)


_ORD_DEZENAS_PT = (
    "", "décimo", "vigésimo", "trigésimo", "quadragésimo", "quinquagésimo",
    "sexagésimo", "septuagésimo", "octogésimo", "nonagésimo",
)
_ORD_CENTENAS_PT = (
    "", "centésimo", "ducentésimo", "trecentésimo", "quadringentésimo", "quingentésimo",
    "sexcentésimo", "septingentésimo", "octingentésimo", "noningentésimo",
)


def _ordinal_masculino(n: int) -> str:
    """1..999 → "sexagésimo terceiro"."""
    c, resto = divmod(n, 100)
    d, u = divmod(resto, 10)
    partes = [_ORD_CENTENAS_PT[c], _ORD_DEZENAS_PT[d], _ORDINAIS_PT_M[u]]
    return " ".join(p for p in partes if p)


# ═══════════════════════════════════════════════════════════════════════════════
#  Números por extenso (PT-BR)
# ═══════════════════════════════════════════════════════════════════════════════

def _unidade(n: int, fem: bool) -> str:
    return {1: "uma", 2: "duas"}[n] if fem and n in (1, 2) else _UNIDADES_PT[n]


def _numero_extenso(valor: int, fem: bool = False) -> str:
    """Cardinal por extenso. [fem]=True concorda com substantivo feminino ("duas casas", "duzentas páginas")."""
    if valor < 0:
        return "menos " + _numero_extenso(-valor, fem)
    if valor < 10:
        return _unidade(valor, fem)
    if valor < 20:
        return _TEENS_PT[valor - 10]
    if valor < 100:
        d = _DEZENAS_PT[valor // 10]
        u = valor % 10
        return d + (f" e {_unidade(u, fem)}" if u else "")
    if valor == 100:
        return "cem"
    if valor < 1000:
        c = _CENTENAS_PT[valor // 100]
        if fem and valor // 100 >= 2:
            c = c.replace("ntos", "ntas")
        r = valor % 100
        return c + (f" e {_numero_extenso(r, fem)}" if r else "")
    if valor < 1_000_000:
        m = valor // 1000
        r = valor % 1000
        prefixo = "mil" if m == 1 else _numero_extenso(m, fem) + " mil"
        if r:
            # "mil e cem", "mil e quinhentos", "mil e vinte"; mas "mil duzentos e trinta"
            conj = " e " if (r < 100 or r % 100 == 0) else " "
            return prefixo + conj + _numero_extenso(r, fem)
        return prefixo
    if valor < 1_000_000_000:
        m = valor // 1_000_000
        r = valor % 1_000_000
        prefixo = "um milhão" if m == 1 else _numero_extenso(m) + " milhões"
        if r:
            conj = " e " if (r < 100 or r % 100 == 0) else " "
            return prefixo + conj + _numero_extenso(r, fem)
        return prefixo
    return str(valor)


# Substantivos masculinos que aceitam ordinal grande ("233º batalhão"); sem eles, "360º" é lido como graus.
_SUBSTANTIVOS_ORDINAIS = frozenset("""
batalhão regimento lugar dia ano andar aniversário século distrito pelotão grupo exército corpo livro capítulo volume
artigo parágrafo título tomo episódio pavimento canto ato esquadrão destacamento colocado classificado
""".split())

# Substantivos femininos que costumam vir depois de número ("duas casas", "uma vez"). Fora da lista vale o
# masculino; palavras com os sufixos abaixo (-ção, -dade, -agem…) são tratadas como femininas.
_FEMININOS = frozenset("""
hora horas vez vezes pessoa pessoas semana semanas mulher mulheres casa casas noite noites página páginas carta
cartas linha linhas palavra palavras coisa coisas criança crianças moeda moedas porta portas folha folhas mão mãos
foto fotos frase frases estrela estrelas lua luas vítima vítimas câmara câmaras câmera câmeras cópia cópias família
famílias história histórias tábua tábuas pedra pedras sala salas cadeira cadeiras mesa mesas garrafa garrafas tarde
tardes manhã manhãs semente sementes rua ruas janela janelas parede paredes árvore árvores flor flores nave naves
arma armas mala malas caixa caixas chave chaves luz luzes voz vozes amiga amigas irmã irmãs filha filhas mãe mães
tia tias avó avós esposa esposas rainha rainhas princesa princesas bruxa bruxas cidade cidades pergunta perguntas
resposta respostas notícia notícias ideia ideias razão razões lágrima lágrimas perna pernas orelha orelhas unha unhas
cabeça cabeças espada espadas pista pistas ordem ordens vida vidas morte mortes guerra guerras batalha batalhas
missão missões nação nações canção canções xícara xícaras colher colheres
dose doses dúzia dúzias garrafa garrafas taça taças
""".split())
_SUFIXOS_FEMININOS = ("ção", "ções", "são", "sões", "dade", "dades", "agem", "agens", "ência", "ências", "ância", "âncias")


def _proxima_palavra(texto: str, pos: int) -> str:
    m = re.match(r"[ \t]+([^\W\d_]+)", texto[pos:])
    return m.group(1).lower() if m else ""


def _concorda_feminino(palavra: str) -> bool:
    return palavra in _FEMININOS or palavra.endswith(_SUFIXOS_FEMININOS)


def _digitos_extenso(digitos: str) -> str:
    """Lê dígito a dígito ('007' → 'zero zero sete'), para códigos e números muito longos."""
    return " ".join(_UNIDADES_PT[int(d)] for d in digitos)


def _inteiro_texto_extenso(digitos: str, agrupado: bool = False) -> str:
    """Inteiro por extenso. Sem separador de milhar, mais de 6 dígitos é código (lido dígito a dígito);
    com separador ('1.234.567') é quantidade, até 9 dígitos."""
    if len(digitos) > (9 if agrupado else 6):
        return _digitos_extenso(digitos)
    return _numero_extenso(int(digitos))


def _parte_decimal_extenso(digitos: str) -> str:
    """'5' → 'cinco', '05' → 'zero cinco', '50' → 'cinquenta'; mais de 3 dígitos, um a um."""
    if len(digitos) > 3:
        return _digitos_extenso(digitos)
    zeros = len(digitos) - len(digitos.lstrip("0"))
    resto = digitos.lstrip("0")
    return " ".join(["zero"] * zeros + ([_numero_extenso(int(resto))] if resto else []))


def _decimal_extenso(num) -> str:
    """Converte '1,5' → 'um vírgula cinco', '2,05' → 'dois vírgula zero cinco'.

    Aceita o texto do número (preferível: preserva '3,50') ou float. Vírgula é sempre decimal;
    ponto seguido de exatamente 3 dígitos é milhar ('1.234' → 1234); demais pontos, decimal.
    """
    texto = num if isinstance(num, str) else repr(float(num))
    texto = texto.strip()
    if "," in texto:
        parte_int, _, parte_dec = texto.partition(",")
        parte_int = parte_int.replace(".", "")
    elif re.fullmatch(r"\d{1,3}(?:\.\d{3})+", texto):
        parte_int, parte_dec = texto.replace(".", ""), ""
    else:
        parte_int, _, parte_dec = texto.partition(".")
    parte_int = parte_int or "0"
    agrupado = bool(re.fullmatch(r"\d{1,3}(?:\.\d{3})+(?:,\d+)?", texto))
    if not parte_dec.strip("0"):
        return _inteiro_texto_extenso(parte_int, agrupado)
    return f"{_inteiro_texto_extenso(parte_int, agrupado)} vírgula {_parte_decimal_extenso(parte_dec)}"


# ═══════════════════════════════════════════════════════════════════════════════
#  Utilitários
# ═══════════════════════════════════════════════════════════════════════════════

def _romano_para_int(r: str) -> int:
    valores = {"I": 1, "V": 5, "X": 10, "L": 50, "C": 100, "D": 500, "M": 1000}
    total = 0
    anterior = 0
    for char in reversed(r.upper()):
        atual = valores[char]
        total += -atual if atual < anterior else atual
        anterior = max(anterior, atual)
    return total


# ═══════════════════════════════════════════════════════════════════════════════
#  Sanitização (ruído de extração, unicode)
# ═══════════════════════════════════════════════════════════════════════════════

# Caracteres invisíveis que os EPUBs trazem dentro das palavras: hífen de quebra opcional (&shy;,
# "es\u00adtá"), larguras zero, marcas de direção e BOM. Na tela não aparecem, mas chegavam ao motor
# (nem a extração do EPUB nem o pré-processamento nativo do Supertonic os tiram): fora do vocabulário,
# o Supertonic os troca pelo token 0 NO MEIO da palavra (rust/src/helper.rs, UnicodeProcessor::call).
_INVISIVEIS = re.compile(r"[\u00ad\u200b-\u200f\u202a-\u202e\u2060-\u2064\u2066-\u2069\ufeff]")


# Quatro dígitos dos dois lados, sem moeda antes
_MEIA_RISCA_DE_ANOS = re.compile(r"(?<![\w.,$€£-])(?<![$€£] )([12]\d{3})\u2013(?=[12]\d{3}(?![\w-]|[.,]\d))")
# "1914–18": só quando os dois últimos dígitos completam o intervalo (ver _fim_abreviado)
_MEIA_RISCA_DE_ANO_ABREVIADO = re.compile(r"(?<![\w.,$€£-])(?<![$€£] )(\d{4})\u2013(\d{2})(?![\w-]|[.,]\d)")
_MEIA_RISCA_DE_PAGINAS = re.compile(
    r"\b((?:p[áa]g(?:ina)?s?|pp?|cap(?:[íi]tulo)?s?)\.?\s+\d+)\u2013(?=\d)", re.IGNORECASE
)


# "Quê?!" e 'Pare!"' terminam a fala juntos. Depois de dois-pontos, as aspas abrem a fala.
# Mesma regra no caminho rápido de NormalizacaoRapida.kt.
_SEM_FECHAMENTO = r"""(?![!?»›)\]]|["'](?!\w))"""


def _sanitizar(texto: str, lang: str = "pt") -> str:
    """Remove ruído de extração de documentos e troca link e e-mail por uma palavra (a tela os mostra)."""
    t = texto.replace("\u00a0", " ").replace("\u202f", " ")
    t = t.replace("\uf0fe", "").replace("\ufffe", "")
    t = _INVISIVEIS.sub("", t)
    t = re.sub(r"[\u2122\u00a9\u00ae]", "", t)  # marca/copyright: o motor leria o símbolo
    if lang == "pt" and ("º" in t or "°" in t):
        # "30ºC" é temperatura. Unifica a grafia antes de ler "º" como ordinal e "°" como ângulo.
        t = re.sub(r"(?<=\d)[ \t]*(?:º|°[ \t]*)([CcFf])\b", r"°\1", t)
    if "°" in t:
        t = re.sub(r"(?<=\d)\s?\u00b0(?![CcFf])", " graus", t)  # 360° → 360 graus
    t = t.replace("\u201c", '"').replace("\u201d", '"')
    t = t.replace("\u2018", "'").replace("\u2019", "'")
    # O último caractere do link não pode ser pontuação: "exemplo.org/a." perde só o endereço, o ponto fica
    if "://" in t or "w" in t or "W" in t:
        palavra_link = "enlace" if lang == "es" else "link"
        t = re.sub(r"(?:https?://|www\.)[^\s<>]*[^\s<>.,;:!?)\]\"'\u00bb]", palavra_link, t, flags=re.IGNORECASE)
    if "@" in t:
        palavra_email = "correo" if lang == "es" else "e-mail"
        t = re.sub(r"\b[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}\b", palavra_email, t)
    t = re.sub(r"[ \t]+([,.;:!?])", r"\1", t)
    # Espaço depois de pontuação colada; horas "7:45" (dígito:dígito) ficam intactas.
    if re.search(r"[!?;:]", t):
        t = re.sub(
            rf"([;:!?]){_SEM_FECHAMENTO}(?=\S)(?!(?<=\d[!?;:])\d)",
            r"\1 ",
            t,
        )
    # Em português, anos ("1990–2000") e páginas ou capítulos ("págs. 10–15") viram hífen, que a leitura de intervalo
    # entende. Os outros ("3–5 anos", "R$ 10–20") seguem com a pausa.
    if lang == "pt" and "–" in t:
        t = _MEIA_RISCA_DE_ANOS.sub(r"\1-", t)
        t = _MEIA_RISCA_DE_ANO_ABREVIADO.sub(
            lambda m: f"{m.group(1)}-{m.group(2)}" if _fim_abreviado(m) else m.group(0), t
        )
        t = _MEIA_RISCA_DE_PAGINAS.sub(r"\1-", t)
    if "–" in t or "—" in t:
        t = re.sub(r"[ \t]*[\u2013\u2014][ \t]*", " — ", t)
    if "***" in t or "___" in t or "===" in t or "---" in t:
        t = re.sub(r"(?m)^\s*([*_=-])\1{2,}\s*$", "", t)
    if "\n" in t:
        t = re.sub(r"(?<=\w)-[ \t]*\n[ \t]*(?=\w)", "", t)
        t = re.sub(r"(?<=\w)[ \t]*\n[ \t]*(?=\w)", " ", t)
        t = re.sub(r"[ \t]+\n", "\n", t)
        t = re.sub(r"\n{3,}", "\n\n", t)
    if "..." in t:
        t = re.sub(r"(?<!\.)\.{3}(?!\.)", ". ", t)
    if "_" in t:
        t = re.sub(r"(?<!\w)_([^_\n]+)_(?!\w)", r"\1", t)
    t = re.sub(r"[ \t]{2,}", " ", t)
    return t.strip()


# ═══════════════════════════════════════════════════════════════════════════════
#  Normalizações específicas PT-BR
# ═══════════════════════════════════════════════════════════════════════════════

_NOMES_DOM = r"(?:Pedro|João|Manuel|Afonso|Dinis|Sebastião|Quixote|Casmurro|Hélder|Paulo)"
_NOMES_DONA = r"(?:Maria|Ana|Teresa|Leopoldina|Benta|Glória|Flor)"
_SANTOS_SAO = (r"(?:Paulo|João|José|Pedro|Francisco|Jorge|Sebastião|Bento|Bernardo|Luís|Luiz|Miguel|Gabriel"
               r"|Vicente|Tiago|Mateus|Marcos|Lucas|Caetano|Gonçalo|Cristóvão|Judas|Roque|Carlos|Domingos|Nicolau)")
_SANTOS_SANTO = r"(?:Antônio|Agostinho|Inácio|André)"  # nome com vogal inicial pede "santo"
# Inicial de nome ("A. S. Paulo", "C. S. Lewis") não é abreviação: fica fora pelo lookbehind.
_INICIAL_ANTES = r"(?<!\b[A-ZÀ-Ú]\. )"

_NOME_DE_RUA = r"[A-ZÀ-Ú]\w+(?:\s+(?:d[aeo]s?\s+)?[A-ZÀ-Ú]\w+){0,4}"
# O que apresenta uma pessoa logo antes da inicial: "O filósofo R.", "escrito por R.", "segundo R."
_ANTES_DE_PESSOA = re.compile(
    r"\b(?:por|segundo|conforme|apud|com|autora?|escritora?|poeta|poetisa|professora?|doutora?|pintora?|escultora?|inventora?"
    r"|pensadora?|compositora?|pesquisadora?|historiadora?|filósof[oa]|matemátic[oa]|físic[oa]|químic[oa]|médic[oa]|crític[oa]"
    r"|músic[oa]|arquitet[oa]|engenheir[oa]|dramaturg[oa]|teólog[oa]|cineasta|cientista|senhora?|padre|bispo|rei|rainha"
    r"|\w+(?:ólog[oa]|ógraf[oa]|ancista|aísta|alista|omista))\s+$",
    re.IGNORECASE,
)


def _rua_ou_nome(m) -> str:
    """'R. Augusta, 1500' é endereço; em 'O filósofo R. Descartes, 1596' o número é o ano. Sem pista, é rua."""
    pode_ser_ano = 1000 <= int(m.group(1)) <= 2099
    pessoa = pode_ser_ano and _ANTES_DE_PESSOA.search(m.string, max(0, m.start() - 25), m.start())
    return m.group(0) if pessoa else "rua "


# Abreviações com caixa certa, sem IGNORECASE: "r." minúsculo no fim de frase não vira rua,
# e "R." de inicial ("R. L. Stevenson") não vira rua. Ordem importa (ex.: "R. Av." antes de "R.").
_ABREVIACOES_CASO_CERTO = (
    (re.compile(r"\bR\.\s*Av\.\s+"), "rua avenida "),
    # "R. Augusta, 100" e "R. Ouvidor 10": nome e número depois. Ano ("R. X 1800") não conta.
    # Quatro algarismos depois da vírgula podem ser o ano: _rua_ou_nome decide. "R. Silva, 45 anos" é pessoa.
    (re.compile(_INICIAL_ANTES + r"\bR\.\s+(?=" + _NOME_DE_RUA
                + r"(?:,\s*(?:n[º°.]\s*\d|(?!\d{4}(?!\d))\d+(?!\d|\s+anos\b))|\s+\d{1,3}(?!\d|\s+anos\b)))"),
     "rua "),
    (re.compile(_INICIAL_ANTES + r"\bR\.\s+(?=" + _NOME_DE_RUA + r",\s*(\d{4})(?!\d))"), _rua_ou_nome),
    # "na R. das Flores": depois de preposição de lugar, R. seguido de palavra é rua.
    (re.compile(r"\bR\.\s+(?=d[aeo]s?\s+[A-ZÀ-Ú])"), "rua "),  # "R. das Flores": nome de pessoa não segue assim
    (re.compile(r"((?i:\b(?:na|da|numa|pela|nesta|desta|dessa|nessa|à|para a) ))R\.\s+(?![A-ZÀ-Ú]\.\s)(?=\w)"),
     r"\1rua "),
    # "S.A." no fim de frase mantém o ponto; "S. A. Silva" é iniciais, não sociedade
    (re.compile(r"\bS\.A\.(?=\s*$|\s+[A-ZÀ-Ú])", re.MULTILINE), "esse á."),
    (re.compile(r"\bS\.\s?A\.(?!\s+[A-ZÀ-Ú])|\bS/A\b"), "esse á"),
    (re.compile(_INICIAL_ANTES + r"\bS\.\s?(?=" + _SANTOS_SAO + r"\b)"), "são "),
    (re.compile(_INICIAL_ANTES + r"\bS\.\s?(?=" + _SANTOS_SANTO + r"\b)"), "santo "),
    (re.compile(r"\bD\.\s+(?=" + _NOMES_DOM + r"\b)"), "dom "),
    (re.compile(r"\bD\.\s+(?=" + _NOMES_DONA + r"\b)"), "dona "),
    (re.compile(r"\b[Pp]\.\s?ex\."), "por exemplo"),  # antes de qualquer regra de "p."
    (re.compile(r"\b(?:[Pp]ágs|[Pp]p)\.(?=\s+\d)"), "páginas"),
    (re.compile(r"\b[Pp]\.(?=\s+\d)"), "página"),
    (re.compile(r"\b[Aa]pto\.(?=\s+\d)"), "apartamento"),
    (re.compile(r"\bV\.\s?Exa\."), "Vossa Excelência"),
    (re.compile(r"\bV\.\s?Sa\."), "Vossa Senhoria"),
    (re.compile(r"\bS\.\s?Exa\."), "Sua Excelência"),
    (re.compile(r"\b[Ee]xmo\.\s+"), "excelentíssimo "),
    (re.compile(r"\b[Ee]xma\.\s+"), "excelentíssima "),
    (re.compile(r"\b[Ii]lmo\.\s+"), "ilustríssimo "),
    (re.compile(r"\b[Ii]lma\.\s+"), "ilustríssima "),
    # "etc." no fim de frase mantém o ponto; no meio ("etc. e tal") o ponto sai.
    (re.compile(r"\b[Ee]tc\.(?=\s*$|\s+[A-ZÀ-Ú\"“—])", re.MULTILINE), "etcetera."),
    (re.compile(r"\b[Ee]tc\."), "etcetera"),
    (re.compile(r"\b[Cc]aps\.(?=\s+(?:[IVXLCDM]+\b|\d))"), "capítulos"),
    (re.compile(r"\b[Ss][ée]cs\.(?=\s+(?:[IVXLCDM]+\b|\d))"), "séculos"),
    (re.compile(r"\b[Ss]éc\.(?=\s+(?:[IVXLCDM]+\b|\d))"), "século"),
    (re.compile(r"\b[Ii]nc\.(?=\s+(?:[IVXLCDM]+\b|\d))"), "inciso"),
    (re.compile(r"\b(\d{1,2})[ªa.] ?[Ee]d\.(?=\s*$|\s+[A-ZÀ-Ú])", re.MULTILINE), r"\1ª edição."),
    (re.compile(r"\b(\d{1,2})[ªa.] ?[Ee]d\."), r"\1ª edição"),  # "2ª ed.", "3. ed." → "segunda edição" pelo ordinal
    (re.compile(r"\b[Ee]d\.(?=\s+(?:[IVXLCDM]+\b|\d))"), "edição"),
    (re.compile(r"§§\s*(?=\d)"), "parágrafos "),
    (re.compile(r"§\s*(?=\d|[úÚ]nico)"), "parágrafo "),
)


# O ponto final sozinho só fecha abreviação em "etc." e "2ª ed.".
# As demais têm ponto interno, ou usam um destes símbolos sem ponto.
_INDICIO_ABREVIACAO_PT = re.compile(r"[º°§]|S/A|\.(?=[\s\S])|(?:[Ee]tc|[Ee]d)\.")
_DIGITO = re.compile(r"\d")


def _expandir_abreviacoes_pt(texto: str) -> str:
    """Expande abreviações comuns do português."""
    if not _INDICIO_ABREVIACAO_PT.search(texto):
        return texto
    subs: List[tuple] = [
        (r"\bDr\.\s+", "doutor "),
        (r"\bDra\.\s+", "doutora "),
        (r"\bSr\.\s+", "senhor "),
        (r"\bSra\.\s+", "senhora "),
        (r"\bSrta\.\s+", "senhorita "),
        (r"\bProf\.\s+", "professor "),
        (r"\bProfa\.\s+", "professora "),
        # "Cap. 7" / "cap. IV" é capítulo; "Cap. Nemo" segue sendo capitão.
        (r"\b[Cc]ap\.\s+(?=\d|[IVXLC]+\b)", "capítulo "),
        (r"\bCap\.\s+", "capitão "),
        (r"\bCel\.\s+", "coronel "),
        (r"\bMaj\.\s+", "major "),
        (r"\bTen\.\s+", "tenente "),
        (r"\bEng\.\s+", "engenheiro "),
        (r"\bAv\.\s+", "avenida "),
        (r"\bPç(a)?\.\s+", "praça "),
        (r"\bLgo\.\s+", "largo "),
        (r"\bPág\.\s+", "página "),
        (r"\bpág\.\s+", "página "),
        (r"\bVol\.\s+", "volume "),
        (r"\bArt\.\s+", "artigo "),
        (r"\bNº\s+", "número "),
        (r"\bnº\s+", "número "),
        (r"\bSta\.\s+", "santa "),
        (r"\bSto\.\s+", "santo "),
    ]
    # "S. Paulo" → "são Paulo", "R. Augusta, 100" → "rua Augusta": caixa certa, antes das demais.
    # Os pontos cardeais N./S./L./O. ficam de fora: sozinhos são ambíguos com iniciais.
    for padrao, repl in _ABREVIACOES_CASO_CERTO:
        texto = padrao.sub(repl, texto)
    # "nº 45" tem número: vira por extenso antes das abreviações, senão a fala leria o dígito.
    texto = re.sub(r"\b[nN][\u00ba\u00b0]\s*(\d+)\b(?![.,]\d)", lambda m: "número " + _numero_extenso(int(m.group(1))), texto)
    for padrao, repl in subs:
        texto = re.sub(padrao, repl, texto, flags=re.IGNORECASE)
    return texto


def _expandir_abreviacoes_en(texto: str) -> str:
    """Expande abreviações comuns do inglês."""
    if "." not in texto:
        return texto
    subs: List[tuple] = [
        (r"\bMr\.\s+", "mister "),
        (r"\bMrs\.\s+", "missus "),
        (r"\bMs\.\s+", "miss "),
        (r"\bDr\.\s+", "doctor "),
        (r"\bProf\.\s+", "professor "),
        (r"\bvs\.\s+", "versus "),
        (r"\be\.g\.\s+", "for example "),
        (r"\bi\.e\.\s+", "that is "),
        (r"\betc\.\s+", "etcetera "),
        (r"\bSt\.\s+", "saint "),
        (r"\bAve\.\s+", "avenue "),
        (r"\bDept\.\s+", "department "),
        (r"\bInc\.\s+", "incorporated "),
        (r"\bLtd\.\s+", "limited "),
        (r"\bCorp\.\s+", "corporation "),
    ]
    for padrao, repl in subs:
        texto = re.sub(padrao, repl, texto, flags=re.IGNORECASE)
    return texto


# Palavras de seção seguidas de romano ("inciso IV", "Capítulo VI", "século XXI"). O romano só vale
# em maiúsculas e válido (ver _romano): "título civil" e "volume mil" são palavras, não números.
_SECAO_ROMANO_CAPITULO = r"cap[íi]tulo|parte|livro|se[çc][ãa]o|ato|cena"
# Incisos e anexos passam de XXXIX ("inciso LXXVIII"); "anexo C"/"anexo L" são letras, não números.
_SECAO_ROMANO_INCISO = r"incisos?|anexos?"
_SECAO_ROMANO_TITULO = r"s[ée]culos?|tomo|volume|t[íi]tulo|canto|artigo|milênio|edi[çc](?:ão|ões)"
_SECAO_ROMANO_PLURAL = r"s[ée]culos|cap[íi]tulos|volumes|tomos|livros|partes|t[íi]tulos|cantos|artigos|incisos|edi[çc][õo]es"
_SECAO_ROMANO_ABREVIADA = r"siglo|s[ée]cs?|inc|caps?|vols?|arts?|eds?"
_PALAVRA_SECAO_ROMANO = re.compile(
    rf"(?:{_SECAO_ROMANO_CAPITULO}|{_SECAO_ROMANO_INCISO}|{_SECAO_ROMANO_TITULO}|{_SECAO_ROMANO_PLURAL}"
    rf"|{_SECAO_ROMANO_ABREVIADA})",
    re.IGNORECASE,
)
# Letra sozinha só I, V ou X: "partes C e D" são letras
_ROMANO_DE_SERIE = r"(?:[IVXLCDM]{2,}|[IVX])"
# "séculos XV e XVI", "capítulos I a III", "séculos XVIII-XIX"
_SERIE_DE_ROMANOS = re.compile(
    r"\b((?i:" + _SECAO_ROMANO_PLURAL + r"))\s+(" + _ROMANO_DE_SERIE
    + r"(?:(?:\s*[,–-]\s*|\s+(?:e|a|ao|ou)\s+)" + _ROMANO_DE_SERIE + r")+)\b"
)


def _serie_de_romanos(m) -> str:
    serie = re.sub(r"\s*[–-]\s*", " a ", m.group(2))
    numeros = re.sub(r"[IVXLCDM]+", lambda r: _numero_extenso(_romano(r.group(0))) if _romano(r.group(0)) else r.group(0), serie)
    return m.group(1) + " " + numeros


# ═══════════════════════════════════════════════════════════════════════════════
#  Moedas e referências bíblicas (pt)
# ═══════════════════════════════════════════════════════════════════════════════

# Valor monetário: milhar com ponto ("1.000,00"), decimal com vírgula ("2,5") ou centavos com ponto ("30.00").
# O (?!\d) não corta número no meio, e o ponto final da frase ("R$ 10. Ele") não entra no valor.
_NUMERO_MOEDA = r"(\d{1,3}(?:\.\d{3})+(?:,\d{1,2})?|\d+(?:[,.]\d{1,2})?)(?!\d)"
_ESCALA_MOEDA = r"mil|milh(?:ão|ões)|bilh(?:ão|ões)|trilh(?:ão|ões)|mi|bi|tri"
_ESCALA_ABREVIADA = {"mi": "milh", "bi": "bilh", "tri": "trilh"}  # "R$ 1,5 bi" → "bilhão"; "R$ 3 mi" → "milhões"
_MOEDA_PREFIXO = re.compile(
    r"(?<![\w$])(R\$|US\$|\$|€|£)\s*" + _NUMERO_MOEDA + r"(?:\s+(" + _ESCALA_MOEDA + r")(?!\w)(\s+e\s+meio(?!\w))?)?"
    r"(?:\s+(?:de\s+)?(?:reais|dólares|euros|libras)(?!\w))?"  # "R$ 2 milhões de reais": o nome não se repete
)
_NOME_DA_MOEDA = re.compile(r"\s+(?:de\s+)?(?:reais|dólares|euros|libras)(?!\w)")
# Resto do valor depois da escala: "R$ 2 mil e quinhentos", "R$ 2 milhões e 300 mil". Só com centena ou dezena, e sem
# substantivo depois: em "R$ 2 mil e cem pessoas", cem são as pessoas.
_CENTENAS = r"cem|cento|duzentos|trezentos|quatrocentos|quinhentos|seiscentos|setecentos|oitocentos|novecentos"
_DEZENAS = r"dez|vinte|trinta|quarenta|cinquenta|sessenta|setenta|oitenta|noventa"
_UNIDADES = r"um|dois|três|quatro|cinco|seis|sete|oito|nove"
_RESTO_FALADO = (
    rf"((?:(?:{_CENTENAS})(?:\s+e\s+(?:{_DEZENAS}))?|{_DEZENAS})(?:\s+e\s+(?:{_UNIDADES}))?|[1-9]\d\d)(?!\w)"
)
_FIM_DO_VALOR = (
    r"(?:(?=\s*(?:$|[.,;:!?)\]\"”»…—](?!\d)))|(?=\s+(?:de\s+)?(?:reais|dólares|euros|libras)(?!\w))"
    rf"|(?=\s+e\s+(?!(?:{_CENTENAS}|{_DEZENAS}|{_UNIDADES}|\d)))|(?=\s+por\s+(?!cento))"
    r"|(?=\s+(?:ou|a|ao|à|aos|às|para|pra|pelo|pela|pelos|pelas|em|no|na|nos|nas|de|do|da|dos|das|com|sem|que|mais|menos"
    r"|cada|mensais|anuais|se|quando|foi|era|são|como|até|já|não)(?!\w)))"
)
# Escala do valor → (o resto, com a escala dele; a escala do resto na fala)
_RESTO_POR_ESCALA = {
    "mil": (re.compile(r"\s+e\s+" + _RESTO_FALADO + _FIM_DO_VALOR), ""),
    "milh": (re.compile(r"\s+e\s+" + _RESTO_FALADO + r"\s+mil(?!\w)" + _FIM_DO_VALOR), " mil"),
    "bilh": (re.compile(r"\s+e\s+" + _RESTO_FALADO + r"\s+milhões(?!\w)" + _FIM_DO_VALOR), " milhões de"),
}
_MOEDA_SUFIXO = re.compile(r"(?<![\d.,])" + _NUMERO_MOEDA + r"\s*([$€£])")
# Singular, plural e se o nome é feminino (libra)
_MOEDAS_PT = {
    "R$": ("real", "reais", False),
    "US$": ("dólar", "dólares", False),
    "$": ("dólar", "dólares", False),
    "€": ("euro", "euros", False),
    "£": ("libra", "libras", True),
}
# Réis antigos: "1:700$000" (contos), "500$000" (mil réis), "2$500" (réis)
_REIS = re.compile(r"(?<![\w.,:])(?:(\d{1,3}):)?(\d{1,3})?\$(\d{3})(?!\d)")
_REIS_EM_OUTRO_VALOR = re.compile(r"\d\$\d{3}(?!\d)|\d:\d{3}\$")
_FALA_DE_REIS = re.compile(r"\bréis\b", re.IGNORECASE)  # "sem um tostão" também aparece em livro com dólar
_FALA_DE_DOLAR = re.compile(r"US\$|\bdólar(?:es)?\b", re.IGNORECASE)
_livro_em_reis = False  # algum livro registrado usa réis e nenhum fala em dólar (ver registrar_vocabulario)


def _separa_reais_centavos(numero: str) -> tuple:
    """'1.234,56' → (1234, 56); '30.00' → (30, 0); '2,5' → (2, 50)."""
    if "," in numero:
        inteiro, _, centavos = numero.partition(",")
    elif re.fullmatch(r"\d{1,3}(?:\.\d{3})+", numero):
        inteiro, centavos = numero, ""
    else:
        inteiro, _, centavos = numero.partition(".")
    return int(inteiro.replace(".", "")), (int(centavos.ljust(2, "0")) if centavos else 0)


def _moeda_sem_escala(numero: str, simbolo: str) -> str:
    """Valor simples por extenso: 'R$ 1,50' → 'um real e cinquenta centavos'."""
    reais, centavos = _separa_reais_centavos(numero)
    singular, plural, fem = _MOEDAS_PT[simbolo]
    partes = []
    if reais or not centavos:
        nome = singular if reais == 1 else plural
        # "R$ 1.000.000" é "um milhão de reais", mas "um milhão e cinco mil reais" não leva "de"
        if reais >= 1_000_000 and reais % 1_000_000 == 0:
            nome = "de " + nome
        partes.append(f"{_numero_extenso(reais, fem)} {nome}")
    if centavos:
        partes.append(_numero_extenso(centavos) + (" centavo" if centavos == 1 else " centavos"))
    return " e ".join(partes)


def _moeda_com_escala(numero: str, simbolo: str, escala: str, meio: bool) -> str:
    """'R$ 2,5 milhões' → 'dois vírgula cinco milhões de reais'; 'R$ 15 mil' → 'quinze mil reais'."""
    plural = _MOEDAS_PT[simbolo][1]
    if escala in _ESCALA_ABREVIADA:
        singular = int(re.split(r"[.,]", numero)[0]) < 2
        escala = _ESCALA_ABREVIADA[escala] + ("ão" if singular else "ões")
    de = "" if escala == "mil" else "de "
    if escala == "mil" and numero == "1":
        return f"mil{' e meio' if meio else ''} {plural}"
    return f"{_decimal_extenso(numero)} {escala}{' e meio' if meio else ''} {de}{plural}"


def _moeda_prefixo_pt(m) -> str:
    simbolo, numero, escala, meio = m.group(1), m.group(2), m.group(3), m.group(4)
    if escala:
        return _moeda_com_escala(numero, simbolo, escala, bool(meio))
    return _moeda_sem_escala(numero, simbolo)


def _resto_do_valor(m):
    """(valor por extenso, escala falada, fim no texto) do que vem depois de "R$ 2 mil", ou None."""
    numero, escala, meio = m.group(2), m.group(3), m.group(4)
    # "R$ 2,5 mil" já está inteiro; com o nome da moeda ("R$ 2 mil reais e cem"), o valor acabou
    if not escala or meio or not numero.isdigit() or _NOME_DA_MOEDA.search(m.group(0)):
        return None
    escala = "mil" if escala == "mil" else _ESCALA_ABREVIADA.get(escala, escala.split("ã")[0].split("õ")[0])
    padrao, escala_falada = _RESTO_POR_ESCALA.get(escala, (None, ""))
    resto = padrao.match(m.string, m.end()) if padrao else None
    if not resto:
        return None
    valor = _numero_extenso(int(resto.group(1))) if resto.group(1).isdigit() else resto.group(1)
    nome = _NOME_DA_MOEDA.match(m.string, resto.end())
    return valor, escala_falada, nome.end() if nome else resto.end()


def _moedas_com_resto_pt(texto: str) -> str:
    """'R$ 2 mil e quinhentos' → 'dois mil e quinhentos reais'; 'R$ 2 milhões e 300 mil' → '... e trezentos mil reais'."""
    partes = []
    pos = 0
    for m in _MOEDA_PREFIXO.finditer(texto):
        resto = _resto_do_valor(m)
        if not resto:
            continue
        valor, escala_falada, fim = resto
        plural = _MOEDAS_PT[m.group(1)][1]
        inicio = _moeda_com_escala(m.group(2), m.group(1), m.group(3), False)
        inicio = inicio.removesuffix(plural).removesuffix("de ").rstrip()
        partes.append(f"{texto[pos:m.start()]}{inicio} e {valor}{escala_falada} {plural}")
        pos = fim
    return "".join(partes) + texto[pos:]


def _reais_antigos_pt(texto: str) -> str:
    """Troca os réis antigos por extenso. '$500' sozinho é dólar, salvo se o trecho ou o livro usa réis."""
    outro_valor = _REIS_EM_OUTRO_VALOR.search(texto) or _FALA_DE_REIS.search(texto) or _livro_em_reis

    def _reis(m):
        contos, mil, reais = m.group(1), m.group(2), m.group(3)
        if not contos and not mil and not outro_valor:
            return m.group(0)
        total = (int(contos or 0) * 1000 + int(mil or 0)) * 1000 + int(reais)
        n_contos, resto = divmod(total, 1_000_000)
        if not n_contos:
            return _numero_extenso(total) + " réis"
        conto = _numero_extenso(n_contos) + (" conto" if n_contos == 1 else " contos")
        return conto + " de réis" if not resto else f"{conto} e {_numero_extenso(resto)} réis"

    return re.sub(r"\bréis\s+(?:de\s+)?réis\b", "réis", _REIS.sub(_reis, texto))  # "$500 réis": sem repetir o nome


def _expandir_moedas_pt(texto: str) -> str:
    """Moedas (R$, US$, $, €, £) e réis antigos viram extenso; o símbolo não pode sobrar para o TTS."""
    texto = _reais_antigos_pt(texto)
    texto = _moedas_com_resto_pt(texto)
    texto = _MOEDA_PREFIXO.sub(_moeda_prefixo_pt, texto)
    return _MOEDA_SUFIXO.sub(lambda m: _moeda_sem_escala(m.group(1), m.group(2)), texto)


# Abreviação → nome do livro. Livro sem abreviação diferente (Jó, Tiago...) entra como nome puro.
_TABELA_LIVROS = (
    "Gn=Gênesis;Êx=Êxodo;Lv=Levítico;Nm=Números;Dt=Deuteronômio;Js=Josué;Jz=Juízes;Rt=Rute;Sm=Samuel;"
    "Rs=Reis;Cr=Crônicas;Ed=Esdras;Ne=Neemias;Et=Ester;Jó=Jó;Sl=Salmos;Pv=Provérbios;Ec=Eclesiastes;"
    "Ct=Cânticos;Is=Isaías;Jr=Jeremias;Lm=Lamentações;Ez=Ezequiel;Dn=Daniel;Os=Oseias;Jl=Joel;Am=Amós;"
    "Ob=Obadias;Jn=Jonas;Mq=Miqueias;Na=Naum;Hc=Habacuque;Sf=Sofonias;Ag=Ageu;Zc=Zacarias;Ml=Malaquias;"
    "Mt=Mateus;Mc=Marcos;Lc=Lucas;Jo=João;At=Atos;Rm=Romanos;Co=Coríntios;Gl=Gálatas;Ef=Efésios;"
    "Fp=Filipenses;Cl=Colossenses;Ts=Tessalonicenses;Tm=Timóteo;Tt=Tito;Fm=Filemom;Hb=Hebreus;"
    "Tg=Tiago;Pe=Pedro;Jd=Judas;Ap=Apocalipse"
)
_LIVROS_BIBLIA = dict(par.split("=") for par in _TABELA_LIVROS.split(";"))
# Palavras ou nomes comuns com maiúscula ("Os 3:15 minutos", "Na 2:30"): só valem com número antes ("1 Co 13:4")
_ABREVIATURAS_AMBIGUAS = frozenset({"Os", "Na", "Ed", "Co"})
_NOMES_LIVROS = sorted(set(_LIVROS_BIBLIA.values()) | {"Salmo"}, key=len, reverse=True)
_ABREVIATURAS_LIVROS = sorted(set(_LIVROS_BIBLIA) - set(_NOMES_LIVROS), key=len, reverse=True)
_REF_BIBLICA = re.compile(
    r"(?<![\w:.,])(?:([1-3])[ \t]?)?"
    # O ponto só depois de abreviação ("Mt. 5:3"): "Ele chamou João. 3:15 era a hora." é fim de frase
    r"((?:" + "|".join(_NOMES_LIVROS) + r")(?=[ \t])|(?:" + "|".join(_ABREVIATURAS_LIVROS) + r")(?=\.?[ \t]))"
    # Versículo não começa com zero: "Encontrei Pedro 12:00" é horário
    r"\.?[ \t]+(\d{1,3}):([1-9]\d{0,2})(?:-(\d{1,3}))?(?![\d:])"
    r"(?!\s+da\s+(?:manhã|tarde|noite|madrugada))"  # "Saiu com João 10:30 da manhã" também
)
# Só estes livros são numerados. Os históricos são "o primeiro"; as cartas, "a primeira"
_LIVROS_NUMERADOS = {
    **dict.fromkeys(("Samuel", "Reis", "Crônicas"), "o"),
    **dict.fromkeys(("Coríntios", "Tessalonicenses", "Timóteo", "Pedro", "João"), "a"),
}
_ORDINAL_LIVRO = {"1": "primeir", "2": "segund", "3": "terceir"}


def _referencia_biblica(m) -> str:
    numero, livro = m.group(1), m.group(2)
    if not numero and livro in _ABREVIATURAS_AMBIGUAS:
        return m.group(0)
    nome = _LIVROS_BIBLIA.get(livro, livro)
    prefixo = ""
    if numero:
        # "Capítulo 1 Daniel 3:15": o número não é do livro e fica como está
        genero = _LIVROS_NUMERADOS.get(nome)
        prefixo = (_ORDINAL_LIVRO[numero] + genero if genero else numero) + " "
    versiculo = _numero_extenso(int(m.group(4))) + (f" a {_numero_extenso(int(m.group(5)))}" if m.group(5) else "")
    return f"{prefixo}{nome} {_numero_extenso(int(m.group(3)))}, {versiculo}"


def _expandir_referencias_biblicas(texto: str) -> str:
    """'João 3:16' → 'João três, dezesseis'. Vem antes das horas, que leriam '3:16' como horário."""
    return _REF_BIBLICA.sub(_referencia_biblica, texto)


_PALAVRAS_COM_NUMERO = r"cap[ií]tulos?|p[áa]ginas?|apartamento|edi[çc](?:ão|ões)|inciso|par[áa]grafo|s[ée]culos?"


def _numero_depois_de_palavra(m) -> str:
    """'página 2' → 'página dois'; 'páginas 10-15' → 'páginas dez a quinze'."""
    texto = m.group(1) + " " + _numero_extenso(int(m.group(2)))
    return texto + (" a " + _numero_extenso(int(m.group(3))) if m.group(3) else "")


# Medidas (PT-BR): abreviação → (singular, plural). Valor absoluto abaixo de 2 usa o singular.
_MEDIDAS_PT = {
    "km/h": ("quilômetro por hora", "quilômetros por hora"),
    "km": ("quilômetro", "quilômetros"),
    "cm": ("centímetro", "centímetros"),
    "mm": ("milímetro", "milímetros"),
    "m": ("metro", "metros"),
    "m²": ("metro quadrado", "metros quadrados"),
    "m³": ("metro cúbico", "metros cúbicos"),
    "kg": ("quilo", "quilos"),
    "mg": ("miligrama", "miligramas"),
    "g": ("grama", "gramas"),
    "ml": ("mililitro", "mililitros"),
    "l": ("litro", "litros"),
    "min": ("minuto", "minutos"),
    "GB": ("gigabyte", "gigabytes"),
    "MB": ("megabyte", "megabytes"),
    "KB": ("quilobyte", "quilobytes"),
    "TB": ("terabyte", "terabytes"),
    "°C": ("grau celsius", "graus celsius"),
    "°F": ("grau fahrenheit", "graus fahrenheit"),
}
_NUMERO_DE_MEDIDA = r"\d{1,3}(?:\.\d{3})+|\d+(?:[.,]\d+)?"


def _valor_numerico(texto: str) -> float:
    """'1,5' → 1.5; '1.234' → 1234 (ponto de milhar); '1.5' → 1.5."""
    if "," in texto:
        return float(texto.replace(".", "").replace(",", "."))
    if re.fullmatch(r"\d{1,3}(?:\.\d{3})+", texto):
        return float(texto.replace(".", ""))
    return float(texto)


def _medida_por_extenso(numero: str, abrev: str) -> str:
    """'2,5' + 'kg' → 'dois vírgula cinco quilos'; '1' + 'kg' → 'um quilo'."""
    singular, plural = _MEDIDAS_PT[abrev]
    nome = singular if abs(_valor_numerico(numero)) < 2 else plural
    return _decimal_extenso(numero) + " " + nome


# Maiores primeiro ("km/h" antes de "km"). Só o "g" diferencia maiúscula.
_PADROES_MEDIDAS = tuple(
    (abrev, re.compile(
        rf"(?<![\w./⁄,])({_NUMERO_DE_MEDIDA})\s*{re.escape(abrev)}(?![\w²³])",
        flags=0 if abrev == "g" else re.IGNORECASE,
    ))
    for abrev in sorted(_MEDIDAS_PT, key=len, reverse=True)
)


def _expandir_unidades_pt(texto: str) -> str:
    """10 km → dez quilômetros; 5 GB → cinco gigabytes. 'G' maiúsculo é rede (4G → quatro gê)."""
    # Antes do laço: sem 'g' minúsculo, "4G" casaria com grama. Só "G" solto, sem "B" colado.
    texto = re.sub(
        rf"(?<![\w.,])({_NUMERO_DE_MEDIDA})\s?G(?![\w²³])",
        lambda m: _decimal_extenso(m.group(1)) + " gê",
        texto,
    )
    for abrev, padrao in _PADROES_MEDIDAS:
        texto = padrao.sub(lambda m, k=abrev: _medida_por_extenso(m.group(1), k), texto)
    return texto


# Placar: "3x1" só com palavra de jogo na mesma frase; "3x4" de foto e "10x15 cm" ficam como estão.
_CONTEXTO_DE_PLACAR = re.compile(r"ganh|venc|perd|empat|placar|vit[óo]ria|derrota|goleou|bateu", re.IGNORECASE)
_PLACAR = re.compile(
    r"(?<![\w.,/])(?<!\d [xX×] )(\d{1,2})\s?[xX×]\s?(\d{1,2})(?![\w/]|[.,]\d)(?!\s?[xX×]\s?\d)"
    r"(?!\s?(?:cm|mm|km|kg|mg|ml|m|g|l)\b)"
)


def _placar(m) -> str:
    """'ganhou de 3x1' → 'ganhou de três a um'. Sem palavra de jogo na frase, o texto fica igual."""
    trecho = m.string[max(0, m.start() - 60):m.start()]
    if not _CONTEXTO_DE_PLACAR.search(re.split(r"[.!?;\n]", trecho)[-1]):
        return m.group(0)
    return f"{_numero_extenso(int(m.group(1)))} a {_numero_extenso(int(m.group(2)))}"


# Fração: só denominador de 2 a 10. "dia 3/4" e "de 3/4 a 5/4" são datas; "nota 9/10" é nota: ficam como estão.
_FRACOES_PT = {3: "terço", 4: "quarto", 5: "quinto", 6: "sexto", 7: "sétimo", 8: "oitavo", 9: "nono", 10: "décimo"}
_ANTES_DE_DATA_OU_NOTA = frozenset("dia dias nota notas avaliação pontuação parte partes volume volumes".split())
_ANTES_AMBIGUO = frozenset("em de do da dos das no na desde até a ao".split())
# Depois de "de" ou "em", só é fração se vier o que ela mede: "de 1/2 xícara", "em 3/4 dos casos"
_DEPOIS_DE_FRACAO = re.compile(
    r"\s+(?:d[aeo]s?\s+[^\W\d]|(?:x[íi]cara|colher|copo|litro|quilo|metro|hora|dose|dúzia|garrafa|taça|pacote|limão)\w*\b)"
)
# NFKC só no símbolo: aplicado ao texto todo, também transformaria "m²" em "m2".
_FRACAO_UNICODE = re.compile(r"[¼½¾⅐-⅞]")


def _separar_fracao(m) -> str:
    espaco = " " if m.start() and m.string[m.start() - 1].isdecimal() else ""
    return espaco + unicodedata.normalize("NFKC", m.group())


# Só deslocar o nome de uma medida reconhecida. Em "1 1/2 de leite", "de" fica no lugar.
_MEDIDAS_FRACAO = {k: _MEDIDAS_PT[k] for k in "km kg cm mm mg ml min m² m³ g l m".split()}
_MEDIDAS_FRACAO["h"] = ("hora", "horas")
_ABREV_FRACAO = "|".join(_MEDIDAS_FRACAO)
for _nome in "hora minuto ano dia semana mês xícara colher copo litro quilo metro garrafa dose taça dúzia".split():
    _plural = {"colher": "colheres", "mês": "meses"}.get(_nome, _nome + "s")
    _MEDIDAS_FRACAO[_nome] = _MEDIDAS_FRACAO[_plural] = (_nome, _plural)

_NOME_MEDIDA = "|".join(_MEDIDAS_FRACAO)
_FRACAO = re.compile(
    r"(?<![\w.,/⁄])(?:(?P<inteiro>\d{1,2}) (?P<e>e )?)?"
    r"(?P<n>\d{1,2})(?P<barra>[/⁄])(?P<d>\d{1,2})"
    rf"(?:(?P<abrev>{_ABREV_FRACAO})|[ \t](?P<nome>{_NOME_MEDIDA}))?(?![\w/⁄]|[.,]\d)"
)


# "dias 1/2 e 2/3": a segunda da dupla segue a primeira, que não se sabe se é data
_DEPOIS_DE_OUTRA_BARRA = re.compile(r"\d/\d{1,2}\s+(?:e|ou|a)\s+$")
_MEIA_EM_MEIA_HORA = re.compile(r"\b1[/⁄]2 em 1[/⁄]2 hora\b")


def _palavra_antes(texto: str, pos: int) -> str:
    m = re.search(r"([^\W\d_]+)[ \t]+$", texto[max(0, pos - 20):pos])
    return m.group(1).lower() if m else ""


def _eh_fracao(m) -> bool:
    if not (1 <= int(m["n"]) < int(m["d"]) <= 10):
        return False
    if m["barra"] == "⁄":
        return True  # Barra de fração tipográfica, sem ambiguidade com datas.
    if m.start() >= 2 and m.string[m.start() - 2].isdecimal() and m.string[m.start() - 1].isspace():
        return False  # Preserva sequências numéricas ambíguas com barra comum.
    if m["inteiro"]:
        return not m["e"] or bool(m["nome"] or m["abrev"])
    antes = _palavra_antes(m.string, m.start())
    if antes in _ANTES_DE_DATA_OU_NOTA:
        return False
    ambiguo = antes in _ANTES_AMBIGUO or _DEPOIS_DE_OUTRA_BARRA.search(m.string[max(0, m.start() - 12):m.start()])
    return not ambiguo or bool(m["nome"] or m["abrev"]) or _DEPOIS_DE_FRACAO.match(m.string, m.end()) is not None


# "1/2 e 1/4 de xícara": a medida só vem na última fração, e a primeira concorda com ela
_OUTRA_FRACAO = re.compile(r"(?:\s*,|\s+(?:e|ou|a))\s+(?:\d{1,2}\s+)?\d{1,2}[/⁄]\d{1,2}(?:\s+de)?(?=\s)")


def _medida_feminina(m) -> bool:
    outra = _OUTRA_FRACAO.match(m.string, m.end())
    return _concorda_feminino(_proxima_palavra(m.string, outra.end() if outra else m.end()))


def _fracao(m) -> str:
    """'1/2 xícara' → 'meia xícara'; '3/4' → 'três quartos'; '1/2 kg' → 'meio quilo'; '3/4 l' → 'três quartos de litro'."""
    if not _eh_fracao(m):
        return m.group(0)
    n, d = int(m["n"]), int(m["d"])
    inteiro = int(m["inteiro"]) if m["inteiro"] else None
    unidade = m["nome"] or m["abrev"]
    medida = ""
    if unidade:
        singular, plural = _MEDIDAS_FRACAO[unidade]
        medida = plural if inteiro and inteiro > 1 else singular
    fem = _concorda_feminino(medida) if medida else _medida_feminina(m)
    if d == 2:
        parte = "meia" if fem else "meio"
    else:
        parte = _numero_extenso(n) + " " + _FRACOES_PT[d] + ("" if n == 1 else "s")
    if inteiro is not None:
        inicio = _numero_extenso(inteiro, fem=fem)
        if medida:
            inicio += " " + medida
        return f"{inicio} e {parte}"
    if medida:
        return f"{parte} {medida}" if d == 2 else f"{parte} de {medida}"
    return parte


# Intervalo de anos: só 1000 a 2100 em ordem crescente; telefone e CEP têm outros tamanhos. Com moeda antes, é preço.
_INTERVALO_DE_ANOS = re.compile(r"(?<![\w.,/$€£-])(?<![$€£]\s)(\d{4})-(\d{4})(?![\w/-]|[.,]\d)")
_UNIDADE_DEPOIS = re.compile(
    r"\s?(?:%|(?:" + "|".join(re.escape(u) for u in sorted(_MEDIDAS_PT, key=len, reverse=True)) + r")(?![\w²³]))",
    re.IGNORECASE,
)


# "1914-18". Depois destas palavras é código ("conta 1534-56"), não intervalo
_ANO_ABREVIADO = re.compile(r"(?<![\w.,/$€£-])(?<![$€£]\s)(\d{4})-(\d{2})(?![\w/-]|[.,]\d)")
_ANTES_DE_CODIGO = re.compile(
    r"(?:\b(?:conta|agência|código|protocolo|processo|matrícula|telefone|ramal|série|modelo|registro|placa|cep)\W{0,3}"
    r"(?:corrente\W{1,3})?(?:n[.\s]{0,2}[º°o]?\W{0,3}|número\W{1,3})?|\b(?:n(?:\.\s?)?[º°]|n\.|número)\W{0,3})$",
    re.IGNORECASE,
)


def _fim_abreviado(m) -> bool:
    """Se "1914-18" é intervalo de anos. "2020-12" pode ser o mês: fim até 12 só vale antes de 1970."""
    inicio, fim = int(m.group(1)), int(m.group(2))
    if not 1400 <= inicio <= 2099 or fim <= inicio % 100 or (fim <= 12 and inicio >= 1970):
        return False
    if _ANTES_DE_CODIGO.search(m.string, max(0, m.start() - 30), m.start()):
        return False
    return not _UNIDADE_DEPOIS.match(m.string, m.end())


def _ano_abreviado(m) -> str:
    """'1914-18' → 'mil novecentos e quatorze a dezoito'."""
    if not _fim_abreviado(m):
        return m.group(0)
    return f"{_numero_extenso(int(m.group(1)))} a {_numero_extenso(int(m.group(2)))}"


def _intervalo_de_anos(m) -> str:
    """'1990-2000' → 'mil novecentos e noventa a dois mil'."""
    a, b = int(m.group(1)), int(m.group(2))
    if not 1000 <= a < b <= 2100:
        return m.group(0)
    # "1000-2000 km": o segundo número fica para a leitura da unidade
    fim = m.group(2) if _UNIDADE_DEPOIS.match(m.string, m.end()) else _numero_extenso(b)
    return f"{_numero_extenso(a)} a {fim}"


def _expandir_numeros_pt(texto: str) -> str:
    """Expande números, ordinais, porcentagens, moedas, datas, unidades."""

    # Antes de procurar dígitos e unidades: "½" não é decimal e "1⁄2 kg" não são dois quilos.
    texto = _FRACAO_UNICODE.sub(_separar_fracao, texto)
    # As seções podem ter romanos mesmo sem nenhum dígito decimal.
    if _DIGITO.search(texto):
        texto = _expandir_valores_pt(texto)
    return _expandir_romanos_de_secao_pt(texto)


def _expandir_valores_pt(texto: str) -> str:
    # Ordinais: 1º → primeiro, 2ª → segunda
    def _ordinal(m):
        n = int(m.group(1))
        if n < 1 or n > 999:
            return m.group(0)
        if m.group(2) == "º" and 100 <= n <= 360 and _proxima_palavra(m.string, m.end()) not in _SUBSTANTIVOS_ORDINAIS:
            return _numero_extenso(n) + " graus"  # "360º" é ângulo; "233º batalhão" é ordinal
        masc = _ordinal_masculino(n)
        if m.group(2) == "ª":
            return " ".join(p[:-1] + "a" for p in masc.split())
        return masc

    texto = re.sub(r"(\d+)\.?([ºª])", _ordinal, texto)

    # Horas: 10h30 → dez horas e trinta minutos; 7:45 → sete horas e quarenta e cinco minutos
    def _hora(m):
        h = int(m.group(1))
        mi = int(m.group(2)) if m.group(2) else 0
        if h > 24 or mi > 59:
            return m.group(0)
        nome_h = _numero_extenso(h, fem=True)
        partes = [nome_h + (" hora" if h == 1 else " horas")]
        if mi:
            partes.append("e " + _numero_extenso(mi) + (" minuto" if mi == 1 else " minutos"))
        return " ".join(partes)

    texto = re.sub(r"(?<![\w:/⁄])(\d{1,2})h(?:(\d{2})(?:[ \t]*min)?)?(?!\w)", _hora, texto)
    texto = re.sub(r"(?<![\w:.,])(\d{1,2}):(\d{2})(?!\d|[\w:.,]\d)", _hora, texto)

    # Placar (3x1) e intervalo de anos (1990-2000), antes de unidades e números avulsos
    texto = _PLACAR.sub(_placar, texto)
    texto = _INTERVALO_DE_ANOS.sub(_intervalo_de_anos, texto)
    texto = _ANO_ABREVIADO.sub(_ano_abreviado, texto)

    # Milhar separado por espaço (PDF): 12 000 → 12000
    texto = re.sub(
        r"(?<![\w.,])\d{1,3}(?:[ \u00a0\u202f]\d{3})+(?![\w]|[.,]\d)",
        lambda m: re.sub(r"[ \u00a0\u202f]", "", m.group(0)),
        texto,
    )

    # Porcentagem: 50% → cinquenta por cento
    texto = re.sub(
        r"\b(\d+(?:[.,]\d+)?)\s*%",
        lambda m: _decimal_extenso(m.group(1)) + " por cento",
        texto,
    )

    # Unidades (PT-BR): 10km → dez quilômetros; 2 m² → dois metros quadrados
    texto = _expandir_unidades_pt(texto)

    # Moedas e réis antigos (função própria, mais abaixo)
    texto = _expandir_moedas_pt(texto)

    # Datas DD/MM/YYYY
    def _data_pt(m):
        d, mes, a = int(m.group(1)), int(m.group(2)), int(m.group(3))
        return f"{_numero_extenso(d)} de {_MESES_PT[mes]} de {_numero_extenso(a)}"

    texto = re.sub(r"\b(0?[1-9]|[12]\d|3[01])/(0?[1-9]|1[0-2])/(\d{4})\b", _data_pt, texto)

    # Frações depois das datas para preservar "1/2/2026".
    if "/" in texto or "⁄" in texto:
        texto = _MEIA_EM_MEIA_HORA.sub("meia em meia hora", texto)
        texto = _FRACAO.sub(_fracao, texto)

    # Capítulo N, página N, apartamento N → por extenso; "páginas 10-15" e "capítulos 3 a 5" leem os dois números
    texto = re.sub(
        r"\b(" + _PALAVRAS_COM_NUMERO + r")\s+(\d+)(?:(?:[-–]|\s+a\s+)(\d+))?\b(?![.,]\d)",
        _numero_depois_de_palavra,
        texto,
        flags=re.IGNORECASE,
    )

    return texto


def _expandir_romanos_de_secao_pt(texto: str) -> str:
    if not re.search(r"\s[IVXLCDM]|\b(?i:cap[íi]tulo)\s", texto):
        return texto
    # Só em "capítulo": romano minúsculo ("capítulo iv") e o XXXX aditivo de edições antigas ("LXXXXIX")
    texto = re.sub(
        r"\b((?i:cap[íi]tulo))\s+((?i:L?X{4}(?:IX|IV|V?I{0,4}))|[ivx]+)\b",
        lambda m: m.group(1) + " " + _numero_extenso(_romano_para_int(m.group(2))),
        texto,
    )

    texto = _SERIE_DE_ROMANOS.sub(_serie_de_romanos, texto)

    # Romanos maiúsculos e válidos depois de seção: Capítulo X, Parte II, inciso IV, anexo II
    def _romano_secao(m):
        n = _romano(m.group(2))
        return m.group(1) + " " + _numero_extenso(n) if n else m.group(0)

    texto = re.sub(
        r"\b((?i:" + _SECAO_ROMANO_CAPITULO + r"))\s+(X{1,3}(?:IX|IV|VI?)?|IX|IV|VI?|I{1,3})\b",
        _romano_secao,
        texto,
    )

    texto = re.sub(
        r"\b((?i:" + _SECAO_ROMANO_INCISO + r"))\s+([IVXL]{2,}|[IVX])\b",
        _romano_secao,
        texto,
    )

    # Romanos maiúsculos depois de século/tomo/volume/título/canto/artigo: século XXI → século vinte e um
    texto = re.sub(
        r"\b((?i:" + _SECAO_ROMANO_TITULO + r"))\s+([IVXLCDM]{1,8})\b",
        _romano_secao,
        texto,
    )

    return texto


def _expandir_simbolos(texto: str) -> str:
    """Expande símbolos comuns."""
    if not re.search(r"[&@+=#]", texto):
        return texto
    # Espaço ao redor do símbolo é absorvido pela troca: "Tom & Jerry" → "Tom e Jerry" (sem espaço duplo).
    subs = [
        (r"[ \t]*&[ \t]*", " e "),
        (r"[ \t]*@[ \t]*", " arroba "),
        (r"[ \t]*\+[ \t]*", " mais "),
        (r"[ \t]*=[ \t]*", " igual "),
        (r"[ \t]*#[ \t]*", " número "),
    ]
    for padrao, repl in subs:
        texto = re.sub(padrao, repl, texto)
    return texto


# ═══════════════════════════════════════════════════════════════════════════════
#  Siglas
# ═══════════════════════════════════════════════════════════════════════════════

_SIGLAS_LIDAS_COMO_PALAVRA = frozenset({
    "IBGE", "PETROBRAS", "EMBRAER", "FIESP", "SESI", "SENAI", "SENAC",
    "SESC", "IPTU", "IPVA", "FGTS", "PIS", "COFINS", "ICMS", "IPI",
    "UNESCO", "UNICEF", "ONU", "UE", "NASA", "NATO", "OPEP", "MERCOSUL",
    "BNDES", "INSS", "SUS", "FAB", "MEC",
    "OTAN", "FIFA", "AIDS", "OVNI", "DETRAN", "PROCON", "ANVISA", "IBAMA", "FUNAI", "ENEM",
    "INMETRO", "SEBRAE", "EMBRAPA", "CAPES", "USP", "UNICAMP", "UNESP", "UNIFESP", "FUVEST",
    "PUC", "ONG", "ABIN", "DOPS", "FEBEM", "INPE", "IPEA", "ANATEL", "ANEEL", "ANAC", "BOPE",
    "SAMU", "VIP", "NAFTA", "OPEC", "LASER", "RADAR", "SONAR", "UNAM", "SIDA",
})

_SIGLAS_SOLETRADAS = frozenset({
    "CPF", "RG", "CNPJ", "SSP", "TV", "HD", "DVD", "CD", "USB",
    "CPU", "RAM", "HDMI", "FPS", "RGB", "CEO", "CTO", "CFO",
    "HR", "RH", "TI", "EUA", "UK", "US", "BRL", "USD", "EUR",
    "STF", "STJ", "TSE", "TST", "TRF", "TJ", "OAB", "PT", "PSDB", "MDB", "PSOL", "PF", "PM",
    "PIB", "CEP", "CNH", "UTI", "SP", "RJ", "MG", "DF", "CBF", "ABL", "ABNT", "UFRJ", "UFMG",
    "DNA", "RNA", "HIV", "FBI", "CIA", "KGB", "BBC", "CNN", "IBM", "NBA", "NFL", "MIT", "URSS",
    "PC", "PDF", "SMS", "GPS", "DJ", "VHS", "MPB", "EEUU", "USA",
})

# Palavras curtas e frequentes (pt, en, es) que podem aparecer em títulos e nunca são siglas.
_PALAVRAS_CURTAS_COMUNS = frozenset("""
a o e é os as um uns de da do das dos em no na nos nas ao à aos às por que se me te ti lhe eu tu ele
vi ir vou vai foi ser era ver dar sou há boa bom mau má lar ar rio mal bem tão mim
ela nós vós eles elas meu teu seu sua mas nem ou já não sim lá cá aí ali só sem com pra pro mar sol
lua céu rei paz fim dia mês ano vez voz luz mãe pai avó avô fé dor amor vida
the of and to in on at by for an as is it be we he she you me my his her our its not no yes all
end day sun sea war man men god old new one two red
el la lo los las un una y del al en con por para su sus mi tu yo es son no si sí más fin día rey dios
""".split())

_NOMES_DAS_LETRAS = {
    "pt": {
        "A": "á", "B": "bê", "C": "cê", "D": "dê", "E": "é", "F": "efe", "G": "gê", "H": "agá", "I": "i",
        "J": "jota", "K": "cá", "L": "ele", "M": "eme", "N": "ene", "O": "ó", "P": "pê", "Q": "quê",
        "R": "erre", "S": "esse", "T": "tê", "U": "u", "V": "vê", "W": "dáblio", "X": "xis", "Y": "ípsilon",
        "Z": "zê",
    },
    "en": {
        "A": "ay", "B": "bee", "C": "see", "D": "dee", "E": "ee", "F": "ef", "G": "jee", "H": "aitch",
        "I": "eye", "J": "jay", "K": "kay", "L": "el", "M": "em", "N": "en", "O": "oh", "P": "pee",
        "Q": "cue", "R": "ar", "S": "ess", "T": "tee", "U": "you", "V": "vee", "W": "double you", "X": "ex",
        "Y": "why", "Z": "zee",
    },
    "es": {
        "A": "a", "B": "be", "C": "ce", "D": "de", "E": "e", "F": "efe", "G": "ge", "H": "hache", "I": "i",
        "J": "jota", "K": "ka", "L": "ele", "M": "eme", "N": "ene", "O": "o", "P": "pe", "Q": "cu",
        "R": "erre", "S": "ese", "T": "te", "U": "u", "V": "uve", "W": "uve doble", "X": "equis", "Y": "ye",
        "Z": "zeta",
    },
}

_PALAVRA = re.compile(r"[^\W\d_]+")
_ROMANO_IVX = re.compile(r"[IVX]{2,}")
_VOGAIS = frozenset("AEIOUYÁÉÍÓÚÂÊÔÃÕÀÜ")


# ═══════════════════════════════════════════════════════════════════════════════
#  Vocabulário do livro
# ═══════════════════════════════════════════════════════════════════════════════
# Palavras que o livro escreve em minúsculas em algum lugar: "CASA" num título é palavra porque
# "casa" aparece no texto; "OAB" nunca aparece assim, então é sigla. Guarda os últimos livros
# registrados (leitura guiada e conversão podem estar abertas ao mesmo tempo, com livros diferentes).

_MAX_VOCABULARIOS = 3
_vocabularios: dict = {}
_grupos_de_palavras: tuple = ()
_moeda_dos_livros: dict = {}  # chave do livro → "réis", "dólar" ou ""


def _moeda_do_livro(texto: str) -> str:
    if _FALA_DE_DOLAR.search(texto):
        return "dólar"
    return "réis" if _REIS_EM_OUTRO_VALOR.search(texto) or _FALA_DE_REIS.search(texto) else ""


def _atualizar_livro_em_reis() -> None:
    # A guiada e a conversão podem estar em livros diferentes: se um fala em dólar, "$500" segue como dólar
    global _livro_em_reis
    moedas = _moeda_dos_livros.values()
    _livro_em_reis = "réis" in moedas and "dólar" not in moedas


def registrar_vocabulario(chave: str, texto: str) -> int:
    """Registra as palavras que [texto] escreve com minúsculas. Devolve quantas são."""
    global _grupos_de_palavras
    palavras = frozenset(
        palavra.lower() for m in _PALAVRA.finditer(texto or "") if not (palavra := m.group()).isupper()
    )
    _vocabularios.pop(chave, None)
    _vocabularios[chave] = palavras
    _moeda_dos_livros[chave] = _moeda_do_livro(texto or "")
    while len(_vocabularios) > _MAX_VOCABULARIOS:
        antigo = next(iter(_vocabularios))
        _vocabularios.pop(antigo)
        _moeda_dos_livros.pop(antigo, None)
    _atualizar_livro_em_reis()
    # Consulta a partir do livro mais recente, sem duplicar os índices numa união.
    _grupos_de_palavras = tuple(grupo for grupo in reversed(_vocabularios.values()) if grupo)
    return len(palavras)


def esquecer_vocabulario(chave: str) -> None:
    """Remove o vocabulário de uma chave (ex.: fim de uma conversão) sem apagar outros livros abertos."""
    global _grupos_de_palavras
    removido = _vocabularios.pop(chave, None)
    moeda = _moeda_dos_livros.pop(chave, None)
    if removido is None and moeda is None:
        return
    _atualizar_livro_em_reis()
    _grupos_de_palavras = tuple(grupo for grupo in reversed(_vocabularios.values()) if grupo)


def esquecer_vocabularios() -> None:
    global _grupos_de_palavras
    _vocabularios.clear()
    _moeda_dos_livros.clear()
    _atualizar_livro_em_reis()
    _grupos_de_palavras = ()


# ═══════════════════════════════════════════════════════════════════════════════
#  Idioma do livro (vozes multilíngues)
# ═══════════════════════════════════════════════════════════════════════════════
# A leitura guiada define o idioma do livro aberto (global). A conversão usa o seu num ContextVar:
# a guiada e uma conversão podem rodar ao mesmo tempo no mesmo processo, com livros diferentes, e
# asyncio/to_thread copiam o contexto para as tarefas filhas, então o valor chega ao normalizador.

_IDIOMAS_DO_LIVRO = ("pt", "en", "es")
_idioma_da_guiada: str | None = None
# None = fora de contexto (vale o da guiada); "" = dentro de contexto, sem idioma reconhecido.
_idioma_do_contexto: contextvars.ContextVar = contextvars.ContextVar("idioma_do_livro", default=None)


def _codigo_do_idioma(idioma: str | None) -> str:
    """"pt", "en" ou "es" a partir de "pt-BR", "EN" etc.; "" quando não é um desses."""
    codigo = re.split(r"[-_]", (idioma or "").strip().lower())[0]
    return codigo if codigo in _IDIOMAS_DO_LIVRO else ""


def definir_idioma_do_livro(idioma: str | None) -> None:
    """Idioma do livro da leitura guiada (chamado pelo Kotlin). Valor fora de pt/en/es vira None."""
    global _idioma_da_guiada
    _idioma_da_guiada = _codigo_do_idioma(idioma) or None


@contextlib.contextmanager
def com_idioma_do_livro(idioma: str | None):
    """Idioma do livro só dentro do bloco. Idioma desconhecido vale como "sem idioma" e não cai no
    da leitura guiada: a conversão de outro livro não pode herdar o idioma errado."""
    token = _idioma_do_contexto.set(_codigo_do_idioma(idioma))
    try:
        yield
    finally:
        _idioma_do_contexto.reset(token)


def idioma_do_livro() -> str | None:
    """Idioma do contexto atual, se houver; senão o da leitura guiada."""
    contexto = _idioma_do_contexto.get()
    if contexto is None:
        return _idioma_da_guiada
    return contexto or None


def _eh_sigla_conhecida(palavra: str) -> bool:
    return palavra in _SIGLAS_LIDAS_COMO_PALAVRA or palavra in _SIGLAS_SOLETRADAS


def _eh_palavra(palavra: str) -> bool:
    minuscula = palavra.lower()
    if minuscula in _PALAVRAS_CURTAS_COMUNS:
        return True
    for grupo in _grupos_de_palavras:
        if minuscula in grupo:
            return True
    return False


def _le_como_palavra(w: str, em_sequencia: bool) -> bool:
    """Decide se a palavra maiúscula [w] (2+ letras) é lida como palavra ou fica como sigla."""
    conhecida = _eh_palavra(w)
    if em_sequencia and conhecida:
        return True  # título: "PARA TI", "TAKE US HOME" (o vocabulário vence a lista de siglas)
    if _eh_sigla_conhecida(w) or not any(c in _VOGAIS for c in w):
        return False  # "OAB", "STF", "CNPJ"
    if conhecida:
        return True  # "viu A CASA"
    if em_sequencia:
        # Num título, palavra curta que o livro nunca escreve em minúsculas é sigla ("A HISTÓRIA DA
        # OAB"). Sem vocabulário registrado não há como saber: lê como palavra.
        return len(w) >= 4 or not _grupos_de_palavras
    return len(w) >= 5


def _romano_com_contexto(texto: str, palavras: list, i: int) -> bool:
    """"João VI" e "séculos XV e XVI": romano, não a palavra "vi" nem sigla. Vale colado a nome próprio ou
    depois de outro romano ("XV e XVI"); "eu VI" e "EU VI O MAR" continuam palavra."""
    w = palavras[i].group(0)
    if i == 0 or len(w) < 2 or not _ROMANO_IVX.fullmatch(w) or not _romano(w):
        return False
    anterior = palavras[i - 1].group(0)
    if texto[palavras[i - 1].end():palavras[i].start()].strip():
        return False
    if anterior in ("e", "a", "ao", "ou") and i > 1:
        antes = palavras[i - 2].group(0)
        return antes.isupper() and _romano(antes) > 0
    return len(anterior) > 2 and anterior[0].isupper() and anterior[1:].islower()


def _suavizar_caixa_alta(texto: str) -> str:
    """Passa para minúsculas o texto escrito em CAIXA ALTA (títulos, gritos).

    Sem isso, "O DIA EM QUE TUDO MUDOU" virava "dê i á é eme..." no passo de siglas, e os
    motores soletravam o resto. Continua em maiúsculas (para o passo de siglas) o que parece
    sigla (ver _le_como_palavra) e o romano no fim de uma sequência ("CHAPTER XII", "LUÍS XIV").
    Letra solta ("A", "O") não forma sequência sozinha.
    """
    palavras = list(_PALAVRA.finditer(texto))
    if not palavras:
        return texto
    caixa_alta = [p.group(0).isupper() for p in palavras]
    if not any(caixa_alta):
        return texto
    # Sem nenhuma minúscula (título de uma palavra só, como "PRÓLOGO" ou "FIM"): tudo é caixa alta.
    so_caixa_alta = all(caixa_alta)
    # Sequências de palavras maiúsculas seguidas; conta as de 2+ letras em cada uma.
    sequencia = [0] * len(palavras)
    longas = [0]
    for i, maiuscula in enumerate(caixa_alta):
        if maiuscula and i > 0 and caixa_alta[i - 1]:
            sequencia[i] = sequencia[i - 1]
        elif maiuscula:
            sequencia[i] = len(longas)
            longas.append(0)
        if maiuscula and len(palavras[i].group(0)) > 1:
            longas[sequencia[i]] += 1
    partes = []
    fim_anterior = 0
    for i, p in enumerate(palavras):
        w = p.group(0)
        partes.append(texto[fim_anterior:p.start()])
        fim_anterior = p.end()
        if not caixa_alta[i]:
            partes.append(w)
            continue
        # Romano depois de palavra de seção ("inciso VI", "CAPÍTULO VI O FIM") é número: fica em
        # maiúsculas para _expandir_numeros_pt, que só reconhece romano assim.
        if i > 0 and _PALAVRA_SECAO_ROMANO.fullmatch(palavras[i - 1].group(0)) and _romano(w) > 0:
            partes.append(w)
            continue
        if _romano_com_contexto(texto, palavras, i):
            partes.append(w)
            continue
        inicio = i == 0 or not caixa_alta[i - 1]
        em_sequencia = so_caixa_alta or longas[sequencia[i]] >= 2
        if len(w) == 1:
            # Letra solta só acompanha a sequência ("A CASA" → "a casa"); a do começo fica.
            partes.append(w.lower() if em_sequencia and i > 0 else w)
            continue
        # Romano fecha a sequência ("CHAPTER XII", "LUÍS XIV, O REI"): segue para os números/siglas.
        seguinte_colado = (
            i + 1 < len(palavras) and caixa_alta[i + 1]
            and not texto[p.end():palavras[i + 1].start()].strip()
        )
        romano = bool(_ROMANO_IVX.fullmatch(w)) and _romano(w) > 0
        romano_final = romano and not inicio and not seguinte_colado
        # Romano que abre o título ("XII", "XII. O RETORNO") segue para _expandir_romanos.
        romano_titulo = romano and i == 0 and (
            len(palavras) == 1 or texto[p.end():palavras[1].start()].strip()
        )
        if romano_final or romano_titulo:
            partes.append(w)
            continue
        # No meio de um título, "VI" de "EU VI O MAR" é palavra, não número nem sigla.
        if (em_sequencia and romano) or _le_como_palavra(w, em_sequencia):
            w = w.capitalize() if inicio else w.lower()
        partes.append(w)
    partes.append(texto[fim_anterior:])
    return "".join(partes)


# ═══════════════════════════════════════════════════════════════════════════════
#  Algarismos romanos (fora de "capítulo/século..." do português, tratados em _expandir_numeros_pt)
# ═══════════════════════════════════════════════════════════════════════════════

_ROMANO_VALIDO = re.compile(r"M{0,3}(?:CM|CD|D?C{0,3})(?:XC|XL|L?X{0,3})(?:IX|IV|V?I{0,3})")
_ORDINAIS_EN = (
    "", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth",
    "eleventh", "twelfth",
)
_ORDINAIS_ES = (
    "", "primero", "segundo", "tercero", "cuarto", "quinto", "sexto", "séptimo", "octavo", "noveno", "décimo",
)
# Depois destas palavras o romano é cardinal em inglês ("World War two"), não "the second".
_ANTES_DE_CARDINAL_EN = frozenset({"War", "Phase", "Type", "Class", "Level", "Stage", "Mark", "Grade"})
_NOMES_FEMININOS = frozenset({"Isabel", "Elizabeth", "Elisabete", "Beatriz", "Leonor", "Ester"})
_SECOES = (
    r"chapter|part|book|volume|section|act|scene|canto|cap[íi]tulo|parte|libro|tomo|secci[óo]n|acto|escena|siglo"
)


def _romano(r: str) -> int:
    return _romano_para_int(r) if r and _ROMANO_VALIDO.fullmatch(r) else 0


def _cardinal(n: int, lang: str) -> str:
    if lang == "en":
        return _numero_extenso_en(n)
    if lang == "es":
        return _numero_extenso_es(n)
    return _numero_extenso(n)


def _ordinal_en(n: int) -> str:
    if n < len(_ORDINAIS_EN):
        return _ORDINAIS_EN[n]
    if n < 20:
        return _numero_extenso_en(n) + "th"  # thirteenth..nineteenth
    if n < 100:
        dezena, unidade = divmod(n, 10)
        if not unidade:
            return _DEZ_EN[dezena][:-1] + "ieth"  # twentieth, thirtieth
        return _DEZ_EN[dezena] + "-" + _ORDINAIS_EN[unidade]
    return _numero_extenso_en(n)


def _numero_de_nome(nome: str, n: int, lang: str) -> str:
    """Romano depois de nome: "Pedro I" → "primeiro", "Luís XIV" → "catorze", "Henry VIII" → "the eighth"."""
    if lang == "en":
        return _cardinal(n, lang) if nome in _ANTES_DE_CARDINAL_EN else "the " + _ordinal_en(n)
    if n > 10:
        return _cardinal(n, lang)
    ordinal = _ORDINAIS_ES[n] if lang == "es" else _ordinal_masculino(n)
    if nome.endswith("a") or nome in _NOMES_FEMININOS:
        return " ".join(p[:-1] + "a" for p in ordinal.split())
    return ordinal


_DEPOIS_DO_VERBO_VI = re.compile(r"\s+(?:o|a|os|as|um|uma|que|ele|ela|eles|elas|meu|minha|seu|sua|isso|tudo|nada)\b")


def _expandir_romanos(texto: str, lang: str) -> str:
    """Romanos com contexto seguro: parágrafo só com o número, início de título ("XII. O retorno"),
    depois de seção (chapter, capítulo, libro...) e depois de nome ("Luís XIV", "Henry VIII")."""
    if not re.search(r"\b[IVXLCDM]", texto):
        return texto
    # Parágrafo que é só o romano ("XII", "IV."): título de capítulo.
    sozinho = re.fullmatch(r"(\s*)([IVXLCDM]+)(\s*[.:]?\s*)", texto)
    if sozinho and _romano(sozinho.group(2)):
        return sozinho.group(1) + _cardinal(_romano(sozinho.group(2)), lang) + sozinho.group(3)

    def _inicio(m):
        n = _romano(m.group(2))
        return m.group(1) + _cardinal(n, lang) + m.group(3) if n else m.group(0)

    texto = re.sub(r"(?m)^(\s*)([IVXL]{2,})(\s*[.:)\-–—]\s)", _inicio, texto)

    def _secao(m):
        n = _romano(m.group(2))
        return m.group(1) + " " + _cardinal(n, lang) if n else m.group(0)

    texto = re.sub(r"\b((?i:" + _SECOES + r"))\s+([IVXLCDM]+)\b", _secao, texto)

    def _nome(m):
        nome, romano = m.group(1), m.group(2)
        n = _romano(romano)
        if not n or (lang == "en" and romano == "I"):  # "Then I went"
            return m.group(0)
        if romano == "VI" and lang == "pt" and nome.endswith("a") and _DEPOIS_DO_VERBO_VI.match(m.string, m.end()):
            return nome + " vi"  # "Eu e Maria VI o mar": o verbo, não a rainha
        return nome + " " + _numero_de_nome(nome, n, lang)

    return re.sub(r"\b([A-ZÀ-Ý][a-zà-ÿ]+)\s+([IVX]+)\b(?![\w'’])", _nome, texto)


def _expandir_siglas(texto: str, idioma: str = "pt") -> str:
    """Expande siglas: lidas como palavra ou soletradas (nomes das letras no idioma do texto)."""
    nomes = _NOMES_DAS_LETRAS.get(idioma.lower()[:2], _NOMES_DAS_LETRAS["pt"])

    def _soletrar(sigla: str) -> str:
        # Nomes das letras ("efe cê dê"): letras soltas ("f c d") os motores leem mal ou engolem.
        return " ".join(nomes.get(c, c.lower()) for c in sigla.upper())

    def _substituir_sigla(m):
        s = m.group(0).upper().strip()
        if s in _SIGLAS_LIDAS_COMO_PALAVRA:
            return s.lower()
        if s in _SIGLAS_SOLETRADAS or not any(c in _VOGAIS for c in s):
            return _soletrar(s)
        if len(s) <= 4 and s.isalpha() and s != s.lower():
            return _soletrar(s)
        return m.group(0)

    # Aplica apenas em palavras que NÃO são início de sentença (evita falso positivo)
    texto = re.sub(r"(?<![.!?]\s)\b[A-Z]{2,8}\b", _substituir_sigla, texto)
    return texto


# ═══════════════════════════════════════════════════════════════════════════════
#  Normalização geral (pontuação, espaços)
# ═══════════════════════════════════════════════════════════════════════════════

def _normalizar_pontuacao(texto: str) -> str:
    """Garante espaçamento consistente ao redor de pontuação."""
    texto = re.sub(r"\s+([,.;:!?])", r"\1", texto)
    # Pontuação antes de aspa ou parêntese de fechamento fica colada nele ("“Olá,” disse" não vira "Olá, ").
    # Entre dígitos o ponto ou a vírgula é parte do número ("2,5 milhões", "1.234"): não separar.
    texto = re.sub(rf"([,;:.!?]){_SEM_FECHAMENTO}(?=\S)(?!(?<=\d[.,:])\d)", r"\1 ", texto)
    texto = re.sub(r"\s+", " ", texto)
    return texto.strip()


# ═══════════════════════════════════════════════════════════════════════════════
#  Ponto de entrada principal
# ═══════════════════════════════════════════════════════════════════════════════

_UNI_EN = ["zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
           "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"]
_DEZ_EN = ["", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"]


def _numero_extenso_en(n: int) -> str:
    if n < 0:
        return "minus " + _numero_extenso_en(-n)
    if n < 20:
        return _UNI_EN[n]
    if n < 100:
        return _DEZ_EN[n // 10] + (f"-{_UNI_EN[n % 10]}" if n % 10 else "")
    if n < 1000:
        return _UNI_EN[n // 100] + " hundred" + (f" {_numero_extenso_en(n % 100)}" if n % 100 else "")
    for limite, nome in ((1_000_000_000, "billion"), (1_000_000, "million"), (1000, "thousand")):
        if n >= limite:
            resto = n % limite
            return _numero_extenso_en(n // limite) + f" {nome}" + (f" {_numero_extenso_en(resto)}" if resto else "")
    return str(n)


def _ano_extenso_en(n: int) -> str:
    """1984 → nineteen eighty-four; 2005 → two thousand five; 2024 → twenty twenty-four."""
    if 2000 <= n <= 2009:
        return _numero_extenso_en(n)
    hi, lo = divmod(n, 100)
    if lo == 0:
        return _numero_extenso_en(hi) + " hundred"
    return _numero_extenso_en(hi) + " " + (f"oh {_UNI_EN[lo]}" if lo < 10 else _numero_extenso_en(lo))


_UNI_ES = ["cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez", "once",
           "doce", "trece", "catorce", "quince", "dieciséis", "diecisiete", "dieciocho", "diecinueve", "veinte",
           "veintiuno", "veintidós", "veintitrés", "veinticuatro", "veinticinco", "veintiséis", "veintisiete",
           "veintiocho", "veintinueve"]
_DEZ_ES = ["", "", "", "treinta", "cuarenta", "cincuenta", "sesenta", "setenta", "ochenta", "noventa"]
_CEN_ES = ["", "ciento", "doscientos", "trescientos", "cuatrocientos", "quinientos", "seiscientos",
           "setecientos", "ochocientos", "novecientos"]


def _numero_extenso_es(n: int, apocopar: bool = False) -> str:
    """Cardinal em espanhol; `apocopar` troca 'uno' por 'un' antes de substantivo (veintiún, treinta y un)."""
    if n < 0:
        return "menos " + _numero_extenso_es(-n)
    if n < 30:
        if apocopar and n == 1:
            return "un"
        if apocopar and n == 21:
            return "veintiún"
        return _UNI_ES[n]
    if n < 100:
        u = n % 10
        return _DEZ_ES[n // 10] + (" y " + _numero_extenso_es(u, apocopar) if u else "")
    if n == 100:
        return "cien"
    if n < 1000:
        r = n % 100
        return _CEN_ES[n // 100] + (" " + _numero_extenso_es(r, apocopar) if r else "")
    if n < 1_000_000:
        m, r = divmod(n, 1000)
        prefixo = "mil" if m == 1 else _numero_extenso_es(m, True) + " mil"
        return prefixo + (" " + _numero_extenso_es(r, apocopar) if r else "")
    if n < 1_000_000_000:
        m, r = divmod(n, 1_000_000)
        prefixo = "un millón" if m == 1 else _numero_extenso_es(m, True) + " millones"
        return prefixo + (" " + _numero_extenso_es(r, apocopar) if r else "")
    return str(n)


def _expandir_numeros_soltos_en_es(texto: str, lang: str) -> str:
    """Números soltos em inglês/espanhol ('99', '1,500', '3.5', '1984', '50%') para extenso."""
    en = lang == "en"
    milhar = "," if en else "."
    decimal = "." if en else ","
    cardinal = _numero_extenso_en if en else _numero_extenso_es
    ponto = " point " if en else " coma "
    por_cento = " percent" if en else " por ciento"

    def _inteiro_txt(digitos: str) -> str:
        if len(digitos) > 9 or (len(digitos) > 1 and digitos.startswith("0")):
            return " ".join(_UNI_EN[int(d)] if en else _UNI_ES[int(d)] for d in digitos)
        return cardinal(int(digitos))

    def _numero(m):
        inteiro = m.group("int").replace(milhar, "")
        dec = m.group("dec")
        pct = m.group("pct")
        if dec is None and en and len(inteiro) == 4 and 1100 <= int(inteiro) <= 2099 and milhar not in m.group("int"):
            falado = _ano_extenso_en(int(inteiro))
        else:
            falado = _inteiro_txt(inteiro)
        if dec:
            falado += ponto.rstrip() + " " + " ".join(_UNI_EN[int(d)] if en else _UNI_ES[int(d)] for d in dec)
        return falado + (por_cento if pct else "")

    padrao = (
        rf"(?<![\w.,])(?P<int>\d{{1,3}}(?:{re.escape(milhar)}\d{{3}})+|\d+)"
        rf"(?:{re.escape(decimal)}(?P<dec>\d+))?(?P<pct>\s?%)?(?![\w])"
    )
    return re.sub(padrao, _numero, texto)


def _expandir_numeros_soltos_pt(texto: str) -> str:
    """Expande inteiros e decimais que sobraram ('99', '1.990', '3,5') para extenso.

    Só roda quando pedido (`numeros_soltos=True`): o tokenizador do Pocket TTS não lê dígitos,
    enquanto os demais motores tratam números sozinhos e não devem mudar de comportamento.
    Dígitos colados a letras (A4, mp3, H2O) ficam intactos.
    """

    def _decimal(m):
        return _decimal_extenso(f"{m.group(1)},{m.group(2)}")

    def _inteiro(m):
        digitos = m.group(0).replace(".", "")
        agrupado = "." in m.group(0)  # "1.234.567" é quantidade; "1234567" é código
        if len(digitos) > (9 if agrupado else 6) or (len(digitos) > 1 and digitos.startswith("0")):
            return _digitos_extenso(digitos)
        return _numero_extenso(int(digitos), fem=_concorda_feminino(_proxima_palavra(m.string, m.end())))

    def _intervalo(m):
        a, b = int(m.group(1)), int(m.group(2))
        limite = 2100 if max(len(m.group(1)), len(m.group(2))) == 4 else 10 ** 4
        return f"{m.group(1)} a {m.group(2)}" if a < b <= limite else m.group(0)

    sem_letra_antes = r"(?<![\w.,])"
    sem_letra_depois = r"(?![\w])"
    # Telefones (99999-9999 / 9999-9999): dígito a dígito, com pausa entre os blocos
    def _telefone(m):
        a, b = m.group(1), m.group(2)
        if len(a) == 4 and int(a) < int(b) <= 2100:  # 1984-1990 é intervalo de anos, não telefone
            return m.group(0)
        return _digitos_extenso(a) + ", " + _digitos_extenso(b)

    texto = re.sub(r"\b(\d+)(O+)\b", lambda m: m.group(1) + "0" * len(m.group(2)), texto)  # OCR: 420O → 4200
    texto = re.sub(r"(?<![\w.,-])(\d{4,5})-(\d{4})(?![\w-]|[.,]\d)", _telefone, texto)
    # Intervalos com hífen: 10-20 → 10 a 20, 1984-1990 → 1984 a 1990 (telefones 99999-9999 ficam)
    texto = re.sub(r"(?<![\w.,-])(\d{1,4})-(\d{1,4})(?![\w-]|[.,]\d)", _intervalo, texto)
    texto = re.sub(rf"{sem_letra_antes}(\d+),(\d+){sem_letra_depois}", _decimal, texto)
    texto = re.sub(rf"{sem_letra_antes}\d{{1,3}}(?:\.\d{{3}})+{sem_letra_depois}", _inteiro, texto)
    texto = re.sub(rf"{sem_letra_antes}\d+{sem_letra_depois}", _inteiro, texto)
    return texto


def _remover_travessoes(texto: str) -> str:
    """Tira travessões de diálogo e os troca por pausa (o Pocket os lê como um ruído estranho).

    '— Não sei — disse Maria.' → 'Não sei, disse Maria.'; '10–20' → '10 a 20'.
    """
    texto = re.sub(r"(?m)^[ \t]*[—–―‒−][ \t]*", "", texto)          # marcador de fala no início da linha
    texto = re.sub(r"(?<=\d)[ \t]*[—–―‒−][ \t]*(?=\d)", " a ", texto)  # intervalos numéricos
    texto = re.sub(r"[ \t]*[—–―‒−][ \t]*$", "", texto, flags=re.MULTILINE)  # travessão sobrando no fim
    # A pontuação da fala já marca a pausa antes de "disse ela".
    texto = re.sub(r"""([.!?…]["'»›]*)(?:[ \t]*[—–―‒−][ \t]*|[ \t]+-[ \t]+)""", r"\1 ", texto)
    texto = re.sub(r"[ \t]*[—–―‒−][ \t]*", ", ", texto)              # travessão no meio → pausa
    texto = re.sub(r"([:;,])[ \t]+-[ \t]", r"\1 ", texto)         # ': - fala' → ': fala'
    texto = re.sub(r"[ \t]-[ \t]", ", ", texto)                   # hífen usado como travessão
    texto = re.sub(r",[ \t]*,", ",", texto)
    texto = re.sub(r",[ \t]*([.!?…])", r"\1", texto)
    return _limpar_simbolos_pocket(texto)


# Símbolos que o Pocket lê como som/fala ou que abrem o áudio com ~0,6 s de vazio: no INÍCIO do
# texto (hífen, marcador, reticências, #, *) e em quebras de cena ("***", "* * *", "---").
_SIMBOLOS_DE_ABERTURA = r"\s\-–—―‒−•·▪◦*#_~^|<>…"


def _parenteses_por_pausa(texto: str) -> str:
    """Troca (), [] e {} por pausas. Medido no Redmi com o Pocket (Whisper-small, 8 frases × 8 variantes):
    texto entre parênteses perdia 8% das palavras e errava outros 20-30%, às vezes com um "Pui!" no fim;
    aspas, vírgulas, dois-pontos, ponto e vírgula e travessões viraram vírgula ficaram em 0-1%."""
    if not re.search(r"[()\[\]{}]", texto):
        return texto
    texto = re.sub(r"[ 	]*[(\[{][ 	]*", ", ", texto)
    texto = re.sub(r"[ 	]*[)\]}][ 	]*", ", ", texto)
    texto = re.sub(r"[ 	]*,(?:[ 	]*,)+", ",", texto)          # vírgulas repetidas
    texto = re.sub(r"(?m)^[ 	,]+", "", texto)                    # vírgula no começo da linha
    texto = re.sub(r"[ 	]*,[ 	]*(?=[.!?…:;]|$)", "", texto, flags=re.MULTILINE)  # vírgula antes de pontuação/fim
    return texto.strip()


def _limpar_simbolos_pocket(texto: str) -> str:
    texto = re.sub(r"(?m)^[ \t]*(?:[*_=~#\-–—―‒−]{2,}|[*_=~#\-–—―‒−](?:[ \t][*_=~#\-–—―‒−])+)[ \t]*$", "", texto)  # quebra de cena
    texto = re.sub(rf"(?m)^[{_SIMBOLOS_DE_ABERTURA}]+(?=[^\s])", "", texto).strip()
    return texto if any(c.isalnum() for c in texto) else ""  # só símbolos: nada para falar


def normalizar(
    texto: str,
    idioma: str = "pt",
    numeros_soltos: bool = False,
    sem_travessoes: bool = False,
) -> str:
    """Normaliza texto para TTS: expande abreviações, números, moedas, etc.

    Args:
        texto: Texto bruto de entrada.
        idioma: Código do idioma ('pt', 'en', ou prefixo como 'pt-BR').
        numeros_soltos: Se True (só português), também expande inteiros/decimais soltos
            ('99' → 'noventa e nove'). Usado pelo Pocket TTS, que não lê dígitos.

    Returns:
        Texto normalizado, pronto para G2P.
    """
    if not texto or not texto.strip():
        return texto

    t = unicodedata.normalize("NFC", texto)

    # 1. Sanitização básica
    lang = idioma.lower()[:2]
    t = _sanitizar(t, lang)
    if lang == "pt" and ("-" in t or "−" in t):
        # Preserve o sinal antes de limpar travessões, inclusive no início da fala.
        # O sinal precisa estar junto do número e não pode separar um intervalo (10-20).
        t = re.sub(r"(?<![^\s(\[{])[-−](?=\d)", "menos ", t)
    if sem_travessoes:
        t = _remover_travessoes(t)
        t = _parenteses_por_pausa(t)

    # 2. Símbolos (antes da expansão de números)
    t = _expandir_simbolos(t)

    # Texto em CAIXA ALTA (títulos) vira minúsculas, senão cada palavra curta dele seria
    # soletrada como sigla. Antes dos números: "um" por extenso esconderia que o título é todo maiúsculo.
    t = _suavizar_caixa_alta(t)

    # 3. Expansões específicas do idioma

    if lang == "pt":
        # Antes das abreviações e das horas: "Mt 5:3" e "João 3:16" não podem virar horário
        if ":" in t:
            t = _expandir_referencias_biblicas(t)
        t = _expandir_abreviacoes_pt(t)
        t = _expandir_numeros_pt(t)
        if numeros_soltos and _DIGITO.search(t):
            t = _expandir_numeros_soltos_pt(t)
    elif lang == "en":
        t = _expandir_abreviacoes_en(t)
        if numeros_soltos and _DIGITO.search(t):
            t = _expandir_numeros_soltos_en_es(t, "en")
    elif lang == "es" and numeros_soltos and _DIGITO.search(t):
        t = _expandir_numeros_soltos_en_es(t, "es")

    # 4. Romanos com contexto (título, seção, nome) e siglas (após as abreviações, para evitar conflito)
    t = _expandir_romanos(t, lang)
    t = _expandir_siglas(t, lang)

    # 5. Normalização final de pontuação e espaços
    t = _normalizar_pontuacao(t)

    return t


def relatorio_trocas(
    texto: str,
    idioma: str = "pt",
    numeros_soltos: bool = False,
    sem_travessoes: bool = False,
) -> List[dict]:
    """Lista, linha a linha, o que a normalização troca (antes → depois), só para conferência.

    Não altera nada: chama `normalizar()` com as mesmas flags da síntese e compara palavra a
    palavra (difflib). Cada item é um trecho que mudou, com `antes` (como está) e `depois`
    (como será falado). Quando a troca é uma inserção/remoção pura, inclui uma palavra vizinha
    para o trecho fazer sentido. Espaços e pontuação que não mudam a leitura não aparecem.

    O texto deve chegar já com o dicionário de pronúncia aplicado (é quem chama que aplica).
    """
    trocas: List[dict] = []
    if not texto or not texto.strip():
        return trocas

    for linha in texto.split("\n"):
        if not linha.strip():
            continue
        depois = normalizar(
            linha, idioma, numeros_soltos=numeros_soltos, sem_travessoes=sem_travessoes
        )
        trocas.extend(comparar_textos(linha, depois))
    return trocas


_PONTUACAO_BORDAS = '.,;:!?"\'()«»“”‘’[]…—–-'


def _sem_pontuacao_bordas(palavras: List[str]) -> List[str]:
    """Tira pontuação das bordas de cada palavra e descarta as que ficam vazias (ex.: '—')."""
    return [p for p in (w.strip(_PONTUACAO_BORDAS) for w in palavras) if p]


def comparar_textos(antes: str, depois: str, *, linha=None) -> List[dict]:
    """Trocas entre duas versões de um mesmo trecho, por palavra (difflib), no formato
    `{"antes", "depois"}`. Usado pelo relatório para comparar o texto original com o texto após o
    dicionário de pronúncia e, depois, com a normalização. Texto igual ou vazio devolve `[]`.

    A pontuação das bordas não entra no par exibido ('coso,' e 'coso.' viram 'coso'), e uma troca
    que só mudou pontuação é descartada."""
    # Invisíveis tirados pela normalização não são troca de leitura ("es\u00adtá" → "está").
    palavras_antes = _INVISIVEIS.sub("", antes).split()
    palavras_depois = depois.split()
    casador = difflib.SequenceMatcher(None, palavras_antes, palavras_depois, autojunk=False)
    # Na revisão, o editor precisa do trecho literal (inclusive vírgulas internas) e da ocorrência.
    tokens = [m for m in re.finditer(r"\S+", antes) if _INVISIVEIS.sub("", m.group())] if linha is not None else []
    trocas: List[dict] = []
    for i1, i2, j1, j2 in _grupos_alterados(casador.get_opcodes()):
        ini_a, fim_a, ini_b, fim_b = i1, i2, j1, j2
        if i1 == i2 or j1 == j2:
            ini_a, fim_a = max(0, i1 - 1), min(len(palavras_antes), i2 + 1)
            ini_b, fim_b = max(0, j1 - 1), min(len(palavras_depois), j2 + 1)
        trecho_antes = _sem_pontuacao_bordas(palavras_antes[ini_a:fim_a])
        trecho_depois = _sem_pontuacao_bordas(palavras_depois[ini_b:fim_b])
        if trecho_antes == trecho_depois:
            continue  # só mudou pontuação
        troca = {
            "antes": " ".join(trecho_antes),
            "depois": " ".join(trecho_depois),
        }
        if tokens and ini_a < fim_a:
            inicio = tokens[ini_a].start()
            bruto = antes[inicio:tokens[fim_a - 1].end()]
            original = bruto.strip(_PONTUACAO_BORDAS + " \t") or bruto
            # O ponto consumido na expansão de "Dr." faz parte da chave. Mantê-lo fora
            # da correção deixaria uma pausa de fim de frase antes do nome.
            if ini_b < fim_b and bruto.endswith(original + ".") and not palavras_depois[fim_b - 1].endswith("."):
                original += "."
            troca.update(linha=linha, inicio=inicio + bruto.index(original), antes=original)
        trocas.append(troca)
    return trocas


def _grupos_alterados(ops) -> List[tuple]:
    """Junta trechos alterados separados por no máximo 1 palavra igual (ex.: 'R$ 45,90 e US$ 10'
    → um único grupo, em vez de 'e' casado no meio e a troca partida em dois pedaços sem sentido)."""
    grupos: List[list] = []
    aberto = False
    for k, (tag, i1, i2, j1, j2) in enumerate(ops):
        if tag == "equal":
            proximo_alterado = k + 1 < len(ops) and ops[k + 1][0] != "equal"
            if aberto and proximo_alterado and (i2 - i1) <= 1:
                grupos[-1][1], grupos[-1][3] = i2, j2  # ponte: palavras iguais entre duas trocas
            else:
                aberto = False
            continue
        if aberto:
            grupos[-1][1], grupos[-1][3] = i2, j2
        else:
            grupos.append([i1, i2, j1, j2])
            aberto = True
    return [tuple(g) for g in grupos]
