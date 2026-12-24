"""
utils.py - Utilitários gerais.
Adaptado para Android/Chaquopy: importa config_android em vez de config.
"""

import re
import os
import shutil
import math
import time
import collections
import statistics
import unicodedata
from typing import Optional

import config_android as _config
from config_android import CHUNK_LIMITE, IDIOMA_PATTERNS, logger, TEMP_DIR, TEXTO_PRONTO
from audio_cache import CACHE  # noqa: F401
from narration_normalizer import sanitize_text_noise


def garantir_temp_dir():
    os.makedirs(TEMP_DIR, exist_ok=True)


def formatar_duracao(segundos: float) -> str:
    if segundos < 60:
        return f"{int(segundos)}s"
    elif segundos < 3600:
        m, s = divmod(int(segundos), 60)
        return f"{m}min {s}s"
    else:
        h, resto = divmod(int(segundos), 3600)
        m, s = divmod(resto, 60)
        return f"{h}h {m}min {s}s"


_cache_texto: dict = {"mtime": -1.0, "texto": ""}

def ler_texto_pronto(max_chars: int = 0) -> str:
    try:
        mtime = os.path.getmtime(TEXTO_PRONTO)
    except OSError:
        return ""
    if mtime != _cache_texto["mtime"]:
        try:
            with open(TEXTO_PRONTO, "r", encoding="utf-8") as f:
                _cache_texto["texto"] = f.read()
            _cache_texto["mtime"] = mtime
        except OSError:
            return ""
    texto = _cache_texto["texto"]
    return texto[:max_chars] if max_chars > 0 else texto


# Faixas do percentual global da conversão (0–100). A síntese dos blocos ocupa 0–PCT_FIM_SINTESE;
# depois vêm junção, timbre, metadados e marcadores de capítulo, cada um com sua faixa.
# O 100 só é reportado no "Pronto!" (core_processor_android.processar).
PCT_FIM_SINTESE = 90
PCT_FIM_JUNCAO = 95
PCT_FIM_TIMBRE = 97
PCT_FIM_METADADOS = 98
PCT_FIM_CAPITULOS = 99


def fracao_sintese(pct: int) -> float:
    """Fração (0..1) da síntese dos blocos já feita, a partir do percentual global."""
    return max(0.0, min(1.0, pct / PCT_FIM_SINTESE))


def pct_sintese_global(pct_blocos: int) -> int:
    """Converte o percentual de blocos (0–100) para a faixa global da síntese (0–PCT_FIM_SINTESE)."""
    return pct_blocos * PCT_FIM_SINTESE // 100


def pct_nao_regride(novo: int, maior_ate_agora: int) -> int:
    """Percentual que não volta atrás: nunca menor que o maior já reportado nesta conversão."""
    return max(novo, maior_ate_agora)


# Primeira palavra da linha de progresso que o Kotlin lê (ProgressoDaConversao.PREFIXO).
PREFIXO_PROGRESSO = "@progresso"
# Primeira palavra da linha de etapa (ProgressoDaConversao.PREFIXO_ETAPA): etapa da conversão, traduzida no Android.
PREFIXO_ETAPA = "@etapa"
# Blocos concluídos com sucesso, de motor de rede, usados para decidir se a conexão está lenta.
JANELA_CONEXAO_LENTA = 5
# Mínimo de blocos na janela antes de dizer que a conexão está lenta (evita aviso por um bloco isolado).
MINIMO_AMOSTRAS_CONEXAO_LENTA = 3
# Limiar único de "bloco lento": usado pelo controle adaptativo (core_processor_android) e pelo aviso de
# conexão lenta. Um bloco normal de 2.500 caracteres leva 10 a 50 s no Edge; só passa de 60 s com rede congestionada.
LIMITE_BLOCO_LENTO_MS = 60_000
# Bloco concluído em menos de 1 s veio do cache de áudio ou da retomada: não mede rede nem ritmo.
LIMITE_BLOCO_CACHE_MS = 1_000


def bloco_veio_do_cache(duracao_ms: Optional[float]) -> bool:
    """True se o bloco foi resolvido sem síntese (cache ou retomada), pela duração medida."""
    return duracao_ms is not None and duracao_ms < LIMITE_BLOCO_CACHE_MS


def conexao_lenta(duracoes_ms, motor_de_rede: bool) -> bool:
    """Conexão lenta: só para motores de rede, quando a mediana dos últimos blocos ok chega a 60 s.
    `duracoes_ms` é a lista de duração (ms) dos blocos concluídos com sucesso, na ordem em que terminaram.
    Quem chama não deve incluir blocos do cache (ver bloco_veio_do_cache)."""
    if not motor_de_rede:
        return False
    ultimas = list(duracoes_ms)[-JANELA_CONEXAO_LENTA:]
    if len(ultimas) < MINIMO_AMOSTRAS_CONEXAO_LENTA:
        return False
    return statistics.median(ultimas) >= LIMITE_BLOCO_LENTO_MS


