"""Texto de PDF em parágrafos, puro (sem Android nem pypdf na lógica), usado pela conversão
(utils.py) e pela leitura guiada (audiobook_android.py).

O texto vem do pypdf em modo layout (recuo e espaços da justificação preservados); cada
página vira linhas, e as linhas viram parágrafos por recuo, linha em branco, travessão de
diálogo, título de capítulo ou linha curta terminada em pontuação. Cabeçalho, rodapé e
número de página saem antes. Parágrafo que atravessa a página é juntado à seguinte.
"""

import collections
import math
import re

from narration_normalizer import sanitize_text_noise

# Pontuação que encerra uma frase. Parágrafo que termina sem ela continua na página seguinte.
_PONTUACAO_FINAL = ('.', '!', '?', '\u2026', '"', '\u201d', '\u00bb', ')', ']', "'", '\u2019')

# Pronomes oblíquos: "dar-\nlhe" fica "dar-lhe" (o hífen é de verdade); outras palavras são coladas.
_PRONOMES = {
    "o", "a", "os", "as", "me", "te", "se", "lhe", "lhes", "nos", "vos", "lo", "la", "los", "las",
    "no", "na", "num", "numa",
}

# Prefixos que pedem hífen ("pré-escolar") quando a forma unida não aparece no livro.
_PREFIXOS = frozenset({"recém", "vice", "bem", "além", "aquém"})
# Também são sílabas ("ex-plicar", "pró-ximo", "pós-tumo"): só diante de palavra que o livro usa sozinha.
_PREFIXOS_OU_SILABAS = frozenset({"ex", "pré", "pós", "pró"})
_DIAS_DA_SEMANA = frozenset({"segunda", "terça", "quarta", "quinta", "sexta"})
_RE_PALAVRA = re.compile(r"\w+(?:-\w+)*")
# "exem-" no fim da linha e "plo" no começo da outra são pedaços, não palavras do livro.
_RE_FIM_COM_HIFEN = re.compile(r"\S*\w-$")
_RE_PEDACO_INICIAL = re.compile(r"^\w+(?:-\w+)*")

_RE_NUMERO_DE_PAGINA = re.compile(
    r"^\s*(?:[-\u2013\u2014]\s*)?(?:(?:p[a\u00e1]gina|page|p[a\u00e1]g\.?)\s*)?"
    r"\d{1,4}(?:\s*(?:/|de|of)\s*\d{1,4})?(?:\s*[-\u2013\u2014])?\s*$",
    re.IGNORECASE,
)
_RE_CONTATO = re.compile(
    r"^\s*(?:https?://|www\.|e-?mail\s*:|fones?\s*:|tel(?:efone)?\.?\s*:|"
    r"cep\s*:).*$",
    re.IGNORECASE,
)
# "Capítulo 3", "CAPITULO I": só com a inicial maiúscula (ou tudo maiúsculo), para "no capítulo 3 deste
# livro" no meio de frase não virar título. Romano só em maiúsculas, para "civil" não virar título.
_RE_TITULO = re.compile(r"^(?:Cap[ií]tulo|CAP[IÍ]TULO)\s+(?:\d+|[IVXLCDM]+)\b")
# Título seguido de texto corrido na mesma linha ("CAPITULO 1 A estória..."): separa se o resto for longo.
_RE_TITULO_COM_RESTO = re.compile(r"^((?:Cap[ií]tulo|CAP[IÍ]TULO)\s+(?:\d+|[IVXLCDM]+)\b\.?)\s+(.*)$")
_RE_DIALOGO = re.compile(r"^(?:\u2014|\u2013|--?)\s*\S")
# Consoante maiúscula isolada antes de minúscula ("N o topo", "D essa"). Vogais (A, E, O, É...) ficam.
# "C é" e "X é" não são capitular: é verbo ("C é uma letra") e a letra fica.
_RE_CAPITULAR = re.compile(r"^([BCDFGHJKLMNPQRSTVWXYZ])\s+(?!\u00e9\b)(?=[a-z\u00e0-\u00ff])")
# Linha com um vão largo no meio ("texto da coluna A      texto da coluna B"): sinal de duas colunas.
_RE_VAO_DE_COLUNA = re.compile(r"\S {8,}\S")

