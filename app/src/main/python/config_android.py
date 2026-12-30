"""
config_android.py - Configurações adaptadas para Chaquopy/Android.

Diferenças em relação ao config.py original (VPS/Telegram):
  - Sem dotenv / .env / BOT_TOKEN / MEU_ID
  - Sem Telegram, sem asyncio.Semaphore global (inicializado sob demanda)
  - Sem logging para arquivo (usa apenas logcat via StreamHandler)
  - Paths resolvidos dinamicamente a partir de FILES_DIR passado pelo Kotlin
  - Chaves Gemini e configurações vêm de SharedPreferences via set_prefs()
  - SharedBotState mantido para compatibilidade com tts.py / core_processor_android.py
"""

import asyncio
import collections
import json
import logging
import os
import random
import tempfile
import threading
import time
import weakref
from pathlib import Path
from typing import Optional

# ── Dirs dinâmicos - preenchidos pelo Kotlin antes de qualquer chamada ─────────
# Kotlin chama: config_android.init(files_dir, cache_dir)
FILES_DIR: str = ""    # context.filesDir.absolutePath
CACHE_DIR: str = ""    # context.cacheDir.absolutePath

def init(files_dir: str, cache_dir: str):
    """Chamado pelo Kotlin via Chaquopy logo na inicialização."""
    global FILES_DIR, CACHE_DIR, TEMP_DIR, CONFIG_FILE, HISTORICO_FILE, TEXTO_PRONTO, BASE_DIR
    global SEMAFORO_TTS
    FILES_DIR  = files_dir
    CACHE_DIR  = cache_dir
    BASE_DIR   = Path(files_dir)
    TEMP_DIR   = str(BASE_DIR / "temp")
    CONFIG_FILE    = str(BASE_DIR / "config.json")
    HISTORICO_FILE = str(BASE_DIR / "historico.json")
    TEXTO_PRONTO   = str(BASE_DIR / "texto_pronto.txt")
    os.makedirs(TEMP_DIR, exist_ok=True)
    # tempfile.gettempdir() por padrão cai em /tmp, que não existe no sandbox do
    # Android — aponta explicitamente para um dir gravável do app antes que
    # qualquer lib de terceiros (ex.: o pacote `mobi`, usado na extração de
    # .mobi) chame tempfile.mkdtemp() por conta própria.
    tempfile.tempdir = str(BASE_DIR / "py_tmp")
    os.makedirs(tempfile.tempdir, exist_ok=True)
    SEMAFORO_TTS = None  # Resetar para o novo event loop
    with _PRIMITIVAS_LOCK:
        _SEMAFOROS_POR_LOOP.clear()
        _RATE_LOCKS_POR_LOOP.clear()
    _reconfigure_cache()

# Valores default (substituídos após init())
BASE_DIR        = Path(".")
TEMP_DIR        = "temp"
CONFIG_FILE     = "config.json"
HISTORICO_FILE  = "historico.json"
TEXTO_PRONTO    = "texto_pronto.txt"

# ── Chaves Gemini - injetadas pelo Kotlin via set_gemini_keys() ───────────────
GEMINI_API_KEYS: list[str] = []
# 3.8 primeiro: fala mais natural e aceita instrução de estilo (gemini_tts.py). Os 2.5 ficam de reserva
# para quem só tem acesso a eles; um modelo que recuse o pedido passa a vez ao próximo da lista.
MODELOS_GEMINI = [
    "gemini-3.8-flash-tts",
    "gemini-3.8-flash-lite-tts",
    "gemini-2.5-flash-preview-tts",
    "gemini-2.5-pro-preview-tts",
]
MODELO_GEMINI = MODELOS_GEMINI[0]  # compat: primeiro modelo da lista
MOTOR_TTS_PADRAO    = "edge"

# ── Chaves OpenRouter - injetadas pelo Kotlin via set_openrouter_keys() ───────
OPENROUTER_API_KEYS: list[str] = []

def set_gemini_keys(keys_csv: str):
    """Kotlin passa as chaves Gemini salvas no armazenamento local do app."""
    global GEMINI_API_KEYS
    GEMINI_API_KEYS = [k.strip() for k in keys_csv.split(",") if k.strip()]