def linha_de_progresso(pct: int, eta_s: int = -1, falhas: int = 0, refazendo: int = 0,
                       rodada: int = 0, rodadas: int = 0, lenta: bool = False) -> str:
    """Linha "@progresso pct=... ". Campos zerados/falsos não aparecem. Com `refazendo` (rodada de
    retry), sai `refazendo=N rodada=r rodadas=R` no lugar de eta_s e falhas: o Kotlin mostra só a frase de
    refazer. `lenta=1` acrescenta o aviso de conexão lenta, em qualquer fase."""
    partes = [f"{PREFIXO_PROGRESSO} pct={pct}"]
    if refazendo > 0:
        partes += [f"refazendo={refazendo}", f"rodada={rodada}", f"rodadas={rodadas}"]
    else:
        partes.append(f"eta_s={eta_s}")
        if falhas:
            partes.append(f"falhas={falhas}")
    if lenta:
        partes.append("lenta=1")
    return " ".join(partes)


def linha_de_etapa(nome: str, **valores) -> str:
    """Linha "@etapa <nome> chave=valor ..." que o Kotlin traduz (TextoDeProgresso). Os valores não podem ter
    espaço: o Kotlin separa os campos por espaço. Não traz texto de tela, para sair no idioma do app."""
    return " ".join([PREFIXO_ETAPA, nome] + [f"{chave}={valor}" for chave, valor in valores.items()])


class ProgressTracker:
    def __init__(self, total: int, inicio: float, concluidos_iniciais: int = 0):
        self.total = total
        self.inicio = inicio
        # `concluidos` = blocos com áudio válido (inclui os da retomada).
        self.concluidos = concluidos_iniciais
        # Índices de blocos que falharam e ainda não tiveram sucesso.
        self.falhas: list = []
        self._ok_nesta_execucao: set = set()
        # Blocos reais (sintetizados nesta execução): só eles entram na taxa do ETA.
        self._reais = 0
        # Intervalos (s) entre sucessos reais consecutivos desta execução.
        self._janela: collections.deque = collections.deque(maxlen=10)
        self._ultimo_sucesso = inicio
        self._ultima_pct = -1
        self._ultima_atualizacao_ts = time.time()

    def registrar(self, idx: int, sucesso: bool, duracao_ms: Optional[float] = None) -> None:
        if not sucesso:
            if idx not in self._ok_nesta_execucao and idx not in self.falhas:
                self.falhas.append(idx)
            return
        if idx in self._ok_nesta_execucao:
            return
        self._ok_nesta_execucao.add(idx)
        if idx in self.falhas:
            self.falhas.remove(idx)
        self.concluidos += 1
        # Bloco do cache não altera o ritmo: avança o percentual, mas fica fora da janela e da taxa.
        if bloco_veio_do_cache(duracao_ms):
            return
        agora = time.time()
        self._janela.append(max(0.0, agora - self._ultimo_sucesso))
        self._ultimo_sucesso = agora
        self._reais += 1

    def pct(self) -> int:
        return math.floor(self.concluidos * 100 / self.total) if self.total else 0

    def deve_atualizar(self) -> bool:
        # Motores locais (Supertonic) processam poucos chunks grandes e lentos: esperar
        # 5% de progresso pode deixar a UI parada por minutos mesmo com síntese em andamento.
        # Por isso força uma atualização a cada chunk concluído (não só a cada 5%) sempre que
        # mais de 8s tiverem se passado desde a última mensagem exibida.
        p = self.pct()
        agora = time.time()
        deve = (
            p - self._ultima_pct >= 5
            or self.concluidos == self.total
            or agora - self._ultima_atualizacao_ts >= 8
        )
        if deve:
            self._ultima_atualizacao_ts = agora
        return deve

    def _eta_segundos(self) -> Optional[int]:
        """Segundos até o fim, ou None enquanto nenhum bloco real (sintetizado) terminou nesta execução."""
        restantes = self.total - self.concluidos
        if restantes <= 0:
            return 0
        # Base só com blocos reais desta execução: retomada e cache não entram na taxa.
        if self._reais <= 0:
            return None
        decorrido = time.time() - self.inicio
        taxa = decorrido / self._reais  # segundos por bloco real, média da execução
        if len(self._janela) >= 3:
            taxa_janela = sum(self._janela) / len(self._janela)
            # Janela cheia (10 blocos): dá mais peso ao ritmo recente para recuperar rápido de picos iniciais.
            peso_janela = 0.7 if len(self._janela) == self._janela.maxlen else 0.5
            taxa = (1.0 - peso_janela) * taxa + peso_janela * taxa_janela
        # Mínimo de 1s: nunca mostrar "0s" enquanto restam blocos.
        return int(max(1.0, taxa * restantes))

    def _eta(self) -> str:
        segundos = self._eta_segundos()
        return "calculando..." if segundos is None else formatar_duracao(segundos)

    def mensagem_simples(self, pct: Optional[int] = None, lenta: bool = False) -> str:
        """Linha de progresso para o Android: "@progresso pct=18 eta_s=168". `eta_s=-1` enquanto não há
        estimativa; ` falhas=N` só se houver blocos falhando; ` lenta=1` com conexão lenta. Não traz texto
        de tela: o Kotlin monta a frase no idioma do app (TextoDeProgresso). `pct` é o percentual já na
        faixa global da conversão (ver pct_sintese_global); sem ele, usa o percentual dos blocos."""
        self._ultima_pct = self.pct()
        p = self.pct() if pct is None else pct
        eta = self._eta_segundos()
        return linha_de_progresso(
            p, eta_s=-1 if eta is None else eta, falhas=len(self.falhas), lenta=lenta,
        )