_LARGURA_CURTA = 0.6  # linha mais curta que isso (em relação à largura típica) pode fechar parágrafo
_MIN_PALAVRAS_RESTO_TITULO = 6
_MIN_LINHAS_MARGEM = 4  # página com menos linhas que isso usa a margem do livro todo
_MIN_LINHAS_PARA_COLUNAS = 10
_FRACAO_LINHAS_COM_VAO = 0.3  # parte das linhas com vão no meio para a página ser tratada como duas colunas


def salvar_texto_wikisource(caminho, destino, tarefa=None) -> bool:
    """Extrai a camada de texto da digitalização sem carregar o PDF inteiro em memória."""
    from pypdf import PdfReader

    with open(caminho, "rb") as entrada:
        leitor = PdfReader(entrada)
        paginas = []
        for pagina in leitor.pages:
            if tarefa is not None and not tarefa.isActive():
                return False
            paginas.extend(texto_das_paginas([pagina]))

    # Algumas digitalizações têm texto só na capa ou na introdução.
    com_texto = sum(sum(c.isalpha() for c in texto) >= 40 for texto in paginas)
    if com_texto * 5 < len(paginas):
        return False
    paragrafos = paragrafos_do_pdf(paginas)
    if not paragrafos:
        return False
    with open(destino, "w", encoding="utf-8") as saida:
        for paragrafo in paragrafos:
            saida.write(paragrafo["texto"] + "\n\n")
    return True


def texto_das_paginas(paginas) -> list[str]:
    """Texto de cada página do pypdf. Modo layout (preserva recuo e colunas), salvo em página de duas colunas,
    que vai para o modo padrão (no layout as colunas viram uma linha só). Se o layout lançar ou vier vazio,
    também modo padrão. Erros do modo padrão (senha, arquivo corrompido) propagam para quem chama."""
    textos = []
    for pagina in paginas:
        try:
            texto = pagina.extract_text(extraction_mode="layout") or ""
        except Exception:
            texto = ""
        if not texto.strip() or _parece_duas_colunas(texto):
            texto = pagina.extract_text() or ""
        textos.append(texto)
    return textos


def _parece_duas_colunas(texto_layout: str) -> bool:
    """Página com duas colunas: muitas linhas com um vão largo no meio. Título centralizado ou
    justificação comum não chegam a essa proporção."""
    nao_vazias = [linha for linha in texto_layout.expandtabs(4).splitlines() if linha.strip()]
    if len(nao_vazias) < _MIN_LINHAS_PARA_COLUNAS:
        return False
    com_vao = sum(1 for linha in nao_vazias if _RE_VAO_DE_COLUNA.search(linha.strip()))
    return com_vao >= len(nao_vazias) * _FRACAO_LINHAS_COM_VAO


def paragrafos_do_pdf(textos_paginas: list[str]) -> list[dict]:
    """Parágrafos do PDF, na ordem do texto: [{"texto", "pagina"}] (página 0-based onde o parágrafo começa).
    Sem texto narrável (só números ou símbolos), lista vazia."""
    paginas = _sem_ruido([_linhas(texto) for texto in textos_paginas])
    # Vocabulário do livro inteiro, uma vez: decide se o hífen de uma palavra partida fica.
    vocabulario = _vocabulario(paginas)
    # Sem página com linhas suficientes para medir a própria margem, vale a do livro todo.
    base_do_livro = _margem_base([recuo for linhas in paginas for recuo, texto in linhas if texto])
    resultado = []
    for indice_pagina, linhas in enumerate(paginas):
        primeiro_da_pagina = True
        for paragrafo in _paragrafos_da_pagina(linhas, base_do_livro, vocabulario):
            anterior = resultado[-1] if resultado else None
            if (
                primeiro_da_pagina
                and anterior is not None
                and not paragrafo["inicia"]
                and not anterior["titulo"]
                and not _termina_com_pontuacao(anterior["texto"])
            ):
                anterior["texto"] = _juntar(anterior["texto"], paragrafo["texto"], vocabulario)
            else:
                resultado.append({
                    "texto": paragrafo["texto"],
                    "pagina": indice_pagina,
                    "inicia": paragrafo["inicia"],
                    "titulo": paragrafo["titulo"],
                })
            primeiro_da_pagina = False

    saida = []
    for paragrafo in resultado:
        texto = _RE_CAPITULAR.sub(r"\1", paragrafo["texto"], count=1)
        if re.search(r"[^\W\d_]", texto):
            saida.append({"texto": texto, "pagina": paragrafo["pagina"]})
    return saida