def set_openrouter_keys(keys_csv: str):
    """Kotlin passa as chaves OpenRouter salvas no armazenamento local do app."""
    global OPENROUTER_API_KEYS
    OPENROUTER_API_KEYS = [k.strip() for k in keys_csv.split(",") if k.strip()]

def set_motor(motor: str):
    global MOTOR_TTS_PADRAO, SEMAFORO_TTS
    MOTOR_TTS_PADRAO = motor
    SEMAFORO_TTS = None

# ── Limites de processamento ──────────────────────────────────────────────────
# Edge TTS: sem limites oficiais. 8 workers + espaçamento menor (ver wait_for_tts_slot)
# acelera a geração; se aparecerem erros 429, reduzir TTS_WORKERS ou aumentar o min_interval.
TTS_WORKERS       = 8    # Edge TTS
TTS_WORKERS_TETO  = 10   # Edge: teto do ajuste dinâmico (LimiteAdaptativo) e do semáforo interno
CHUNK_LIMITE      = 2500 # chars por chunk (Edge/Gemini/OpenRouter — motores de rede)

# Supertonic (motor "onnx"), Pocket e vozes do sistema Android ("android") rodam localmente,
# 1 chunk por vez (get_tts_workers() já retorna 1 para eles). Cada chamada ao motor Kotlin
# (OnnxSynthBridge/AndroidSynthBridge) processa um chunk inteiro de forma síncrona e só depois
# devolve o controle para o Python — ou seja, o progresso da UI só avança quando um chunk
# INTEIRO termina. Com CHUNK_LIMITE=2500 (o mesmo do Edge), cada chunk podia levar minutos de
# inferência de CPU antes do primeiro retorno de progresso, dando a impressão de que nada
# estava acontecendo. Um chunk bem menor aqui não muda o tempo total de síntese (o motor
# Kotlin recorta internamente em pedaços ainda menores), mas faz a barra de progresso e o
# checkpoint de retomada avançarem em passos que o usuário realmente vê.
ONNX_CHUNK_LIMITE = 400  # chars por chunk (Supertonic/Android — motores locais)
POCKET_CHUNK_LIMITE = 400  # Pocket usa pacotes menores e serializa a inferência por memória.

# Gemini TTS free tier: 10 RPM, 250 RPD (por projeto).
# Com 1 worker sequencial e ~4s por req = ~15 req/min máx.
# Mantemos em 1 para ser conservador e não desperdiçar RPD.
GEMINI_TTS_WORKERS = 1

# OpenRouter TTS: depende do provedor (OpenAI ~50 req/min, ElevenLabs varia)
# Conservador: 2 workers, espaçamento de 1s entre requisições.
OPENROUTER_TTS_WORKERS = 2
OPENROUTER_CHUNK_LIMITE = 2500

# ElevenLabs (API oficial, chave própria do usuário): planos gratuitos/básicos têm poucos
# slots de requisição concorrente — mesmo conservadorismo do OpenRouter (que também
# encaminha pra ElevenLabs por baixo).
ELEVENLABS_TTS_WORKERS = 1  # a ponte Kotlin roda em thread; 2 workers viraria requisições simultâneas (limite de planos grátis)
ELEVENLABS_CHUNK_LIMITE = 2500

# Motor compatível com OpenAI (/v1/audio/speech): OpenAI oficial ou servidor na rede local.
OPENAI_TTS_WORKERS = 2
OPENAI_CHUNK_LIMITE = 2000

# Azure Speech (BYOK): plano gratuito F0 aceita ~20 req/min; 3 workers mantém boa vazão sem 429.
AZURE_TTS_WORKERS = 3
AZURE_CHUNK_LIMITE = 2500

# Chunk menor para Gemini: respostas mais rápidas, menos chance de timeout.
# O modelo suporta até 8.192 tokens de input (~32k chars), mas chunks menores
# evitam latencia excessiva e tornam o backoff exponencial mais seguro.
GEMINI_CHUNK_LIMITE = 1500  # ~375 palavras por chunk