def contar_estatisticas(texto: str) -> dict:
    palavras = texto.split()
    frases = re.split(r"[.!?]+", texto)
    paragrafos = [p for p in texto.split("\n\n") if p.strip()]
    return {
        "caracteres": len(texto),
        "palavras": len(palavras),
        "frases": len([f for f in frases if f.strip()]),
        "paragrafos": len(paragrafos),
    }


_TITULOS_SECAO_NOTAS = frozenset({
    "notas", "notas de rodapé", "notas do autor", "notas finais",
    "referências", "referências bibliográficas", "referencias", "referencias bibliograficas",
    "bibliografia", "notes", "endnotes", "references",
})
_RE_ITEM_NUMERADO = re.compile(r"\s*\d+\.")
_MIN_ITENS_SECAO_NOTAS = 10
_FRACAO_FINAL_SECAO_NOTAS = 0.7


def remover_secao_notas_final(texto: str) -> str:
    """Corta a seção de notas/referências do fim do livro (ex.: "Notas" seguido de 10+ itens
    numerados). Só age se o último título de notas estiver nos últimos 30% do texto; caso
    contrário devolve o texto intacto."""
    if not texto:
        return texto
    linhas = texto.splitlines(keepends=True)
    posicoes = []
    pos = 0
    for linha in linhas:
        posicoes.append(pos)
        pos += len(linha)

    idx_titulo = None
    for i in range(len(linhas) - 1, -1, -1):
        if linhas[i].strip().lower() in _TITULOS_SECAO_NOTAS:
            idx_titulo = i
            break
    if idx_titulo is None:
        return texto
    if posicoes[idx_titulo] < len(texto) * _FRACAO_FINAL_SECAO_NOTAS:
        return texto

    itens = sum(1 for linha in linhas[idx_titulo + 1:] if _RE_ITEM_NUMERADO.match(linha))
    if itens < _MIN_ITENS_SECAO_NOTAS:
        return texto
    return texto[:posicoes[idx_titulo]].rstrip()


def limpar_texto_avancado(texto: str) -> str:
    texto = sanitize_text_noise(texto)
    texto = re.sub(r"\n{3,}", "\n\n", texto)
    texto = re.sub(r" {2,}", " ", texto)
    texto = re.sub(r"\n\s*\d{1,3}\s*\n", "\n", texto)
    texto = re.sub(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]", "", texto)
    return texto.strip()


_TROCAS_TIPOGRAFICAS_TTS = {
    "“": '"', "”": '"', "„": '"', "«": '"', "»": '"',
    "‘": "'", "’": "'", "‚": "'",
    "‒": "-", "–": "-", "—": "-", "−": "-",
}