def paragrafos_de_texto(texto: str) -> list[str]:
    """Parágrafos de um texto só (sem página): o mesmo tratamento de quebras e capitular."""
    return [p["texto"] for p in paragrafos_do_pdf([texto or ""])]


def remover_ruido_paginas(paginas: list[str]) -> list[str]:
    """Texto de cada página sem cabeçalho, rodapé, número de página nem linha de contato."""
    linhas_limpas = _sem_ruido([_linhas(pagina) for pagina in paginas])
    return ["\n".join(texto for _, texto in linhas).strip() for linhas in linhas_limpas]


def _linhas(texto: str) -> list[tuple[int, str]]:
    """Linhas como (recuo, conteúdo). O recuo é medido antes da limpeza (que colapsa os espaços do início);
    espaços internos (justificação) viram um só; linha em branco é (0, "")."""
    saida = []
    for bruta in (texto or "").expandtabs(4).splitlines():
        recuo = len(bruta) - len(bruta.lstrip(" "))
        saida.append((recuo, " ".join(sanitize_text_noise(bruta).split())))
    return saida


def _sem_ruido(paginas: list[list[tuple[int, str]]]) -> list[list[tuple[int, str]]]:
    """Tira número de página, contato e linhas que se repetem em ao menos 30% das páginas (cabeçalho/rodapé)."""
    ocorrencias = collections.Counter()
    for linhas in paginas:
        ocorrencias.update({texto for _, texto in linhas if texto and len(texto) <= 100})
    minimo = max(2, math.ceil(len(paginas) * 0.3))
    repetidas = {
        texto for texto, quantidade in ocorrencias.items()
        if len(paginas) > 1 and quantidade >= minimo
    }
    return [
        [
            (recuo, texto) for recuo, texto in linhas
            if not texto or not (
                _RE_NUMERO_DE_PAGINA.fullmatch(texto)
                or _RE_CONTATO.match(texto)
                or texto in repetidas
            )
        ]
        for linhas in paginas
    ]


def _paragrafos_da_pagina(linhas: list[tuple[int, str]], base_do_livro: int, vocabulario: frozenset) -> list[dict]:
    """Agrupa as linhas de uma página em parágrafos. "inicia" diz se o parágrafo começou por sinal
    próprio (recuo, travessão, título, linha em branco no meio da página) e não por continuação."""
    com_texto = [(recuo, texto) for recuo, texto in linhas if texto]
    if not com_texto:
        return []
    if _pagina_espacada(linhas):
        # Espaçamento da página (linha em branco entre quase todas as linhas) não separa parágrafo.
        linhas = com_texto
    base = _margem_base([recuo for recuo, _ in com_texto]) if len(com_texto) >= _MIN_LINHAS_MARGEM else base_do_livro
    comprimentos = sorted(len(texto) for _, texto in com_texto)
    largura = comprimentos[min(len(comprimentos) - 1, int(len(comprimentos) * 0.9))]
    curta = largura * _LARGURA_CURTA

    paragrafos = []
    atual = None
    em_branco = False
    apos_titulo = False
    for recuo, texto in _separar_titulos(linhas):
        if not texto:
            em_branco = True
            continue
        # Título no meio de frase ("...no\ncapítulo 3 deste livro") não quebra o parágrafo: só vale depois de
        # frase fechada, linha em branco, recuo ou outro título.
        titulo = (
            bool(_RE_TITULO.match(texto))
            and len(texto) <= 100
            and (atual is None or em_branco or apos_titulo or recuo >= base + 2 or _termina_com_pontuacao(atual["texto"]))
        )
        recuo_novo = recuo >= base + 2
        dialogo = bool(_RE_DIALOGO.match(texto))
        nova = atual is None or em_branco or apos_titulo or titulo or recuo_novo or dialogo or atual["curta_final"]
        if nova:
            inicia = recuo_novo or dialogo or titulo or apos_titulo or (em_branco and bool(paragrafos))
            atual = {"texto": texto, "inicia": inicia, "titulo": titulo, "curta_final": False}
            paragrafos.append(atual)
        else:
            atual["texto"] = _juntar(atual["texto"], texto, vocabulario)
        atual["curta_final"] = len(texto) < curta and _termina_com_pontuacao(texto)
        em_branco = False
        apos_titulo = titulo
    return paragrafos