def get_tts_workers(motor: Optional[str] = None) -> int:
    """Retorna o número certo de workers para [motor] (por padrão, o motor da configuração)."""
    motor = motor or CONFIG.get("motor_tts", MOTOR_TTS_PADRAO)
    if motor == "gemini":
        return GEMINI_TTS_WORKERS
    elif motor == "openrouter":
        return OPENROUTER_TTS_WORKERS
    elif motor == "elevenlabs":
        return ELEVENLABS_TTS_WORKERS
    elif motor == "openai":
        return OPENAI_TTS_WORKERS
    elif motor == "azure":
        return AZURE_TTS_WORKERS
    elif motor in ("onnx", "android", "kokoro", "pocket", "phonon", "moss", "neutts"):
        return 1
    return TTS_WORKERS

def get_chunk_limite(motor: Optional[str] = None) -> int:
    """Retorna o tamanho de chunk ideal para [motor] (por padrão, o motor da configuração)."""
    motor = motor or CONFIG.get("motor_tts", MOTOR_TTS_PADRAO)
    if motor == "gemini":
        return GEMINI_CHUNK_LIMITE
    elif motor == "openrouter":
        return OPENROUTER_CHUNK_LIMITE
    elif motor == "elevenlabs":
        return ELEVENLABS_CHUNK_LIMITE
    elif motor == "openai":
        return OPENAI_CHUNK_LIMITE
    elif motor == "azure":
        return AZURE_CHUNK_LIMITE
    elif motor in ("onnx", "android", "kokoro"):
        return ONNX_CHUNK_LIMITE
    elif motor in ("pocket", "phonon", "moss", "neutts"):
        return POCKET_CHUNK_LIMITE
    return CHUNK_LIMITE

TTS_TIMEOUT   = 90   # Gemini pode demorar mais que Edge
MAX_UPLOAD_MB = 0   # N/A no Android

# Limites legados (mantidos para não quebrar imports em tts.py)
TELEGRAM_FILE_LIMIT  = 0
TELEGRAM_SPLIT_LIMIT = 0
MAX_VIDEO_PART_SECONDS = 0
CONVERSION_TIMEOUT   = 3600

# Primitivas asyncio - criadas sob demanda E vinculadas ao loop atual.
# IMPORTANTE: asyncio.Semaphore/Lock ficam presos ao event loop em que são usados pela 1ª vez.
# Como cada conversão abre um loop novo (e podem haver execuções de worker sobrepostas/tasks
# pendentes que recriam a primitiva no loop antigo), guardamos o loop e RECRIAMOS a primitiva
# se o loop em execução mudou. Sem isso ocorria "Lock/Semaphore is bound to a different event
# loop" em livros grandes / 2ª conversão.
SEMAFORO_TTS: Optional[asyncio.Semaphore] = None
_SEM_LOOP = None
_RATE_LOCK: Optional[asyncio.Lock] = None
_RATE_LOCK_LOOP = None
_PRIMITIVAS_LOCK = threading.Lock()
_SEMAFOROS_POR_LOOP: weakref.WeakKeyDictionary = weakref.WeakKeyDictionary()
_RATE_LOCKS_POR_LOOP: weakref.WeakKeyDictionary = weakref.WeakKeyDictionary()
_LAST_TTS_CALL: dict[str, float] = {"edge": 0.0, "gemini": 0.0, "openrouter": 0.0}
_SLOT_TTS_LOCK = threading.Lock()

def _running_loop():
    try:
        return asyncio.get_running_loop()
    except RuntimeError:
        return None

def _workers_do_semaforo(motor: Optional[str] = None) -> int:
    """Tamanho do semáforo interno de tts.py. Para o Edge (que usa TTS_WORKERS por padrão) é o teto
    do ajuste dinâmico, para não barrar o LimiteAdaptativo antes dele; nos demais, get_tts_workers()."""
    if motor == "edge":
        return TTS_WORKERS_TETO
    workers = get_tts_workers(motor)
    return TTS_WORKERS_TETO if workers == TTS_WORKERS else workers