def sanitizar_trecho_para_tts(texto: str) -> str:
    """Versão do trecho pensada para a última tentativa de um bloco que falhou no motor de voz.

    Normaliza NFKC, troca aspas/travessões tipográficos por equivalentes simples, remove controle,
    zero-width, emoji e símbolos (fora letras, dígitos, marcas e pontuação), e colapsa espaços.
    Acentos e pontuação de frase são preservados. Se o original tinha letras ou dígitos, nunca
    devolve vazio (nesse caso devolve o original).
    """
    original = texto or ""
    normalizado = unicodedata.normalize("NFKC", original)
    # Travessão colado entre palavras ("ela—e saiu") é pausa: sem espaços viraria a palavra "ela-e".
    normalizado = re.sub(r"(?<=\w)—(?=\w)", " - ", normalizado)
    for origem, destino in _TROCAS_TIPOGRAFICAS_TTS.items():
        normalizado = normalizado.replace(origem, destino)
    partes = []
    for ch in normalizado:
        if ch.isspace():
            partes.append(" ")
            continue
        # Variation selectors (U+FE00..U+FE0F) são categoria Mn mas são só modificadores de emoji.
        if 0xFE00 <= ord(ch) <= 0xFE0F:
            continue
        categoria = unicodedata.category(ch)
        if categoria[0] in ("L", "N", "P") or categoria in ("Mn", "Mc", "Sc") or ch in "+=<>":
            partes.append(ch)
    resultado = re.sub(r" {2,}", " ", "".join(partes)).strip()
    if not resultado and any(c.isalnum() for c in original):
        return original
    return resultado


_RE_SANEAR_URL = re.compile(r"https?://|\bwww\.", re.IGNORECASE)
_RE_SANEAR_EMAIL = re.compile(r"[\w.+-]+@[\w-]+\.[\w.-]+")
_RE_SANEAR_PROCESSO = re.compile(r"\b\d{7}-\d{2}\.\d{4}\.\d\.\d{2}\.\d{4}\b")
_RE_SANEAR_DIGITOS = re.compile(r"\d{9,}")
_RE_SANEAR_SIMBOLOS = re.compile(r"[^\w\s]{4,}")
_RE_SANEAR_DISPONIVEL = re.compile(r"disponível em:", re.IGNORECASE)


def precisa_sanear(texto: str) -> bool:
    """True se o bloco traz algo que costuma travar o motor de voz (URL, e-mail, número de processo,
    sequência longa de dígitos ou de símbolos, ou 'Disponível em:'). Esses blocos recebem
    sanitizar_trecho_para_tts já na 1ª tentativa, em vez de só na última."""
    if not texto:
        return False
    return any(
        padrao.search(texto) is not None
        for padrao in (
            _RE_SANEAR_URL, _RE_SANEAR_EMAIL, _RE_SANEAR_PROCESSO,
            _RE_SANEAR_DIGITOS, _RE_SANEAR_SIMBOLOS, _RE_SANEAR_DISPONIVEL,
        )
    )


_PALAVRAS_CHAVE_CAP = [
    r"prólogo", r"prolog", r"epílogo", r"epilog",
    r"introdução", r"introducao", r"prefácio", r"prefacio",
    r"conclusão", r"conclusao", r"agradecimentos",
    r"prologue", r"epilogue", r"preface", r"foreword", r"afterword", r"introduction",
    r"parte\s+(?:\d+|[IVXLCDMivxlcdm]+)", r"part\s+(?:\d+|[IVXLCDMivxlcdm]+)",
    r"capítulo\s+(?:\d+|[IVXLCDMivxlcdm]+)", r"capitulo\s+(?:\d+|[IVXLCDMivxlcdm]+)",
    r"chapter\s+(?:\d+|[IVXLCDMivxlcdm]+)",
]

_REGEX_GRUPO_A = re.compile(
    r"^\s*(?:#{1,6}\s*)?(?:" + "|".join(_PALAVRAS_CHAVE_CAP) + r")(?:\s*[:.\-\u2013\u2014]?\s*[^.]{0,80})?\s*$",
    re.IGNORECASE | re.UNICODE,
)
_REGEX_GRUPO_B = re.compile(r"^\s*\d{1,3}\s*$")
_REGEX_VAZIO   = re.compile(r"^\s*$")


def _e_titulo_capitulo(linha: str) -> bool:
    if _REGEX_VAZIO.match(linha):
        return False
    return bool(_REGEX_GRUPO_A.match(linha) or _REGEX_GRUPO_B.match(linha))


def dividir_em_capitulos(texto: str) -> list:
    linhas = texto.splitlines()
    secoes = []
    buffer = []
    for linha in linhas:
        if _e_titulo_capitulo(linha):
            if buffer and any(l.strip() for l in buffer):
                secoes.append("\n".join(buffer))
            buffer = [linha]
        else:
            buffer.append(linha)
    if buffer and any(l.strip() for l in buffer):
        secoes.append("\n".join(buffer))
    validas = [s.strip() for s in secoes if len(s.strip()) > 100]
    return validas if len(validas) > 1 else [texto]