def _separar_titulos(linhas: list[tuple[int, str]]) -> list[tuple[int, str]]:
    """"Capítulo N" seguido de texto longo na mesma linha vira duas linhas: o título e o resto."""
    saida = []
    for recuo, texto in linhas:
        m = _RE_TITULO_COM_RESTO.match(texto) if texto else None
        if m and len(m.group(2).split()) >= _MIN_PALAVRAS_RESTO_TITULO:
            saida.append((recuo, m.group(1)))
            saida.append((0, m.group(2)))
        else:
            saida.append((recuo, texto))
    return saida


def _pagina_espacada(linhas: list[tuple[int, str]]) -> bool:
    """Linha em branco entre quase todas as linhas da página é espaçamento do PDF, não quebra de parágrafo."""
    textos = [texto for _, texto in linhas]
    entre = sum(
        1 for i in range(1, len(textos) - 1)
        if not textos[i] and textos[i - 1] and any(textos[i + 1:])
    )
    preenchidas = sum(1 for texto in textos if texto)
    return preenchidas >= _MIN_LINHAS_MARGEM and entre >= (preenchidas - 1) * 0.8


def _margem_base(recuos: list[int]) -> int:
    """Recuo mais comum (margem do corpo do texto); em empate, o menor. Sem linhas, zero."""
    if not recuos:
        return 0
    contagem = collections.Counter(recuos)
    return min(contagem, key=lambda recuo: (-contagem[recuo], recuo))


def _vocabulario(paginas: list[list[tuple[int, str]]]) -> frozenset:
    """Palavras inteiras do documento (minúsculas, com o hífen das compostas), sem os pedaços de palavra
    partida no fim da linha. Uma vez por documento, não por linha."""
    palavras = set()
    partida = False
    for linhas in paginas:
        for _, texto in linhas:
            if not texto:
                continue
            inteiras = _RE_PEDACO_INICIAL.sub("", texto) if partida else texto
            partida = _RE_FIM_COM_HIFEN.search(texto) is not None
            palavras.update(_RE_PALAVRA.findall(_RE_FIM_COM_HIFEN.sub("", inteiras).lower()))
    return frozenset(palavras)


def _juntar(anterior: str, proximo: str, vocabulario: frozenset = frozenset()) -> str:
    """Junta duas partes de um parágrafo: hífen de fim de linha some, salvo em palavra composta (ver
    _mantem_hifen); senão, espaço."""
    if not (re.search(r"\w-$", anterior) and re.match(r"\w", proximo)):
        return f"{anterior} {proximo}"
    hifen_fica = _mantem_hifen(anterior, proximo, vocabulario)
    return anterior + proximo if hifen_fica else anterior[:-1] + proximo


def _mantem_hifen(anterior: str, proximo: str, vocabulario: frozenset) -> bool:
    """Hífen de fim de linha que fica: número ("1990-2000"), nome próprio ("Rio-São Paulo"), palavra composta
    que o livro traz com hífen e os casos de _pede_hifen."""
    composto_antes = re.search(r"\w+(?:-\w+)*$", anterior[:-1]).group(0)
    composto_depois = _RE_PALAVRA.match(proximo).group(0)
    inicio = composto_antes.rsplit("-", 1)[-1]
    seguinte = composto_depois.split("-", 1)[0]
    # "pé-de-" + "moleque" e "pé-" + "de-moleque": a composta inteira ou só as partes vizinhas
    compostas = {f"{antes}-{depois}".lower() for antes in (composto_antes, inicio) for depois in (composto_depois, seguinte)}
    return (
        (inicio[-1].isdigit() and seguinte[0].isdigit())
        or (seguinte[0].isupper() and not inicio.isupper())
        or not compostas.isdisjoint(vocabulario)
        or _pede_hifen(inicio.lower(), seguinte.lower(), vocabulario)
    )


def _pede_hifen(inicio: str, seguinte: str, vocabulario: frozenset) -> bool:
    """Pronome ("dar-lhe"), dia da semana ("segunda-feira") e prefixo ("recém-nascido") sem a forma unida no livro."""
    if seguinte in _PRONOMES or (inicio in _DIAS_DA_SEMANA and seguinte in ("feira", "feiras")):
        return True
    if inicio + seguinte in vocabulario:
        return False
    return inicio in _PREFIXOS or (inicio in _PREFIXOS_OU_SILABAS and seguinte in vocabulario)


def _termina_com_pontuacao(texto: str) -> bool:
    return texto.rstrip().endswith(_PONTUACAO_FINAL)
