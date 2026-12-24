"""
fb2_extract.py - Texto de livros FictionBook (.fb2).

O FB2 é um XML único: cada <section> com <title> vira um capítulo, e os corpos de notas e comentários
ficam de fora. A leitura da árvore usa pilha, sem recursão, porque <section> pode aninhar fundo.
"""
import xml.etree.ElementTree as ET

LIMITE_BYTES = 50 * 1024 * 1024  # o mesmo teto por entrada do EPUB/DOCX
_CORPOS_FORA = ("notes", "comments")
_TAGS_DE_PARAGRAFO = ("p", "v", "subtitle", "text-author", "date", "th", "td")


def nome_da_tag(elemento) -> str:
    return elemento.tag.rsplit("}", 1)[-1]


def abrir(caminho: str):
    """Raiz do FB2, depois de recusar DTD e entidades. Lança ValueError se não der para ler."""
    from audiobook_android import _verificar_xml_sem_dtd

    with open(caminho, "rb") as entrada:
        dados = entrada.read(LIMITE_BYTES + 1)
    if len(dados) > LIMITE_BYTES:
        raise ValueError("invalido: FB2 grande demais")
    # Sem os bytes nulos, a declaração escrita em UTF-16/32 também aparece para a verificação.
    _verificar_xml_sem_dtd(dados.replace(b"\x00", b""), doctype_qualquer=True)
    try:
        raiz = ET.fromstring(dados)
    except (ET.ParseError, LookupError, ValueError) as e:
        raise ValueError(f"invalido: FB2 corrompido ({e})") from e
    if nome_da_tag(raiz) != "FictionBook":
        raise ValueError("invalido: o arquivo não é um FictionBook")
    return raiz


def texto_de(elemento) -> str:
    return " ".join("".join(elemento.itertext()).split())


def _tirar_chamadas_de_nota(corpo) -> None:
    """O número da chamada ("[1]") não é narrado: a nota fica de fora. O texto depois dele continua."""
    for link in corpo.iter():
        if nome_da_tag(link) == "a" and link.get("type") == "note":
            link.text = None
            del link[:]


def _blocos_do_corpo(corpo) -> list:
    blocos = []
    pilha = [(corpo, "")]
    while pilha:
        elemento, pai = pilha.pop()
        nome = nome_da_tag(elemento)
        if nome == "title":
            texto = " ".join(" ".join(texto_de(filho) for filho in elemento).split())
            eh_titulo = pai == "section"
        elif nome in _TAGS_DE_PARAGRAFO:
            texto, eh_titulo = texto_de(elemento), False
        else:
            pilha.extend((filho, nome) for filho in reversed(elemento))
            continue
        if texto:
            blocos.append((texto, eh_titulo))
    return blocos


def extrair_blocos(caminho: str) -> list:
    """Lista de (parágrafo, eh_titulo_de_capitulo), na ordem do livro."""
    blocos = []
    for corpo in abrir(caminho):
        if nome_da_tag(corpo) == "body" and corpo.get("name") not in _CORPOS_FORA:
            _tirar_chamadas_de_nota(corpo)
            blocos.extend(_blocos_do_corpo(corpo))
    if not blocos:
        raise ValueError("vazio: FB2 sem texto")
    return blocos
