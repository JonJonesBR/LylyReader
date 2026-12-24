"""Limpeza do texto que a tela mostra: tira só o ruído de extração e preserva o texto do autor.

A conversão para fala (abreviações, números, moedas, datas) fica em text_normalizer.normalizar.
"""
import re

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


_SOBRESCRITO = re.compile(r"[\u00b9\u00b2\u00b3\u2070\u2074-\u2079]")
_DIGITO = re.compile(r"\d")
_RUIDO_ESPECIAL = re.compile(r"[\u00a0\u202f\u00ad\ufb00-\ufb06\uf0fe\ufffe\u200b-\u200d\u2060\ufeff]")
_ESPACO_ANTES_DE_SINAL = re.compile(r"[ \t]+(?!\.\.)([,.;:!?])")
_ESPACOS_REPETIDOS = re.compile(r"[ \t]{2,}")


def sanitize_text_noise(text: str) -> str:
    """Tira só o ruído de extração que nunca vira texto útil.

    Não mexe em aspas, links, e-mails, travessões nem em pontuação colada: isso é do autor.
    A conversão dessas coisas para fala fica em text_normalizer.
    """
    especial = bool(_RUIDO_ESPECIAL.search(text))
    if especial:
        text = text.replace("\u00a0", " ").replace("\u202f", " ").replace("\u00ad", "")
        for ligadura, letras in _LIGADURAS.items():
            text = text.replace(ligadura, letras)
    if _SOBRESCRITO.search(text):
        text = _NOTA_SOBRESCRITA.sub("", text)
    if "[" in text:
        text = _NOTA_ENTRE_COLCHETES.sub("", text)
    if especial:
        text = text.replace("\uf0fe", "").replace("\ufffe", "")
        text = re.sub(r"[\u200b-\u200d\u2060\ufeff]", "", text)
    if _DIGITO.search(text):
        text = re.sub(r"(?m)^[ \t]*\d[\d \t]{0,10}[ \t]*$", "", text)
        text = remover_digitos_isolados(text)
    # Espaço antes de pontuação sai, mas " ..." fica: as reticências são uma palavra à parte.
    text = _ESPACO_ANTES_DE_SINAL.sub(r"\1", text)
    return _ESPACOS_REPETIDOS.sub(" ", text)


def limpar_para_tela(text: str) -> str:
    """Texto que a tela mostra: sai o ruído, o resto fica como o autor escreveu.

    Junta a palavra partida por hífen no fim da linha e tira a quebra no meio da frase.
    Não expande abreviação, número nem símbolo: isso é só da fala.
    """
    text = sanitize_text_noise(text)
    if "\n" not in text and "_" not in text and not text.lstrip().startswith(("*", "=", "-")):
        return text.strip()
    if "\n" in text or text.lstrip().startswith(("*", "_", "=", "-")):
        text = re.sub(r"(?m)^\s*([*_=-])\1{2,}\s*$", "", text)  # linha decorativa
    if "\n" in text:
        text = re.sub(r"(?<=\w)-[ \t]*\n[ \t]*(?=\w)", "", text)
        text = re.sub(r"(?<=\w)[ \t]*\n[ \t]*(?=\w)", " ", text)
        text = re.sub(r"[ \t]+\n", "\n", text)
        text = re.sub(r"\n{3,}", "\n\n", text)
    if "_" in text:
        text = re.sub(r"(?<!\w)_([^_\n]+)_(?!\w)", r"\1", text)
    return _ESPACOS_REPETIDOS.sub(" ", text).strip()