def aplicar_intervalo(texto: str, intervalo: dict) -> str:
    if not intervalo:
        return texto
    tipo = intervalo.get("tipo")
    if tipo == "palavras":
        palavras = texto.split()
        n = min(max(1, intervalo.get("n", len(palavras))), len(palavras))
        return " ".join(palavras[:n])
    elif tipo == "capitulos":
        caps = dividir_em_capitulos(texto)
        inicio = max(0, intervalo.get("inicio", 1) - 1)
        fim    = min(len(caps), intervalo.get("fim", len(caps)))
        return "\n\n".join(caps[inicio:fim]) if inicio < fim else ""
    return texto


def _cortar_frase_longa(frase: str, limite: int) -> list:
    """Parte uma frase maior que `limite` no último espaço antes do limite, para não partir palavras.
    Só corta à força quando uma palavra sozinha já passa do limite."""
    pedacos = []
    if limite <= 0:
        raise ValueError("O limite de caracteres deve ser positivo.")
    # Mantenha um cursor. Copiar todo o sufixo a cada corte custa caro em capítulos sem pontuação.
    inicio = 0
    n = len(frase)
    while n - inicio > limite:
        fim = inicio + limite
        corte = next((i for i in range(fim, inicio, -1) if frase[i].isspace()), fim)
        pedaco = frase[inicio:corte].rstrip()
        if pedaco:
            pedacos.append(pedaco)
        inicio = corte
        while inicio < n and frase[inicio].isspace():
            inicio += 1
    if inicio < n:
        pedacos.append(frase[inicio:])
    return pedacos


def dividir_em_sentencas(texto: str, limite: int = CHUNK_LIMITE) -> list:
    sentencas = re.split(r"(?<=[.!?])\s+", texto)
    blocos = []
    bloco_atual = ""
    for sentenca in sentencas:
        if len(bloco_atual) + len(sentenca) + 1 <= limite:
            bloco_atual += (" " if bloco_atual else "") + sentenca
        else:
            if bloco_atual:
                blocos.append(bloco_atual)
            if len(sentenca) > limite:
                blocos.extend(_cortar_frase_longa(sentenca, limite))
                bloco_atual = ""
            else:
                bloco_atual = sentenca
    if bloco_atual:
        blocos.append(bloco_atual)
    return blocos


def detectar_idioma(texto: str) -> dict | None:
    return _detectar_no_intervalo(texto, 0, len(texto))


def _detectar_no_intervalo(texto: str, inicio: int, fim: int) -> dict | None:
    # As três amostras são pequenas mesmo quando o intervalo é metade de um livro.
    meio = (inicio + fim) // 2
    _amostra = (texto[inicio:min(inicio + 2000, fim)] + texto[meio:min(meio + 1000, fim)]
                + texto[max(inicio, fim - 1000):fim])
    palavras = re.findall(r'\b[a-záàâãéèêíïóôõöúùüçñ]+\b', _amostra.lower())
    if len(palavras) < 10:
        return None
    scores = {}
    for idioma, data in IDIOMA_PATTERNS.items():
        matches = sum(1 for p in palavras if p in data["words"])
        scores[idioma] = matches
    total_matches = sum(scores.values())
    if total_matches < 3:
        return None
    melhor = max(scores, key=scores.get)
    confianca = int((scores[melhor] / total_matches) * 100) if total_matches > 0 else 0
    if confianca < 30:
        return None
    data = IDIOMA_PATTERNS[melhor]
    return {"idioma": melhor, "voice": data["voice"], "name": data["name"],
            "label": data["label"], "confianca": confianca}