def get_semaforo(motor: Optional[str] = None) -> asyncio.Semaphore:
    """Retorna (ou cria) o semáforo vinculado ao loop atual sem colidir com outros loops ativos."""
    global SEMAFORO_TTS, _SEM_LOOP
    loop = _running_loop()
    workers = _workers_do_semaforo(motor)
    if loop is None:
        if SEMAFORO_TTS is None or _SEM_LOOP is not loop:
            SEMAFORO_TTS = asyncio.Semaphore(workers)
            _SEM_LOOP = loop
        return SEMAFORO_TTS
    with _PRIMITIVAS_LOCK:
        por_workers = _SEMAFOROS_POR_LOOP.get(loop)
        if por_workers is None:
            por_workers = {}
            _SEMAFOROS_POR_LOOP[loop] = por_workers
        sem = por_workers.get(workers)
        if sem is None:
            sem = asyncio.Semaphore(workers)
            por_workers[workers] = sem
        SEMAFORO_TTS = sem
        _SEM_LOOP = loop
        return sem


class LimiteAdaptativo:
    """Limite de concorrência para os blocos de uma conversão, usado como `async with`.

    Com adaptativo=True (Edge) segue AIMD: após `falhas_para_reduzir` falhas numa janela de
    `janela` blocos, o limite cai pela metade (mínimo `minimo`); após `sucessos_para_subir`
    sucessos seguidos, sobe 1 (máximo `teto`). Com adaptativo=False é um semáforo fixo em `inicial`
    (motores locais e nuvem). Não faz rede nem depende de loop na criação (a Condition nasce no 1º uso).
    """

    def __init__(
        self, inicial: int, minimo: int = 2, teto: int = 10, adaptativo: bool = True,
        janela: int = 10, falhas_para_reduzir: int = 3, sucessos_para_subir: int = 20,
    ):
        self.adaptativo = bool(adaptativo)
        self.minimo = max(1, int(minimo))
        self.teto = max(1, int(teto))
        self.limite = min(self.teto, max(1, int(inicial)))
        self._janela = collections.deque(maxlen=max(1, int(janela)))
        self._falhas_para_reduzir = max(1, int(falhas_para_reduzir))
        self._sucessos_para_subir = max(1, int(sucessos_para_subir))
        self._sucessos_seguidos = 0
        self._em_uso = 0
        self._cond: Optional[asyncio.Condition] = None

    def registrar(self, sucesso: bool, lento: bool = False) -> None:
        """Informa o resultado final de um bloco. Só ajusta o limite quando adaptativo=True.
        `lento=True` indica bloco concluído após congestionamento/retries (reduz como falha)."""
        if not self.adaptativo:
            return
        saudavel = bool(sucesso) and not lento
        self._janela.append(saudavel)
        self._sucessos_seguidos = self._sucessos_seguidos + 1 if saudavel else 0
        falhas = sum(1 for ok in self._janela if not ok)
        if falhas >= self._falhas_para_reduzir:
            self.limite = min(self.limite, max(self.minimo, self.limite // 2))
            self._janela.clear()
            self._sucessos_seguidos = 0
        elif self._sucessos_seguidos >= self._sucessos_para_subir:
            self.limite = min(self.teto, self.limite + 1)
            self._sucessos_seguidos = 0

    def _get_cond(self) -> asyncio.Condition:
        if self._cond is None:
            self._cond = asyncio.Condition()
        return self._cond

    async def __aenter__(self):
        cond = self._get_cond()
        async with cond:
            while self._em_uso >= self.limite:
                try:
                    await cond.wait()
                except asyncio.CancelledError:
                    # Se o aviso caiu neste waiter cancelado, repassa a vaga a outro que espera.
                    cond.notify(1)
                    raise
            self._em_uso += 1
        return self

    async def __aexit__(self, *_exc):
        cond = self._get_cond()
        async with cond:
            self._em_uso -= 1
            # Acorda só o necessário (notify_all é quadrático com muitos blocos esperando).
            cond.notify(max(1, self.limite - self._em_uso))
        return False

def _get_rate_lock() -> asyncio.Lock:
    global _RATE_LOCK, _RATE_LOCK_LOOP
    loop = _running_loop()
    if loop is None:
        if _RATE_LOCK is None or _RATE_LOCK_LOOP is not loop:
            _RATE_LOCK = asyncio.Lock()
            _RATE_LOCK_LOOP = loop
        return _RATE_LOCK
    with _PRIMITIVAS_LOCK:
        lock = _RATE_LOCKS_POR_LOOP.get(loop)
        if lock is None:
            lock = asyncio.Lock()
            _RATE_LOCKS_POR_LOOP[loop] = lock
        _RATE_LOCK = lock
        _RATE_LOCK_LOOP = loop
        return lock

async def wait_for_tts_slot(motor: str):
    """Aplica espaçamento conservador entre requisições reais por motor.

    A prévia e a conversão rodam em loops (e threads) diferentes, e uma trava do asyncio só ordenava as
    chamadas do mesmo loop. Aqui a conferência é feita sob uma trava de thread e o horário gravado é o da
    saída de fato: quem acorda e encontra outra chamada recente volta a esperar."""
    min_interval = 6.5 if motor == "gemini" else (1.0 if motor == "openrouter" else 0.18)
    while True:
        with _SLOT_TTS_LOCK:
            agora = time.monotonic()
            livre_em = _LAST_TTS_CALL.get(motor, 0.0) + min_interval
            if agora >= livre_em:
                _LAST_TTS_CALL[motor] = agora
                return
            espera = livre_em - agora + random.uniform(0, min_interval * 0.12)
        await asyncio.sleep(espera)

# ── Controle de estado (cancel/ativa) - mantido para tts.py ──────────────────
class SharedBotState:
    def __init__(self):
        self._cancelar: dict[int, bool] = {}
        self._ativa:    dict[int, bool] = {}
        self._lock: Optional[asyncio.Lock] = None

    def _get_lock(self) -> asyncio.Lock:
        if self._lock is None:
            self._lock = asyncio.Lock()
        return self._lock

    async def get_cancelar(self, user_id: int = 0) -> bool:
        async with self._get_lock():
            return self._cancelar.get(user_id, False)

    async def set_cancelar(self, user_id: int = 0, status: bool = False):
        async with self._get_lock():
            self._cancelar[user_id] = status

    async def get_ativa(self, user_id: int = 0) -> bool:
        async with self._get_lock():
            return self._ativa.get(user_id, False)

    async def set_ativa(self, user_id: int = 0, status: bool = False):
        async with self._get_lock():
            self._ativa[user_id] = status

bot_state = SharedBotState()

# ── Logging - apenas StreamHandler (vai pro logcat) ──────────────────────────
logger = logging.getLogger("audiobook")
logger.setLevel(logging.DEBUG)
if not logger.handlers:
    _h = logging.StreamHandler()
    _h.setFormatter(logging.Formatter("%(levelname)s/LylyReader: %(message)s"))
    logger.addHandler(_h)

logging.getLogger("httpx").setLevel(logging.WARNING)
logging.getLogger("edge_tts").setLevel(logging.WARNING)

# ── AudioCache - diretório no cache do app ────────────────────────────────────
def _reconfigure_cache():
    """Reaponta o diretório do AudioCache para dentro do app."""
    try:
        from audio_cache import CACHE
        CACHE.DIR = Path(CACHE_DIR) / "audio_chunks"
        CACHE.DIR.mkdir(parents=True, exist_ok=True)
    except Exception:
        pass

# ── Catálogo de vozes (idêntico ao original) ─────────────────────────────────
VOZES_POR_CATEGORIA = {
    " Português (Brasil)": {
        " Francisca Neural (Feminina) ⭐": "pt-BR-FranciscaNeural",
        " Antonio Neural (Masculina)":      "pt-BR-AntonioNeural",
    },
    " Português (Portugal)": {
        " Raquel Neural (Feminina) ⭐": "pt-PT-RaquelNeural",
        " Duarte Neural (Masculina)":  "pt-PT-DuarteNeural",
    },
    " Inglês (EUA)": {
        " Ava Multilingual (Feminina) ⭐":    "en-US-AvaMultilingualNeural",
        " Andrew Multilingual (Masculina) ⭐": "en-US-AndrewMultilingualNeural",
        " Emma Multilingual (Feminina) ⭐":   "en-US-EmmaMultilingualNeural",
        " Brian Multilingual (Masculina) ⭐": "en-US-BrianMultilingualNeural",
    },
    " Espanhol": {
        " Dalia Neural (Feminina)":  "es-MX-DaliaNeural",
        " Jorge Neural (Masculina)": "es-MX-JorgeNeural",
    },
    " Francês": {
        " Yvette Neural (Feminina)": "fr-FR-YvetteNeural",
        " Yves Neural (Masculina)":  "fr-FR-YvesNeural",
    },
    " Alemão": {
        " Tanja Neural (Feminina)":      "de-DE-TanjaNeural",
        " Christoph Neural (Masculina)": "de-DE-ChristophNeural",
    },
    " Italiano": {
        " Diego Neural (Masculino)": "it-IT-DiegoNeural",
    },
    " Coreano": {
        " Hyunsu Multilingual (Masculino)": "ko-KR-HyunsuMultilingualNeural",
    },
    " Inglês (Austrália)": {
        " William Multilingual (Masculino)": "en-AU-WilliamMultilingualNeural",
    },
}

GEMINI_VOICES = {
    "⭐ Femininas - Destaque": {
        "Aoede (Conversacional) ⭐":    "Aoede",
        "Kore (Energética) ⭐":         "Kore",
        "Zephyr (Brilhante) ⭐":        "Zephyr",
        "Sulafat (Persuasiva) ⭐":      "Sulafat",
        "Despina (Acolhedora) ⭐":      "Despina",
        "Vindemiatrix (Serena) ⭐":     "Vindemiatrix",
    },
    " Femininas": {
        "Achird (Jovem)":           "Achird",
        "Algenib (Confiante)":      "Algenib",
        "Callirrhoe (Profissional)": "Callirrhoe",
        "Erinome (Articulada)":     "Erinome",
        "Laomedeia (Inquisitiva)":  "Laomedeia",
        "Leda (Composta)":          "Leda",
        "Pulcherrima (Animada)":    "Pulcherrima",
    },
    "⭐ Masculinas - Destaque": {
        "Enceladus (Entusiasta) ⭐":    "Enceladus",
        "Puck (Animado) ⭐":            "Puck",
        "Charon (Suave) ⭐":            "Charon",
        "Umbriel (Narrador) ⭐":        "Umbriel",
        "Sadachbia (Marcante) ⭐":      "Sadachbia",
    },
    " Masculinas": {
        "Achernar (Amigável)":      "Achernar",
        "Alnilam (Comercial)":      "Alnilam",
        "Autonoe (Maduro)":         "Autonoe",
        "Fenrir (Conversacional)":  "Fenrir",
        "Gacrux (Documentário)":    "Gacrux",
        "Iapetus (Casual)":         "Iapetus",
        "Orus (Profundo)":          "Orus",
        "Rasalgethi (Pensativo)":   "Rasalgethi",
        "Sadaltager (Apresentador)": "Sadaltager",
        "Schedar (Pé no chão)":     "Schedar",
        "Zubenelgenubi (Épico)":    "Zubenelgenubi",
    },
}

VOZES: dict[str, str] = {}
for _cat, _vozes in VOZES_POR_CATEGORIA.items():
    VOZES.update(_vozes)

VELOCIDADES = {
    " Muito Lenta (-50%)": "-50%",
    " Lenta (-25%)":       "-25%",
    " Normal (0%)":        "+0%",
    " Rápida (+25%)":      "+25%",
    " Muito Rápida (+50%)": "+50%",
}

TONS = {
    "⬇ Grave (-10Hz)":           "-10Hz",
    " Levemente Grave (-5Hz)":   "-5Hz",
    "➡ Normal (0Hz)":             "+0Hz",
    " Levemente Agudo (+5Hz)":   "+5Hz",
    "⬆ Agudo (+10Hz)":            "+10Hz",
}

ESTILOS_NARRACAO = {
    " Padrão (sem estilo)":   "padrao",
    " Terror":                "terror",
    "⚡ Ação":                  "acao",
    " Ficção Científica":     "scifi",
    " Drama":                 "drama",
    " Comédia":               "comedia",
}

PAUSAS_BLOCOS = {
    "⚡ Sem pausa (0ms)":       "0",
    " Leve (300ms)":          "300",
    " Natural (600ms) ⭐":   "600",
    " Audiobook (900ms)":     "900",
    " Dramático (1500ms)":    "1500",
}

IDIOMA_PATTERNS = {
    "pt": {
        "words": {"o","os","da","dos","das","em","um","é","ao","está","há","na","de","que","não","para","com","uma","ele","ela","mas","como","por","mais","também","muito","já","foi","bem","então","quando","depois","ainda","aqui","onde","agora","todos","pode","isso"},
        "voice": "pt-BR-FranciscaNeural",
        "name":  " Francisca (Feminina) ⭐",
        "label": "Português",
    },
    "en": {
        "words": {"the","and","that","have","for","not","with","you","this","but","his","from","they","been","said","which","their","will","other","about","many","then","them","would","like","into"},
        "voice": "en-US-AvaMultilingualNeural",
        "name":  " Ava (Feminina)",
        "label": "Inglês",
    },
    # Espanhol: repete as palavras iguais às do português (de, que, como...) para elas empatarem
    # e só as próprias de cada idioma decidirem.
    "es": {
        "words": {"o","la","un","es","al","de","que","para","como","por","todos","y","en","el","los","las","del","con","una","su","sus","pero","más","muy","cuando","donde","ahora","puede","esto","tiene","está","hay","también","ya","fue"},
        "voice": "es-MX-DaliaNeural",
        "name":  " Dalia Neural (Feminina)",
        "label": "Espanhol",
    },
}

# ── Persistência de config (sem chaves sensíveis) ─────────────────────────────
_CHAVES_SENSIVEIS = {"gemini_api_keys", "bot_token", "meu_id"}

def carregar_config() -> dict:
    if os.path.exists(CONFIG_FILE):
        try:
            with open(CONFIG_FILE, "r", encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            pass
    return {
        "velocidade": "+0%",
        "tom":        "+0Hz",
        "voz":        None,
        "nome_voz":   None,
        "estilo":     "padrao",
        "gemini_speaking_rate":       0.85,
        "gemini_enable_ssml":         True,
        "edge_pausa_entre_blocos_ms": 600,
        "pular_notas_rodape":         True,
    }

def salvar_config(config: dict):
    config_limpo = {k: v for k, v in config.items() if k not in _CHAVES_SENSIVEIS}
    try:
        with open(CONFIG_FILE, "w", encoding="utf-8") as f:
            json.dump(config_limpo, f, ensure_ascii=False, indent=2)
    except Exception as e:
        logger.error(f"Erro ao salvar config: {e}")

def adicionar_historico(titulo: str, formato: str, voz: str, duracao: str, tamanho_mb: int = 0):
    from datetime import datetime
    historico = _carregar_historico()
    historico.insert(0, {
        "titulo":      titulo,
        "formato":     formato.upper(),
        "voz":         voz,
        "duracao":     duracao,
        "tamanho_mb":  tamanho_mb,
        "data":        datetime.now().strftime("%d/%m/%Y %H:%M"),
    })
    historico = historico[:50]
    try:
        with open(HISTORICO_FILE, "w", encoding="utf-8") as f:
            json.dump(historico, f, ensure_ascii=False, indent=2)
    except Exception as e:
        logger.error(f"Erro ao salvar histórico: {e}")

def _trocar_tamanho_do_primeiro(historico: list, antigo: str, novo: str) -> bool:
    """Troca o tamanho da entrada mais recente (a da conversão que acabou de terminar), mas só se ela ainda
    tiver o tamanho `antigo` (o do WAV). Não mexe em outra entrada. Devolve True se trocou."""
    if not historico:
        return False
    try:
        atual = float(historico[0].get("tamanho_mb"))
        if abs(atual - float(antigo)) > 0.05:
            return False
        historico[0]["tamanho_mb"] = float(novo)
    except (TypeError, ValueError, AttributeError):
        return False
    return True

def atualizar_tamanho_historico(antigo: str, novo: str) -> bool:
    """Corrige o tamanho da última entrada do histórico depois da compressão do áudio (WAV -> AAC)."""
    historico = _carregar_historico()
    if not _trocar_tamanho_do_primeiro(historico, antigo, novo):
        return False
    try:
        with open(HISTORICO_FILE, "w", encoding="utf-8") as f:
            json.dump(historico, f, ensure_ascii=False, indent=2)
        return True
    except Exception as e:
        logger.error(f"Erro ao atualizar histórico: {e}")
        return False

def _carregar_historico() -> list:
    if os.path.exists(HISTORICO_FILE):
        try:
            with open(HISTORICO_FILE, "r", encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            pass
    return []

# CONFIG global (carregado após init())
CONFIG: dict = {}

def reload_config():
    global CONFIG
    CONFIG = carregar_config()