def idioma_do_texto(texto: str) -> str | None:
    """Idioma do livro ("pt", "en" ou "es") pelo miolo do texto. Começo e fim costumam ser cabeçalho e
    licença em inglês (Project Gutenberg), então o miolo vem antes; sem resultado nele, ou em texto curto
    (amostra de voz), vale o texto todo."""
    n = len(texto)
    resultado = _detectar_no_intervalo(texto, n // 4, 3 * n // 4) if n >= 2000 else None
    resultado = resultado or detectar_idioma(texto)
    return resultado["idioma"] if resultado else None


def remover_ruido_pdf_paginas(paginas: list[str]) -> list[str]:
    """Remove cabeçalho, rodapé, número de página e contato de cada página (ver pdf_extract)."""
    import pdf_extract
    return pdf_extract.remover_ruido_paginas(paginas)


def corrigir_texto_pdf(texto: str) -> str:
    """Parágrafos de um texto de PDF, separados por linha em branco (ver pdf_extract)."""
    import pdf_extract
    return "\n\n".join(pdf_extract.paragrafos_de_texto(texto))



def _processar_mobi_para_texto(caminho: str) -> str:
    """Desempacota um .mobi e devolve texto limpo, reaproveitando os
    extratores de EPUB/PDF já existentes (a grande maioria dos .mobi modernos
    vira um .epub de verdade ao desempacotar)."""
    import mobi_extract
    kind, path, tempdir = mobi_extract.desempacotar(caminho)
    try:
        if kind == "epub":
            return extrair_texto_limpo(path, ".epub")
        if kind == "pdf":
            return extrair_texto_limpo(path, ".pdf")
        from bs4 import BeautifulSoup
        # kind == "html": Mobipocket antigo (KF7 puro), sem equivalente EPUB
        with open(path, "r", encoding="utf-8", errors="ignore") as f:
            soup = BeautifulSoup(f.read(), "html.parser")
        for tag in soup(["script", "style", "title"]):
            tag.decompose()
        return _texto_de_capitulo_xhtml(soup).strip()
    finally:
        shutil.rmtree(tempdir, ignore_errors=True)


MENSAGEM_PDF_ESCANEADO = (
    "vazio: O PDF parece ser escaneado (só imagens); sem texto não dá para ler/converter"
)


def erro_pdf_legivel(e: Exception) -> str:
    """Mensagem em português para falha ao abrir/ler um PDF. O prefixo ("senha:", "invalido:")
    é o que o Kotlin usa para escolher a mensagem exibida ao usuário."""
    if isinstance(e, FileNotFoundError):
        return "invalido: arquivo PDF não encontrado"
    nome = type(e).__name__.lower()
    texto = str(e).lower()
    if "decrypt" in nome or "encrypt" in nome or "password" in nome or "password" in texto:
        return "senha: PDF protegido por senha; remova a proteção antes de abrir"
    return f"invalido: PDF corrompido ou ilegível ({e})"


def decodificar_texto_bruto(dados: bytes) -> str:
    """Decodifica o conteúdo de um .txt/.md sem assumir UTF-8.

    Ordem: BOM UTF-16 → BOM UTF-8 (removido) → UTF-16 sem BOM (detectado por bytes nulos) →
    UTF-8 → cp1252 → latin-1 (cp1252 não tem todos os bytes; latin-1 nunca falha). Arquivos
    antigos de usuário costumam vir em cp1252/ANSI ou UTF-16; ler como UTF-8 com
    errors="ignore" apagava os acentos silenciosamente.
    """
    if dados[:2] in (b"\xff\xfe", b"\xfe\xff"):
        return dados.decode("utf-16", errors="replace")
    if dados.startswith(b"\xef\xbb\xbf"):
        return dados[3:].decode("utf-8", errors="replace")
    amostra = dados[:1000]
    if b"\x00" in amostra:
        # UTF-16 sem BOM: o byte nulo cai na posição par (BE) ou ímpar (LE) da amostra.
        if amostra[0::2].count(0) > amostra[1::2].count(0):
            return dados.decode("utf-16-be", errors="replace")
        return dados.decode("utf-16-le", errors="replace")
    try:
        return dados.decode("utf-8")
    except UnicodeDecodeError:
        pass
    try:
        return dados.decode("cp1252")
    except UnicodeDecodeError:
        return dados.decode("latin-1")


def _ler_texto_com_encoding(caminho: str) -> str:
    """Lê .txt/.md detectando o encoding real (ver decodificar_texto_bruto). Quebras CRLF/CR
    viram LF para a narração não carregar \r."""
    with open(caminho, "rb") as f:
        texto = decodificar_texto_bruto(f.read())
    return texto.replace("\r\n", "\n").replace("\r", "\n")


def _caminho_zip_do_item(nomes_zip: set, nome_relativo: str):
    """Caminho completo, dentro do zip, de um item do ebooklib (que guarda o nome relativo ao
    OPF). Entre candidatos com a mesma cauda, vale o mais raso (mais perto da raiz do zip)."""
    candidatos = [n for n in nomes_zip if n == nome_relativo or n.endswith("/" + nome_relativo)]
    return min(candidatos, key=len) if candidatos else None


# Fronteiras de bloco do XHTML: só nelas o texto do capítulo quebra linha. Tags inline (span, i,
# em, a...) ficam dentro da linha, para uma frase com itálico não virar várias linhas na narração.
_TAGS_DE_BLOCO_EPUB = (
    "p", "div", "section", "article", "aside", "header", "footer", "blockquote", "pre",
    "h1", "h2", "h3", "h4", "h5", "h6", "li", "ul", "ol", "dl", "dt", "dd", "table", "tr",
    "td", "th", "caption", "figure", "figcaption", "hr", "body", "center", "main", "nav",
    "address", "dir", "menu", "details", "summary", "fieldset", "legend", "form",
)
_RE_ESPACOS_DO_FONTE = re.compile(r"[ \t\r\n\f\v]+")


def pedacos_de_texto(raiz, tags_fora=(), troca_de_tag=None) -> list:
    """Texto visível em pedaços, com "\n" nas fronteiras de bloco, numa passada só, sem recursão e sem mexer na
    árvore: inserir as quebras nela custa o quadrado do número de parágrafos e um capítulo gigante levava minutos.
    `troca_de_tag` (nome da tag -> função) escreve o texto da tag no lugar do conteúdo dela."""
    from bs4 import CData, NavigableString

    troca_de_tag = troca_de_tag or {}
    pedacos = []
    pilha = [(filho, False) for filho in reversed(raiz.contents)]
    while pilha:
        no, em_pre = pilha.pop()
        if no is None:  # fim de um bloco
            pedacos.append("\n")
        elif isinstance(no, NavigableString):
            # Só texto comum e CDATA: comentários, scripts e estilos têm outra classe.
            if type(no) in (NavigableString, CData):
                # Em <pre> a quebra do fonte é quebra de linha de verdade (verso, código).
                pedacos.append(str(no) if em_pre else _RE_ESPACOS_DO_FONTE.sub(" ", no))
        elif no.name in troca_de_tag:
            pedacos.append(troca_de_tag[no.name](no))
        elif no.name == "br":
            pedacos.append("\n")
        elif no.name not in tags_fora:
            if no.name in _TAGS_DE_BLOCO_EPUB:
                pedacos.append("\n")
                pilha.append((None, False))
            pilha.extend((filho, em_pre or no.name == "pre") for filho in reversed(no.contents))
    return pedacos


def _texto_de_capitulo_xhtml(soup) -> str:
    """Texto de um capítulo, uma linha por bloco. Espaços e quebras do XHTML fonte viram um espaço
    (não quebram linha); <br> e fronteiras de bloco quebram. Dentro do bloco não se insere espaço
    nenhum: "<span>N</span>o" continua "No"."""
    linhas = []
    for linha in "".join(pedacos_de_texto(soup)).split("\n"):
        linha = re.sub(r"[ \t]{2,}", " ", linha).strip()
        if linha:
            linhas.append(linha)
    return "\n".join(linhas)


def _textos_epub_com_ebooklib(caminho: str) -> list:
    """Texto de cada capítulo (ordem da spine) pelo ebooklib. Um item que falha é pulado."""
    import zipfile

    import ebooklib
    from ebooklib import epub
    from bs4 import BeautifulSoup
    from audiobook_android import ArquivoSuspeitoError, _LeitorZipSeguro, verificar_epub_antes_do_ebooklib

    nomes_estruturais = [
        "cover", "toc", "nav", "copyright", "credito", "titlepage",
        "colophon", "imprint", "sobre_", "about",
    ]
    termos_heading_estrutural = [
        "créditos", "creditos", "sumário", "sumario", "copyright",
        "todos os direitos", "isbn",
    ]
    textos = []
    # O ebooklib lê tudo para a memória e analisa o XML sem teto: só abre EPUB que passou inteiro pelo
    # leitor seguro. Recusado aqui, a conversão cai no extrator do leitor, que pula as entradas recusadas.
    verificar_epub_antes_do_ebooklib(caminho)
    book = epub.read_epub(caminho)
    id_map = {item.id: item for item in book.get_items_of_type(ebooklib.ITEM_DOCUMENT)}
    itens_ordenados = []
    for item_id, _ in book.spine:
        item = id_map.get(item_id)
        if item:
            itens_ordenados.append(item)
    if not itens_ordenados:
        itens_ordenados = list(book.get_items_of_type(ebooklib.ITEM_DOCUMENT))
    with zipfile.ZipFile(caminho) as zf:
        nomes_zip = set(zf.namelist())
        leitor = _LeitorZipSeguro(zf)
        for item in itens_ordenados:
            try:
                nome = item.get_name().lower().split("/")[-1]
                if any(nome.startswith(e) for e in nomes_estruturais):
                    continue
                # Bytes originais do zip (pelo mesmo leitor seguro do app: teto de tamanho e
                # recusa de DTD/entidades). O ebooklib regrava o XHTML com declaração UTF-8 e
                # mantém bytes latin-1/cp1252, o que faz o bs4 adivinhar a codificação errada.
                caminho_zip = _caminho_zip_do_item(nomes_zip, item.file_name)
                bruto = leitor.ler(caminho_zip) if caminho_zip else item.get_content()
                soup = BeautifulSoup(bruto, "html.parser")
                for tag in soup(["script", "style", "title"]):
                    tag.decompose()
                conteudo = _texto_de_capitulo_xhtml(soup).strip()
                if not conteudo:
                    continue  # capa só com imagem ou página vazia; capítulo curto ("Fim.") fica
                primeira_linha = conteudo.splitlines()[0].strip().lower()
                if len(conteudo) < 2000 and any(t in primeira_linha for t in termos_heading_estrutural):
                    continue
                textos.append(conteudo)
            except ArquivoSuspeitoError:
                # Recusado por segurança: não pode cair no except genérico e virar texto.
                # Relançado para a conversão cair no extrator do leitor, que também o recusa.
                raise
            except Exception as e:
                logger.warning(f"Item do EPUB pulado ({item.get_name()}): {e}")
    return textos


def _textos_epub_para_conversao(caminho: str) -> list:
    """Texto do EPUB para conversão. Usa o ebooklib; se ele falhar ou render vazio, cai no
    extrator do leitor (audiobook_android), que tolera EPUB sem container/OPF/spine válidos."""
    textos = []
    try:
        textos = _textos_epub_com_ebooklib(caminho)
    except Exception as e:
        logger.warning(f"ebooklib não abriu o EPUB ({e}); usando o extrator do leitor")
    if textos:
        return textos

    import audiobook_android

    r = audiobook_android._extrair_epub(caminho)
    if r.get("ok"):
        return ["\n\n".join(p["texto"] for p in r["paragrafos"])]
    if r.get("erro") == "vazio":
        return []
    raise ValueError(r.get("erro") or "invalido: EPUB sem texto legível")


def _guardar_estrutura(destino, construir):
    """As marcas do audiobook são opcionais. Uma falha nelas não pode interromper a narração."""
    if destino is not None:
        try:
            destino.update(construir())
        except Exception as e:
            logger.warning(f"Capítulos indisponíveis; o áudio sai sem marcas ({e}).")


def _textos_pdf_para_conversao(caminho: str, estrutura=None) -> list:
    """Texto do PDF para conversão: pypdf; sem texto, o extrator do leitor (pdfminer, se
    disponível); sem nada, erro de PDF escaneado."""
    try:
        import pdf_extract
        from pypdf import PdfReader

        reader = PdfReader(caminho)
        paragrafos = pdf_extract.paragrafos_do_pdf(pdf_extract.texto_das_paginas(reader.pages))
    except Exception as e:
        raise ValueError(erro_pdf_legivel(e)) from e
    # Parágrafos já saem sem cabeçalho/rodapé, com as quebras de página juntadas e sem página só de números.
    import audiobook_android

    if paragrafos:
        _guardar_estrutura(estrutura, lambda: audiobook_android._capitulos_pdf(
            paragrafos, audiobook_android._sumario_pdf(reader, len(reader.pages))
        ))
        return ["\n\n".join(p["texto"] for p in paragrafos)]

    r = audiobook_android._extrair_pdf(caminho)
    if r.get("ok"):
        if estrutura is not None:
            estrutura.update(r)
        return ["\n\n".join(p["texto"] for p in r["paragrafos"])]
    raise ValueError(MENSAGEM_PDF_ESCANEADO)


def extrair_texto_limpo(caminho: str, ext: str, *, estrutura=None) -> str:
    """Quando pedida, obtém também a estrutura do leitor sem abrir e extrair o mesmo arquivo duas vezes."""
    texto_final = []
    try:
        if ext == ".epub":
            texto_final.extend(_textos_epub_para_conversao(caminho))
        elif ext == ".pdf":
            texto_final.extend(_textos_pdf_para_conversao(caminho, estrutura))
        elif ext in [".txt", ".md"]:
            texto_final.append(_ler_texto_com_encoding(caminho))
        elif ext == ".docx":
            import audiobook_android

            # Mesmo leitor do app: inclui tabelas, listas, caixas de texto e hyperlinks.
            paragrafos = audiobook_android._paragrafos_docx(caminho)
            _guardar_estrutura(estrutura, lambda: audiobook_android._estrutura_docx(paragrafos))
            texto_final.append("\n\n".join(texto for texto, _ in paragrafos))
        elif ext == ".doc":
            import doc_extract
            texto_final.append(doc_extract.extrair_texto_doc(caminho))
        elif ext in [".mobi", ".azw3"]:
            texto_final.append(_processar_mobi_para_texto(caminho))
        elif ext in (".fb2", ".html", ".htm", ".xhtml"):
            import audiobook_android
            if ext == ".fb2":
                from fb2_extract import extrair_blocos
            else:
                from html_extract import extrair_blocos
            blocos = extrair_blocos(caminho)
            _guardar_estrutura(estrutura, lambda: audiobook_android._estrutura_dos_blocos(blocos))
            texto_final.extend(texto for texto, _ in blocos)
    except Exception as e:
        logger.error(f"Erro na extração ({ext}): {e}")
        raise

    raw_texto = "\n\n".join(texto_final)
    return limpar_texto_avancado(raw_texto)
