"""
tts.py - Funções de síntese de voz e pós-processamento de áudio.
Adaptado para Android/Chaquopy: importa config_android em vez de config.
Removido: gerar_video_de_audio (irrelevante no Android), referências ao Telegram.
"""

import asyncio
import contextlib
import contextvars
import functools
import hashlib
import json
import os
import random
import re
import shutil
import socket
import struct
import time
import weakref
from datetime import datetime
from pathlib import Path
from typing import Callable, List, Optional

try:
    import aiohttp
except ImportError:
    aiohttp = None

import edge_tts
from mutagen.mp3 import MP3
from mutagen.id3 import (
    ID3, TIT2, TPE1, TALB, TCOM, TCON, TDRC, COMM, APIC, ID3NoHeaderError,
    CTOC, CHAP, CTOCFlags,
)

from audio_cache import CACHE
import config_android as _config
from config_android import TTS_TIMEOUT, logger
from text_normalizer import normalizar as _normalizar_texto, idioma_do_livro
import pronunciation_dict as _pronuncias
from erros_tts import ErroDeChave
from velocidade_motores import VOZES_PARADEE, migrar_voz_kokoro_removida

_MAX_RETRIES = 5
_CONCAT_BATCH_SIZE = 50  # Máx. de entradas por operação de concat
_VOICE_VALIDATION_TTL_SECONDS = 10 * 60
_COPIA_BUFFER_BYTES = 384 * 1024  # teto do buffer reutilizado na junção (MP3 ou PCM)
_EDGE_SEM_DADOS_S = 30  # tempo máximo sem receber nenhum pedaço do stream; passou disso, a tentativa é refeita
_EDGE_IPV4_TTL_S = 15 * 60  # tempo que o fallback para IPv4 fica ativo após timeout/erro de rede
_ID3_PADDING_MINIMO = 8192  # padding reservado ao gravar tags, para updates futuros sem reescrever
_validated_voices = {}
_edge_preferir_ipv4_ate = 0.0
_diagnostico_edge = {
    "timeouts": 0,
    "rate_limits_429": 0,
    "erros_conexao": 0,
    "arquivo_invalido": 0,
    "tentativas_ipv4": 0,
    "sucessos_ipv4": 0,
    "retomadas_parciais": 0,
    "ultimo_erro": "",
}
_FRONTEIRAS_ATUAIS: contextvars.ContextVar[Optional[list]] = contextvars.ContextVar(
    "edge_fronteiras_atuais", default=None
)
_BOUNDARY_EDGE_ATUAL: contextvars.ContextVar[Optional[str]] = contextvars.ContextVar(
    "edge_boundary_atual", default=None
)
_PALAVRAS_EDGE_ATUAIS: contextvars.ContextVar[Optional[list]] = contextvars.ContextVar(
    "edge_palavras_atuais", default=None
)
_ORCAMENTO_RETRY_ATUAL: contextvars.ContextVar = contextvars.ContextVar(
    "edge_orcamento_retry_atual", default=None
)
_SESSOES_HTTP_POR_LOOP: "weakref.WeakKeyDictionary[asyncio.AbstractEventLoop, dict]" = (
    weakref.WeakKeyDictionary()
)


@functools.lru_cache(maxsize=4)
def _binario_disponivel(nome: str) -> bool:
    """Cacheia a presença de ffmpeg/ffprobe no PATH (ausentes no Android) para evitar spawns falhos por trecho."""
    return shutil.which(nome) is not None


def _obter_sessao_http(chave: str, timeout_s: float):
    """Reutiliza um ClientSession (keep-alive HTTP/1.1) por event loop e motor online."""
    if aiohttp is None or not hasattr(aiohttp, "ClientSession"):
        return None
    try:
        loop = asyncio.get_running_loop()
    except RuntimeError:
        return None
    mapa = _SESSOES_HTTP_POR_LOOP.setdefault(loop, {})
    sess = mapa.get(chave)
    if sess is not None and not getattr(sess, "closed", False):
        return sess
    connector_cls = getattr(aiohttp, "TCPConnector", None)
    connector = connector_cls(limit=8, keepalive_timeout=30) if connector_cls else None
    timeout = aiohttp.ClientTimeout(total=timeout_s)
    sess = (
        aiohttp.ClientSession(timeout=timeout, connector=connector)
        if connector is not None
        else aiohttp.ClientSession(timeout=timeout)
    )
    mapa[chave] = sess
    return sess


async def fechar_sessoes_http_do_loop() -> None:
    """Fecha e limpa as sessões HTTP compartilhadas ligadas ao event loop atual."""
    try:
        loop = asyncio.get_running_loop()
    except RuntimeError:
        return
    mapa = _SESSOES_HTTP_POR_LOOP.pop(loop, None)
    if not mapa:
        return
    for sess in mapa.values():
        if sess is not None and not getattr(sess, "closed", False):
            try:
                await sess.close()
            except Exception:
                pass


@contextlib.contextmanager
def com_palavras_edge(coletor: list):
    """Ativa coleta de eventos `WordBoundary` no Edge TTS durante a corrotina atual (guiada E4)."""
    token_boundary = _BOUNDARY_EDGE_ATUAL.set("WordBoundary")
    token_palavras = _PALAVRAS_EDGE_ATUAIS.set(coletor)
    try:
        yield
    finally:
        _PALAVRAS_EDGE_ATUAIS.reset(token_palavras)
        _BOUNDARY_EDGE_ATUAL.reset(token_boundary)


@contextlib.contextmanager
def com_orcamento_retry(orcamento):
    """Propaga `OrcamentoRetry` pela corrotina atual até `converter_tts_bloco` sem mudar assinaturas."""
    token = _ORCAMENTO_RETRY_ATUAL.set(orcamento)
    try:
        yield
    finally:
        _ORCAMENTO_RETRY_ATUAL.reset(token)


def _edge_usar_ipv4() -> bool:
    """True enquanto o fallback temporário para IPv4 estiver ativo no Edge TTS."""
    return time.monotonic() < _edge_preferir_ipv4_ate


def _ativar_edge_ipv4() -> None:
    """Ativa (ou renova) a preferência temporária por IPv4 nas chamadas do Edge TTS."""
    global _edge_preferir_ipv4_ate
    _edge_preferir_ipv4_ate = time.monotonic() + _EDGE_IPV4_TTL_S


def _limpar_edge_ipv4() -> None:
    """Desativa a preferência por IPv4, voltando ao padrão do sistema (AF_UNSPEC)."""
    global _edge_preferir_ipv4_ate
    _edge_preferir_ipv4_ate = 0.0


def _criar_connector_edge(forcar_ipv4: bool):
    """Cria um TCPConnector novo para IPv4 quando necessário.
    Nunca reutilizar a mesma instância: edge_tts fecha o connector ao encerrar o ClientSession.
    """
    if forcar_ipv4 and aiohttp is not None:
        return aiohttp.TCPConnector(family=socket.AF_INET)
    return None


def zerar_diagnostico_edge() -> None:
    """Zera os contadores de diagnóstico do Edge para uma nova conversão.
    Mantém _edge_preferir_ipv4_ate para aproveitar a descoberta de rota em retomadas.
    """
    _diagnostico_edge["timeouts"] = 0
    _diagnostico_edge["rate_limits_429"] = 0
    _diagnostico_edge["erros_conexao"] = 0
    _diagnostico_edge["arquivo_invalido"] = 0
    _diagnostico_edge["tentativas_ipv4"] = 0
    _diagnostico_edge["sucessos_ipv4"] = 0
    _diagnostico_edge["retomadas_parciais"] = 0
    _diagnostico_edge["ultimo_erro"] = ""


def obter_diagnostico_edge() -> dict:
    """Retorna cópia dos contadores de rede do Edge TTS (sem texto do livro nem segredos)."""
    dados = dict(_diagnostico_edge)
    dados["fallback_ipv4_ativo"] = _edge_usar_ipv4()
    return dados


class JuncaoCancelada(Exception):
    """Levantada quando o cancelamento é pedido durante a junção."""


def _voice_validation_key(voz: str, velocidade: str, tom: str) -> tuple:
    return voz, velocidade, tom


def _mark_voice_valid(voz: str, velocidade: str, tom: str) -> None:
    _validated_voices[_voice_validation_key(voz, velocidade, tom)] = time.monotonic()


def _is_voice_recently_valid(voz: str, velocidade: str, tom: str) -> bool:
    validated_at = _validated_voices.get(_voice_validation_key(voz, velocidade, tom))
    return validated_at is not None and time.monotonic() - validated_at < _VOICE_VALIDATION_TTL_SECONDS


# ── Concatenação MP3 em Python puro (sem FFmpeg) ──────────────────────────────

def _offset_mp3_aberto(f) -> int:
    """Primeiro quadro depois do ID3v2 e de até 4 KiB de padding. O arquivo começa na posição zero."""
    header = f.read(10)
    if len(header) < 10 or header[:3] != b'ID3':
        return 0
    # ID3v2 codifica o tamanho do payload em 4 bytes de 7 bits cada.
    tamanho = ((header[6] & 0x7F) << 21 | (header[7] & 0x7F) << 14 |
               (header[8] & 0x7F) << 7 | (header[9] & 0x7F))
    inicio = 10 + tamanho
    f.seek(inicio)
    padding = f.read(4096)
    for i in range(len(padding) - 1):
        if padding[i] == 0xFF and (padding[i + 1] & 0xE0) == 0xE0:
            return inicio + i
    return inicio


def _is_wav(path: str) -> bool:
    """Verifica se um arquivo é WAV pelo magic bytes RIFF."""
    try:
        with open(path, 'rb') as f:
            return f.read(4) == b'RIFF'
    except Exception:
        return False


def _duracao_wav(caminho: str) -> float:
    """
    Duração de um WAV pelo cabeçalho, sem carregar nem decodificar o áudio. Cobre o WAV disfarçado
    de .mp3 (motor sem FFmpeg), que o mutagen não lê. Chunk 'data' com tamanho 0xFFFFFFFF ou maior
    que o arquivo usa o tamanho real do arquivo. Devolve 0.0 se o cabeçalho não tiver fmt/data
    válidos.
    """
    try:
        with open(caminho, 'rb') as f:
            tamanho_arquivo = os.fstat(f.fileno()).st_size
            cabecalho = f.read(12)
            if len(cabecalho) < 12 or cabecalho[:4] != b'RIFF' or cabecalho[8:12] != b'WAVE':
                return 0.0
            byte_rate = 0
            tamanho_data = None
            pos = 12  # mesmo percurso de chunks de _varrer_wav_puro
            while pos + 8 <= tamanho_arquivo:
                f.seek(pos)
                chunk_hdr = f.read(8)
                if len(chunk_hdr) < 8:
                    return 0.0
                chunk_id = chunk_hdr[:4]
                chunk_size = struct.unpack('<I', chunk_hdr[4:8])[0]
                corpo_pos = pos + 8
                if chunk_id == b'fmt ' and chunk_size >= 16 and corpo_pos + 12 <= tamanho_arquivo:
                    # fmt: audioFormat(H) channels(H) sampleRate(I) byteRate(I) ...
                    fmt_inicio = f.read(12)
                    if len(fmt_inicio) < 12:
                        return 0.0
                    byte_rate = struct.unpack('<I', fmt_inicio[8:12])[0]
                if chunk_id == b'data':
                    disponivel = tamanho_arquivo - corpo_pos
                    tamanho_data = (
                        disponivel if chunk_size == 0xFFFFFFFF or chunk_size > disponivel else chunk_size
                    )
                    break
                pos = corpo_pos + chunk_size + (chunk_size % 2)  # chunks RIFF são word-aligned
    except (OSError, struct.error):
        return 0.0
    if not byte_rate or tamanho_data is None:
        return 0.0
    return tamanho_data / byte_rate


def _varrer_wav_puro(arquivos: list, estrito: bool = False) -> tuple:
    """
    Passo 1 da junção WAV: localiza o chunk 'data' de cada arquivo sem carregar o áudio.
    Devolve (itens, fmt): itens = [(arquivo, offset, bytes)] e fmt = (sr, ch, bps) ou None.
    Quando `estrito=True`, exige todos os arquivos presentes, com cabeçalho RIFF/WAVE, chunks
    'fmt ' e 'data' íntegros e mesmo formato PCM (taxa, canais e bits).
    """
    itens = []
    # Formato lido do primeiro WAV válido (24000 p/ Edge, 44100 p/ Supertonic etc.).
    fmt = None  # (sr, ch, bps)
    for arq in arquivos:
        try:
            with open(arq, 'rb') as f:
                tam = os.fstat(f.fileno()).st_size
                cab = f.read(12)
                if cab[:4] != b'RIFF' or (estrito and (len(cab) < 12 or cab[8:12] != b'WAVE')):
                    if estrito:
                        return [], None
                    continue
                i = 12  # Pula RIFF header (4 bytes ID + 4 bytes size + 4 bytes "WAVE")
                fmt_arq = None
                item_arq = None
                while i + 8 <= tam:
                    f.seek(i)
                    cabecalho = f.read(8)
                    if len(cabecalho) < 8:
                        if estrito:
                            return [], None
                        break
                    chunk_id = cabecalho[:4]
                    chunk_size = struct.unpack('<I', cabecalho[4:8])[0]
                    if chunk_id == b'fmt ' and chunk_size >= 16:
                        corpo = f.read(16)
                        if len(corpo) < 16:
                            raise ValueError("chunk fmt truncado")
                        # fmt: audioFormat(H) channels(H) sampleRate(I) byteRate(I) blockAlign(H) bits(H)
                        ch_f, sr_f, bps_f = struct.unpack('<2xHI6xH', corpo)
                        if sr_f > 0 and ch_f > 0 and bps_f > 0:
                            fmt_arq = (sr_f, ch_f, bps_f)
                            if fmt is None:
                                fmt = fmt_arq
                            elif estrito and fmt_arq != fmt:
                                logger.warning(f"Formato PCM incompatível em {arq}: {fmt_arq} != {fmt}")
                                return [], None
                    if chunk_id == b'data':
                        disponivel = tam - (i + 8)
                        sentinela_eof = chunk_size == 0xFFFFFFFF
                        if estrito and (disponivel <= 0 or (not sentinela_eof and (chunk_size > disponivel or chunk_size <= 0))):
                            logger.warning(f"Chunk data inválido ou truncado em {arq}: {chunk_size} / {disponivel}")
                            return [], None
                        n = max(0, disponivel if sentinela_eof else min(chunk_size, disponivel))
                        item_arq = (arq, i + 8, n)
                        break
                    i += 8 + chunk_size + (chunk_size % 2)  # chunks RIFF são word-aligned
                if estrito and (fmt_arq is None or item_arq is None):
                    logger.warning(f"WAV sem fmt ou data válido em {arq}")
                    return [], None
                if item_arq is not None:
                    itens.append(item_arq)
        except Exception as e:
            logger.warning(f"Erro ao ler WAV {arq}: {e}")
            if estrito:
                return [], None
    return itens, fmt


def _cabecalho_pcm(sr, ch, bps, total):
    hdr = bytearray()
    hdr += b"RIFF" + struct.pack("<I", 36 + total) + b"WAVE"
    hdr += b"fmt " + struct.pack("<IHHIIHH", 16, 1, ch, sr,
                                  sr * ch * bps // 8, ch * bps // 8, bps)
    hdr += b"data" + struct.pack("<I", total)
    return hdr


def _copiar_pcm(out, itens, buffer, estrito, ganho: float = 1.0):
    aplicar_ganho = abs(ganho - 1.0) >= 1e-3
    if aplicar_ganho:
        from volume_balance import aplicar_ganho_pcm16
    for arq, offset, n in itens:
        with open(arq, 'rb') as f:
            f.seek(offset)
            restante = n
            while restante > 0:
                limite = min(len(buffer), restante)
                if aplicar_ganho and limite > 1 and (limite % 2) == 1:
                    limite -= 1
                lidos = f.readinto(buffer[:limite])
                if not lidos:
                    if estrito:
                        raise OSError(f"Leitura curta ao copiar WAV {arq}: faltaram {restante} bytes")
                    break
                if aplicar_ganho:
                    out.write(aplicar_ganho_pcm16(buffer[:lidos], ganho))
                else:
                    out.write(buffer[:lidos])
                restante -= lidos


def _escrever_wav_puro(itens: list, fmt, saida: str, estrito: bool = False) -> bool:
    """Passo 2 da junção WAV: cabeçalho RIFF e cópia do PCM em blocos, sem segurar tudo na memória."""
    if estrito and (not itens or fmt is None):
        return False
    total = sum(n for _, _, n in itens)
    if estrito and total <= 0:
        return False
    sr, ch, bps = fmt if fmt is not None else (24000, 1, 16)
    hdr = _cabecalho_pcm(sr, ch, bps, total)
    try:
        with open(saida, 'wb') as out:
            out.write(hdr)
            maior = max((n for _, _, n in itens), default=0)
            buffer = memoryview(bytearray(min(maior, _COPIA_BUFFER_BYTES)))
            _copiar_pcm(out, itens, buffer, estrito)
        if estrito:
            return os.path.exists(saida) and os.path.getsize(saida) == 44 + total
        return os.path.exists(saida) and os.path.getsize(saida) > 500
    except Exception as e:
        logger.error(f"Erro ao escrever WAV concatenado: {e}")
        return False


def _concatenar_wav_puro(arquivos: list, saida: str, estrito: bool = False) -> bool:
    """
    Concatena arquivos WAV (PCM 24000Hz, mono, 16-bit) sem FFmpeg.
    Lê apenas o chunk 'data' de cada WAV e gera um único WAV válido, em duas passagens:
    primeiro localiza os trechos de PCM, depois copia em blocos para o arquivo de saída.
    `saida` não pode estar entre os `arquivos`: a cópia lê das entradas enquanto escreve a saída.
    """
    if estrito and not arquivos:
        return False
    itens, fmt = _varrer_wav_puro(arquivos, estrito=estrito)
    if not itens or (estrito and len(itens) != len(arquivos)):
        return False
    return _escrever_wav_puro(itens, fmt, saida, estrito=estrito)


def _concatenar_mp3_puro(arquivos: list, saida: str, estrito: bool = False) -> bool:
    """
    Concatena arquivos MP3 via I/O binário direto - sem FFmpeg.
    Mantém o header ID3v2 apenas do primeiro arquivo válido; pula os demais.

    No modo tolerante (`estrito=False`), mistura de WAV e MP3 usa apenas WAV para
    evitar corrupção do stream MP3. No modo estrito (`estrito=True`), exige todos
    os arquivos presentes, homogêneos, com dados de áudio e sem leitura curta.
    """
    if not arquivos:
        return False
    # A varredura de WAV já verifica o formato e o tamanho de todos os blocos antes de escrever.
    if estrito and _is_wav(arquivos[0]):
        return _concatenar_wav_puro(arquivos, saida, estrito=True)
    maior = 0
    arquivos_validos = []
    arquivos_wav = []
    for i, arq in enumerate(arquivos):
        try:
            tamanho = os.path.getsize(arq)
        except OSError:
            tamanho = 0
        if tamanho <= 0:
            if estrito:
                logger.warning(f"Arquivo de áudio ausente ou vazio na junção estrita: {arq}")
                return False
            continue
        if (i > 0 or not estrito) and _is_wav(arq):
            if estrito:
                logger.error("Mistura de WAV e MP3 detectada na junção estrita.")
                return False
            arquivos_wav.append(arq)
        else:
            maior = max(maior, tamanho)
            arquivos_validos.append(arq)
    if arquivos_wav:
        if arquivos_validos:
            logger.warning("Mistura de WAV e MP3. Usando apenas WAV para evitar corrupção do stream MP3.")
        return _concatenar_wav_puro(arquivos_wav, saida, estrito=False)
    if not arquivos_validos:
        return False

    # Para MP3 curtos, basta um buffer do tamanho do maior bloco.
    try:
        primeiro_escrito = False
        buffer = memoryview(bytearray(min(maior, _COPIA_BUFFER_BYTES)))
        with open(saida, 'wb') as out:
            for arq in arquivos_validos:
                copiados = 0
                with open(arq, 'rb') as f:
                    tam = os.fstat(f.fileno()).st_size if estrito else 0
                    audio_offset = _offset_mp3_aberto(f) if primeiro_escrito or estrito else 0
                    offset = audio_offset if primeiro_escrito else 0
                    if estrito and tam <= audio_offset:
                        logger.warning(f"MP3 sem dados de áudio após cabeçalho ID3: {arq}")
                        return False
                    f.seek(offset)
                    while True:
                        lidos = f.readinto(buffer)
                        if not lidos:
                            break
                        out.write(buffer[:lidos])
                        copiados += lidos
                if estrito and copiados != (tam - offset):
                    logger.error(f"Leitura curta ao copiar MP3 {arq}: {copiados} / {tam - offset}")
                    return False
                primeiro_escrito = True
        if estrito:
            return os.path.exists(saida) and os.path.getsize(saida) > 0
        return os.path.exists(saida) and os.path.getsize(saida) > 500
    except Exception as e:
        logger.error(f"Erro na concatenação MP3 puro: {e}")
        return False


# ── Silêncio sem FFmpeg (pausas entre blocos) ────────────────────────────────

# Layer III: bitrates (kbps) por índice e taxas de amostragem por versão do MPEG.
_MP3_BITRATES_V1 = (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
_MP3_BITRATES_V2 = (0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
_MP3_TAXAS = {3: (44100, 48000, 32000), 2: (22050, 24000, 16000), 0: (11025, 12000, 8000)}


def _formato_wav(caminho: str) -> Optional[tuple]:
    """(taxa, canais, bits) do chunk fmt de um WAV; None se não for WAV legível."""
    try:
        with open(caminho, "rb") as f:
            dados = f.read(4096)
    except OSError:
        return None
    if dados[:4] != b"RIFF" or dados[8:12] != b"WAVE":
        return None
    i = 12
    while i + 8 <= len(dados):
        tamanho = struct.unpack("<I", dados[i + 4:i + 8])[0]
        if dados[i:i + 4] == b"fmt " and tamanho >= 16 and i + 24 <= len(dados):
            canais, taxa = struct.unpack("<HI", dados[i + 10:i + 16])
            bits = struct.unpack("<H", dados[i + 22:i + 24])[0]
            return (taxa, canais, bits) if taxa > 0 and canais > 0 and bits > 0 else None
        i += 8 + tamanho + (tamanho % 2)
    return None


def _quadro_mp3_silencioso(caminho: str) -> Optional[tuple]:
    """Quadro MP3 (Layer III) mudo no mesmo formato do primeiro quadro de `caminho`, e quantos ms ele dura.

    Cabeçalho igual ao do arquivo (sem CRC e sem padding) seguido de zeros: com a informação lateral
    zerada o quadro não tem dados de áudio, e o decodificador toca silêncio. Assim o silêncio entra
    na junção binária dos MP3 sem reencodar nada."""
    try:
        with open(caminho, "rb") as f:
            f.seek(_offset_mp3_aberto(f))
            cab = f.read(4)
    except OSError:
        return None
    if len(cab) < 4 or cab[0] != 0xFF or (cab[1] & 0xE0) != 0xE0:
        return None
    versao = (cab[1] >> 3) & 0x03
    camada = (cab[1] >> 1) & 0x03
    indice_bitrate = cab[2] >> 4
    indice_taxa = (cab[2] >> 2) & 0x03
    if versao == 1 or camada != 1 or indice_taxa == 3 or indice_bitrate in (0, 15):
        return None  # reservado, livre ou não é Layer III
    mpeg1 = versao == 3
    bitrate = (_MP3_BITRATES_V1 if mpeg1 else _MP3_BITRATES_V2)[indice_bitrate] * 1000
    taxa = _MP3_TAXAS[versao][indice_taxa]
    tamanho = (144 if mpeg1 else 72) * bitrate // taxa
    amostras = 1152 if mpeg1 else 576
    cabecalho = bytes([cab[0], cab[1] | 0x01, cab[2] & ~0x02 & 0xFF, cab[3]])
    return cabecalho + bytes(tamanho - 4), amostras * 1000.0 / taxa


def _quadros_silencio(ms: int, ms_por_quadro: float) -> int:
    """Quadros MP3 mudos que cobrem `ms` (no mínimo 1). Mesma conta na escrita e em duracao_real_silencio_ms."""
    return max(1, int(round(ms / ms_por_quadro)))


def _amostras_silencio(ms: int, taxa: int) -> int:
    """Amostras WAV de um silêncio de `ms` (arredondado para amostra inteira). Mesma conta na escrita e na duração real."""
    return int(round(taxa * ms / 1000.0))


def duracao_real_silencio_ms(modelo: str, ms: int) -> float:
    """Duração (ms) do silêncio que `gerar_silencio_como(modelo, ms, ...)` grava de fato: MP3 em quadros inteiros,
    WAV em amostras inteiras. `ms` <= 0 não grava silêncio (0.0). Formato desconhecido também dá 0.0: sem silêncio
    possível, concatenar_grupo_com_pausa junta os blocos sem pausa nenhuma."""
    ms = max(0, int(ms))
    if ms == 0:
        return 0.0
    try:
        wav = _is_wav(modelo)
        formato = _formato_wav(modelo) if wav else None
        if formato:
            taxa = formato[0]
            return _amostras_silencio(ms, taxa) * 1000.0 / taxa
        if wav:
            return 0.0
        quadro = _quadro_mp3_silencioso(modelo)
        if quadro is None:
            return 0.0
        return _quadros_silencio(ms, quadro[1]) * quadro[1]
    except Exception:
        return 0.0


def gerar_silencio_como(modelo: str, ms: int, saida: str) -> bool:
    """Grava em `saida` `ms` de silêncio no mesmo formato de `modelo` (WAV PCM ou MP3 Layer III), sem FFmpeg.
    Devolve False se o formato não for reconhecido. A duração gravada é a de duracao_real_silencio_ms."""
    ms = max(0, int(ms))
    try:
        wav = _is_wav(modelo)
        formato = _formato_wav(modelo) if wav else None
        if formato:
            taxa, canais, bits = formato
            bloco = canais * bits // 8
            pcm = bytes(_amostras_silencio(ms, taxa) * bloco)
            cab = (
                b"RIFF" + struct.pack("<I", 36 + len(pcm)) + b"WAVE"
                + b"fmt " + struct.pack("<IHHIIHH", 16, 1, canais, taxa, taxa * bloco, bloco, bits)
                + b"data" + struct.pack("<I", len(pcm))
            )
            with open(saida, "wb") as f:
                f.write(cab)
                f.write(pcm)
            return True
        if wav:
            return False
        quadro = _quadro_mp3_silencioso(modelo)
        if quadro is None:
            return False
        dados, ms_por_quadro = quadro
        with open(saida, "wb") as f:
            f.write(dados * _quadros_silencio(ms, ms_por_quadro))
        return True
    except Exception as e:
        logger.warning(f"Silêncio da junção não foi gerado: {e}")
        return False


def intercalar_silencios(arquivos: list, pausas_ms: list, pasta: str, silencios: dict) -> Optional[list]:
    """Lista de junção com um arquivo de silêncio depois de cada arquivo (menos o último). `pausas_ms[i]` é a
    pausa depois do arquivo i (0 = nenhuma). Os silêncios são criados em `pasta`, no formato do primeiro
    arquivo, e guardados em `silencios` (ms → caminho) para reaproveitar. None se o silêncio não puder ser
    gerado."""
    if not arquivos:
        return []
    modelo = arquivos[0]
    tipo = "wav" if _is_wav(modelo) else "mp3"
    intercalados = []
    for i, arq in enumerate(arquivos):
        intercalados.append(arq)
        ms = int(pausas_ms[i]) if i < len(pausas_ms) and pausas_ms[i] else 0
        if i == len(arquivos) - 1 or ms <= 0:
            continue
        chave = (tipo, ms)
        if chave not in silencios:
            caminho = os.path.join(pasta, f"_silence_{ms}_{tipo}.mp3")
            silencios[chave] = caminho if gerar_silencio_como(modelo, ms, caminho) else None
        if silencios[chave] is None:
            return None
        intercalados.append(silencios[chave])
    return intercalados


def apagar_silencios(silencios: dict) -> None:
    for caminho in silencios.values():
        if caminho and os.path.exists(caminho):
            try:
                os.remove(caminho)
            except OSError:
                pass


def timeout_para_texto(texto: str) -> float:
    """Teto total (s) de uma chamada Edge para um bloco: 60 s + 1 s a cada 10 caracteres, entre 60 e 300 s.
    É só a rede de segurança: quem detecta travamento é o vigia `_salvar_edge_com_vigia`, com
    `_EDGE_SEM_DADOS_S` (não o edge-tts, cujo `receive_timeout` não cobre o streaming do websocket).
    Assim, numa rede lenta mas com dados chegando, o bloco não é cortado no meio; o teto só pega o que
    ficou preso sem travar de fato."""
    return min(300.0, max(60.0, 60.0 + len(texto or "") / 10.0))


def _mp3_audio_offset_bytes(dados: bytes) -> int:
    """Versão em memória de `_offset_mp3_aberto`: byte inicial dos quadros MP3 após eventual ID3v2."""
    if len(dados) >= 10 and dados[:3] == b"ID3":
        size = (
            (dados[6] & 0x7F) << 21
            | (dados[7] & 0x7F) << 14
            | (dados[8] & 0x7F) << 7
            | (dados[9] & 0x7F)
        )
        base_offset = 10 + size
        limite = min(len(dados), base_offset + 4096)
        for i in range(base_offset, max(base_offset, limite - 1)):
            if dados[i] == 0xFF and (dados[i + 1] & 0xE0) == 0xE0:
                return i
        return min(base_offset, len(dados))
    return 0


def _parsear_cabecalho_mp3(cab: bytes) -> Optional[tuple]:
    """Para 4 bytes de cabeçalho MPEG Layer III válido, devolve (tamanho_bytes, duracao_ticks)."""
    if len(cab) < 4 or cab[0] != 0xFF or (cab[1] & 0xE0) != 0xE0:
        return None
    versao = (cab[1] >> 3) & 0x03
    camada = (cab[1] >> 1) & 0x03
    indice_bitrate = cab[2] >> 4
    indice_taxa = (cab[2] >> 2) & 0x03
    padding = (cab[2] >> 1) & 0x01
    if versao == 1 or camada != 1 or indice_taxa == 3 or indice_bitrate in (0, 15):
        return None
    mpeg1 = versao == 3
    bitrate = (_MP3_BITRATES_V1 if mpeg1 else _MP3_BITRATES_V2)[indice_bitrate] * 1000
    taxa = _MP3_TAXAS[versao][indice_taxa]
    tamanho = ((144 if mpeg1 else 72) * bitrate // taxa) + padding
    amostras = 1152 if mpeg1 else 576
    duracao_ticks = amostras * 10_000_000 / taxa
    return tamanho, duracao_ticks


def _mapear_quadros_mp3(dados: bytes) -> tuple:
    """Mapeia quadros MPEG Layer III completos em `dados`.
    Devolve `(offset_audio, quadros)`, com `quadros` = lista de `(inicio, fim, fim_ticks)`.
    """
    offset = _mp3_audio_offset_bytes(dados)
    n = len(dados)
    pos = offset
    quadros = []
    acumulado_ticks = 0.0
    while pos + 4 <= n:
        if dados[pos:pos + 3] == b"TAG":
            break
        info = _parsear_cabecalho_mp3(dados[pos:pos + 4])
        if info is None:
            if not quadros:
                pos += 1
                continue
            break
        tamanho, duracao_ticks = info
        if tamanho < 4 or pos + tamanho > n:
            break
        # Antes do 1º quadro, confirma sincronismo do quadro seguinte quando há bytes suficientes
        if not quadros and pos + tamanho + 4 <= n:
            if _parsear_cabecalho_mp3(dados[pos + tamanho:pos + tamanho + 4]) is None:
                pos += 1
                continue
        acumulado_ticks += duracao_ticks
        quadros.append((pos, pos + tamanho, acumulado_ticks))
        pos += tamanho
    if quadros:
        offset = quadros[0][0]
    return offset, quadros


def _eh_espaco_ou_controle(ch: str) -> bool:
    code = ord(ch)
    return ch.isspace() or (0 <= code <= 8) or (11 <= code <= 12) or (14 <= code <= 31)


def _alinhar_sentenca_no_texto(texto: str, cursor: int, sentenca: str) -> Optional[int]:
    """Localiza `sentenca` imediatamente a partir de `cursor` em `texto` (ignorando diferenças
    de espaços e caracteres de controle removidos pelo edge_tts). Devolve o índice final em `texto`
    ou None se não casar com segurança (evita pular ou duplicar trechos).
    """
    alvo = [ch for ch in (sentenca or "") if not _eh_espaco_ou_controle(ch)]
    if not alvo:
        return None
    n = len(texto)
    j = cursor
    while j < n and _eh_espaco_ou_controle(texto[j]):
        j += 1
    k = 0
    while k < len(alvo) and j < n:
        if _eh_espaco_ou_controle(texto[j]):
            j += 1
            continue
        if texto[j] != alvo[k]:
            return None
        k += 1
        j += 1
    if k != len(alvo):
        return None
    return j


_TOLERANCIA_TICKS_MP3 = 1000.0  # 0,1 ms: absorve arredondamento de ticks por quadro sem avançar quadro extra


def _extrair_progresso_parcial(
    caminho_try: str, fronteiras: list, texto_restante: str, manter_id3: bool
) -> tuple:
    """Extrai o prefixo MP3 alinhado a fronteiras completas de frase e quadro MP3.
    Devolve `(bytes_mp3_validos, avancou_chars)`.
    """
    if not fronteiras or not caminho_try or not os.path.exists(caminho_try):
        return b"", 0
    try:
        dados = Path(caminho_try).read_bytes()
    except OSError:
        return b"", 0
    if not dados:
        return b"", 0

    offset_audio, quadros = _mapear_quadros_mp3(dados)
    if not quadros:
        return b"", 0

    total_ticks = quadros[-1][2]
    cursor = 0
    cursor_confirmado = 0
    corte_ticks = 0.0
    teto_ticks = None

    for sb in fronteiras:
        sb_offset = float(sb.get("offset", 0) or 0)
        sb_dur = float(sb.get("duration", 0) or 0)
        sb_text = sb.get("text") or ""
        sb_end = sb_offset + sb_dur
        if sb_dur <= 0 or sb_end > total_ticks + _TOLERANCIA_TICKS_MP3:
            if sb_offset >= corte_ticks:
                teto_ticks = sb_offset
            break
        novo_cursor = _alinhar_sentenca_no_texto(texto_restante, cursor, sb_text)
        if novo_cursor is None:
            if sb_offset >= corte_ticks:
                teto_ticks = sb_offset
            break
        cursor = novo_cursor
        cursor_confirmado = novo_cursor
        corte_ticks = sb_end

    if cursor_confirmado <= 0 or corte_ticks <= 0:
        return b"", 0

    idx_corte = None
    for i, (_ini, _fim, fim_ticks) in enumerate(quadros):
        if fim_ticks + _TOLERANCIA_TICKS_MP3 >= corte_ticks:
            idx_corte = i
            break
    if idx_corte is None:
        idx_corte = len(quadros) - 1
    if teto_ticks is not None and quadros[idx_corte][2] > teto_ticks + _TOLERANCIA_TICKS_MP3:
        if idx_corte > 0 and quadros[idx_corte - 1][2] + _TOLERANCIA_TICKS_MP3 >= corte_ticks:
            idx_corte -= 1

    byte_inicio = 0 if (manter_id3 and dados[:3] == b"ID3") else offset_audio
    byte_fim = quadros[idx_corte][1]
    if byte_fim <= byte_inicio:
        return b"", 0
    return dados[byte_inicio:byte_fim], cursor_confirmado


def _caminhos_parciais_edge(arquivo_saida: str) -> tuple:
    return (
        f"{arquivo_saida}.edge_part.mp3",
        f"{arquivo_saida}.edge_part.json",
        f"{arquivo_saida}.edge_try.mp3",
    )


def _chave_parcial_edge(texto: str, voz: str, velocidade: str, tom: str) -> str:
    bruto = f"{voz}\0{velocidade}\0{tom}\0{texto}".encode("utf-8")
    return hashlib.sha256(bruto).hexdigest()


def _limpar_parciais_edge(*caminhos: str) -> None:
    for caminho in caminhos:
        if not caminho:
            continue
        for sufixo in ("", ".tmp"):
            alvo = f"{caminho}{sufixo}"
            if os.path.exists(alvo):
                try:
                    os.remove(alvo)
                except OSError:
                    pass


def limpar_parciais_edge(arquivo_saida: str) -> None:
    """Remove arquivos sidecar temporários da retomada parcial Edge associados a `arquivo_saida`."""
    part_mp3, part_meta, try_mp3 = _caminhos_parciais_edge(arquivo_saida)
    _limpar_parciais_edge(part_mp3, part_meta, try_mp3, f"{arquivo_saida}.edge_tmp.mp3")


def _restante_sem_fala(texto: str) -> bool:
    """True quando `texto` não contém nenhum caractere alfanumérico (só espaços/pontuação/aspas)."""
    return not any(ch.isalnum() for ch in (texto or ""))


def _carregar_parcial_edge(part_mp3: str, part_meta: str, chave: str, texto_len: int) -> int:
    if not (os.path.exists(part_mp3) and os.path.exists(part_meta)):
        return 0
    try:
        meta = json.loads(Path(part_meta).read_text(encoding="utf-8"))
        if meta.get("chave") != chave:
            return 0
        bytes_mp3 = int(meta.get("bytes_mp3", 0))
        if bytes_mp3 <= 0:
            return 0
        tam_atual = os.path.getsize(part_mp3)
        if tam_atual < bytes_mp3:
            return 0
        if tam_atual > bytes_mp3:
            # Se um replace falhou após gravar o MP3 mas antes de atualizar o meta, descarta a sobra
            with open(part_mp3, "r+b") as f:
                f.truncate(bytes_mp3)
        offset_chars = int(meta.get("offset_chars", 0))
        if 0 < offset_chars <= texto_len:
            return offset_chars
    except Exception:
        pass
    return 0


def _salvar_parcial_edge(
    part_mp3: str, part_meta: str, chave: str, offset_chars: int, fatia: bytes
) -> bool:
    tmp_mp3 = f"{part_mp3}.tmp"
    tmp_meta = f"{part_meta}.tmp"
    anterior = b""
    trocou_mp3 = False
    try:
        anterior = Path(part_mp3).read_bytes() if os.path.exists(part_mp3) else b""
        novo_total = len(anterior) + len(fatia)
        Path(tmp_mp3).write_bytes(anterior + fatia)
        os.replace(tmp_mp3, part_mp3)
        trocou_mp3 = True

        Path(tmp_meta).write_text(
            json.dumps({
                "chave": chave,
                "offset_chars": int(offset_chars),
                "bytes_mp3": int(novo_total),
            }),
            encoding="utf-8",
        )
        os.replace(tmp_meta, part_meta)
        return True
    except Exception as e:
        if trocou_mp3 and os.path.exists(part_mp3):
            try:
                if not anterior:
                    os.remove(part_mp3)
                else:
                    with open(part_mp3, "r+b") as f:
                        f.truncate(len(anterior))
            except OSError:
                pass
        logger.warning(f"Não foi possível salvar progresso parcial Edge: {e}")
        return False
    finally:
        for sobra in (tmp_mp3, tmp_meta):
            if os.path.exists(sobra):
                try:
                    os.remove(sobra)
                except OSError:
                    pass


def _finalizar_audio_edge(
    arquivo_saida: str, part_mp3: Optional[str], try_mp3: Optional[str]
) -> bool:
    tmp_final = f"{arquivo_saida}.edge_tmp.mp3"
    try:
        tem_part = bool(part_mp3 and os.path.exists(part_mp3) and os.path.getsize(part_mp3) > 0)
        tem_try = bool(try_mp3 and os.path.exists(try_mp3) and os.path.getsize(try_mp3) > 0)
        if tem_part and tem_try:
            if not _concatenar_mp3_puro([part_mp3, try_mp3], tmp_final):
                return False
            os.replace(tmp_final, arquivo_saida)
        elif tem_part:
            if os.path.getsize(part_mp3) <= 500:
                return False
            os.replace(part_mp3, arquivo_saida)
        elif tem_try:
            if os.path.getsize(try_mp3) <= 500:
                return False
            os.replace(try_mp3, arquivo_saida)
        else:
            return False
        return os.path.exists(arquivo_saida) and os.path.getsize(arquivo_saida) > 500
    except Exception as e:
        logger.warning(f"Erro ao finalizar MP3 Edge {arquivo_saida}: {e}")
        return False
    finally:
        if os.path.exists(tmp_final):
            try:
                os.remove(tmp_final)
            except OSError:
                pass


async def _salvar_edge_com_vigia(communicate, arquivo_saida: str, sem_dados_s: float) -> None:
    """Grava o áudio do Edge TTS consumindo o stream, com vigia: se nenhum pedaço chegar em
    `sem_dados_s` segundos, levanta asyncio.TimeoutError. Registra eventos `SentenceBoundary`
    (retomada parcial E2b) ou `WordBoundary` (destaque por palavra E4) quando o respectivo
    coletor estiver ativo.
    """
    it = communicate.stream().__aiter__()
    fronteiras = _FRONTEIRAS_ATUAIS.get()
    palavras = _PALAVRAS_EDGE_ATUAIS.get()
    try:
        with open(arquivo_saida, "wb") as f:
            while True:
                try:
                    chunk = await asyncio.wait_for(it.__anext__(), timeout=sem_dados_s)
                except StopAsyncIteration:
                    break
                tipo = chunk.get("type")
                if tipo == "audio":
                    f.write(chunk["data"])
                elif tipo == "SentenceBoundary" and fronteiras is not None:
                    fronteiras.append(chunk)
                elif tipo == "WordBoundary" and palavras is not None:
                    offset_ticks = int(chunk.get("offset", 0) or 0)
                    duracao_ticks = int(chunk.get("duration", 0) or 0)
                    palavras.append({
                        "inicio_ms": max(0, offset_ticks // 10_000),
                        "fim_ms": max(0, (offset_ticks + duracao_ticks) // 10_000),
                        "texto": str(chunk.get("text") or ""),
                    })
    finally:
        try:
            await it.aclose()
        except Exception:  # gerador já encerrado
            pass


async def converter_tts_bloco(
    texto: str, voz: str, arquivo_saida: str,
    velocidade: str = "+0%", tom: str = "+0Hz", tentativas: int = _MAX_RETRIES,
    orcamento_retry=None,
) -> bool:
    """Sintetiza um bloco de texto com Edge TTS, com cache e retomada parcial por frase."""
    # Garante o diretório-pai (o job dir pode ser removido entre rodadas/processos → evita
    # "[Errno 2] No such file or directory" em livros grandes).
    try:
        _d = os.path.dirname(arquivo_saida)
        if _d:
            os.makedirs(_d, exist_ok=True)
    except Exception:
        pass
    part_mp3, part_meta, try_mp3 = _caminhos_parciais_edge(arquivo_saida)
    orcamento = orcamento_retry if orcamento_retry is not None else _ORCAMENTO_RETRY_ATUAL.get()

    async with _config.get_semaforo("edge"):
        engine_key = f"edge:{velocidade}:{tom}"
        palavras_coletor = _PALAVRAS_EDGE_ATUAIS.get()
        if CACHE.copy_to(texto, voz, engine_key, arquivo_saida):
            if palavras_coletor is not None:
                palavras_coletor[:] = CACHE.get_words(texto, voz, engine_key, arquivo_saida)
            _limpar_parciais_edge(part_mp3, part_meta, try_mp3)
            _mark_voice_valid(voz, velocidade, tom)
            return True

        chave_parcial = _chave_parcial_edge(texto, voz, velocidade, tom)
        offset_chars = _carregar_parcial_edge(part_mp3, part_meta, chave_parcial, len(texto))
        if offset_chars == 0:
            _limpar_parciais_edge(part_mp3, part_meta, try_mp3)
        texto_restante = texto[offset_chars:].lstrip() if offset_chars > 0 else texto

        def _tentar_finalizar_so_parcial() -> bool:
            nonlocal offset_chars, texto_restante
            if _finalizar_audio_edge(arquivo_saida, part_mp3, None):
                try:
                    CACHE.put_from_file(texto, voz, engine_key, arquivo_saida)
                except Exception:
                    pass
                _limpar_parciais_edge(part_mp3, part_meta, try_mp3)
                _mark_voice_valid(voz, velocidade, tom)
                return True
            _limpar_parciais_edge(part_mp3, part_meta, try_mp3)
            offset_chars = 0
            texto_restante = texto
            return False

        if offset_chars > 0 and _restante_sem_fala(texto_restante):
            if _tentar_finalizar_so_parcial():
                return True

        falhas_sem_progresso = 0

        def _registrar_progresso_parcial(fronteiras: list) -> int:
            nonlocal offset_chars, texto_restante
            if not fronteiras or not texto_restante:
                return 0
            fatia, avancou = _extrair_progresso_parcial(
                try_mp3, fronteiras, texto_restante, manter_id3=(offset_chars == 0)
            )
            if avancou <= 0 or not fatia:
                return 0
            inicio_restante = len(texto) - len(texto_restante)
            novo_offset = inicio_restante + avancou
            if not _salvar_parcial_edge(part_mp3, part_meta, chave_parcial, novo_offset, fatia):
                return 0
            offset_chars = novo_offset
            texto_restante = texto[offset_chars:].lstrip()
            _diagnostico_edge["retomadas_parciais"] += 1
            return avancou

        for tentativa in range(tentativas):
            if orcamento is not None and orcamento.esgotado():
                break
            if offset_chars > 0 and _restante_sem_fala(texto_restante):
                if _tentar_finalizar_so_parcial():
                    return True
            usar_ipv4 = _edge_usar_ipv4()
            fronteiras: list = []
            palavras_tentativa: Optional[list] = [] if palavras_coletor is not None else None
            token_fronteiras = None
            token_palavras = None
            avancou_parcial = 0
            try:
                await _config.wait_for_tts_slot("edge")
                if orcamento is not None and orcamento.esgotado():
                    break
                # Recria o diretório-pai imediatamente antes de escrever (fecha a janela de
                # corrida caso algo tenha removido o job dir após a espera/semáforo).
                _d = os.path.dirname(arquivo_saida)
                if _d:
                    os.makedirs(_d, exist_ok=True)
                _limpar_parciais_edge(try_mp3)
                connector = _criar_connector_edge(usar_ipv4)
                if usar_ipv4:
                    _diagnostico_edge["tentativas_ipv4"] += 1
                kwargs_edge = {"rate": velocidade, "pitch": tom}
                boundary_atual = _BOUNDARY_EDGE_ATUAL.get()
                if boundary_atual:
                    kwargs_edge["boundary"] = boundary_atual
                if connector is not None:
                    kwargs_edge["connector"] = connector
                communicate = edge_tts.Communicate(texto_restante, voz, **kwargs_edge)
                t_limite = timeout_para_texto(texto_restante)
                if orcamento is not None:
                    rest = orcamento.restante()
                    if rest <= 0:
                        break
                    t_limite = min(t_limite, rest)
                token_fronteiras = _FRONTEIRAS_ATUAIS.set(fronteiras)
                if palavras_tentativa is not None:
                    token_palavras = _PALAVRAS_EDGE_ATUAIS.set(palavras_tentativa)
                await asyncio.wait_for(
                    _salvar_edge_com_vigia(communicate, try_mp3, _EDGE_SEM_DADOS_S),
                    timeout=t_limite,
                )
                if _finalizar_audio_edge(
                    arquivo_saida, part_mp3 if offset_chars > 0 else None, try_mp3
                ):
                    # Numa retomada, os tempos da tentativa só cobrem o fim do áudio.
                    marcas = palavras_tentativa if offset_chars == 0 else None
                    if palavras_coletor is not None and marcas:
                        palavras_coletor[:] = marcas
                    try:
                        if CACHE.put_from_file(texto, voz, engine_key, arquivo_saida) and marcas:
                            CACHE.put_words(texto, voz, engine_key, arquivo_saida, marcas)
                    except Exception:
                        pass
                    _limpar_parciais_edge(part_mp3, part_meta, try_mp3)
                    if usar_ipv4:
                        _diagnostico_edge["sucessos_ipv4"] += 1
                        _ativar_edge_ipv4()
                    _mark_voice_valid(voz, velocidade, tom)
                    return True
                # Arquivo ausente ou pequeno demais: não é sucesso; conta como falha desta tentativa.
                _diagnostico_edge["arquivo_invalido"] += 1
                logger.warning(
                    f"Bloco {arquivo_saida} tentativa {tentativa + 1}/{tentativas}: "
                    f"arquivo ausente ou menor que 500 bytes"
                )
                delay = (2 ** falhas_sem_progresso) + random.uniform(0, 1)
                falhas_sem_progresso += 1
            except asyncio.CancelledError:
                _registrar_progresso_parcial(fronteiras)
                _limpar_parciais_edge(try_mp3)
                raise
            except asyncio.TimeoutError:
                _diagnostico_edge["timeouts"] += 1
                _diagnostico_edge["ultimo_erro"] = "TimeoutError"
                avancou_parcial = _registrar_progresso_parcial(fronteiras)
                if avancou_parcial > 0 and _restante_sem_fala(texto_restante):
                    if _tentar_finalizar_so_parcial():
                        return True
                    avancou_parcial = 0
                if avancou_parcial > 0:
                    falhas_sem_progresso = 0
                    delay = 0.25 + random.uniform(0, 0.25)
                    logger.info(
                        f"Timeout parcial bloco {arquivo_saida} ({tentativa + 1}/{tentativas}): "
                        f"mantidos {offset_chars}/{len(texto)} chars; faltam {len(texto_restante)}."
                    )
                else:
                    if not usar_ipv4:
                        _ativar_edge_ipv4()
                        logger.warning("Timeout no Edge TTS; ativando fallback temporário para IPv4.")
                    else:
                        _limpar_edge_ipv4()
                    logger.warning(f"Timeout bloco {arquivo_saida} ({tentativa + 1}/{tentativas})")
                    delay = (2 ** falhas_sem_progresso) + random.uniform(0, 1)
                    falhas_sem_progresso += 1
            except Exception as e:
                err = str(e).lower()
                is_rate_limit = "429" in err or "too many" in err or "rate" in err
                is_no_audio = type(e).__name__ == "NoAudioReceived"
                avancou_parcial = _registrar_progresso_parcial(fronteiras)
                if offset_chars > 0 and _restante_sem_fala(texto_restante) and (avancou_parcial > 0 or is_no_audio):
                    if _tentar_finalizar_so_parcial():
                        return True
                    avancou_parcial = 0
                if is_rate_limit:
                    _diagnostico_edge["rate_limits_429"] += 1
                    _diagnostico_edge["ultimo_erro"] = f"{type(e).__name__}: rate_limit"
                    delay = min(5.0 * (2 ** falhas_sem_progresso), 60.0) + random.uniform(0, 3)
                    falhas_sem_progresso += 1
                    logger.warning(
                        f"Rate-limit (429) bloco {arquivo_saida} "
                        f"({tentativa + 1}/{tentativas}), aguardando {delay:.0f}s"
                    )
                elif avancou_parcial > 0:
                    _diagnostico_edge["erros_conexao"] += 1
                    _diagnostico_edge["ultimo_erro"] = f"{type(e).__name__}: {str(e)[:100]}"
                    falhas_sem_progresso = 0
                    delay = 0.25 + random.uniform(0, 0.25)
                    logger.info(
                        f"Falha parcial bloco {arquivo_saida} ({tentativa + 1}/{tentativas}): "
                        f"mantidos {offset_chars}/{len(texto)} chars; faltam {len(texto_restante)}."
                    )
                else:
                    _diagnostico_edge["erros_conexao"] += 1
                    _diagnostico_edge["ultimo_erro"] = f"{type(e).__name__}: {str(e)[:100]}"
                    if not usar_ipv4:
                        _ativar_edge_ipv4()
                        logger.warning(
                            f"Erro de conexão no Edge TTS ({type(e).__name__}); "
                            "ativando fallback temporário para IPv4."
                        )
                    else:
                        _limpar_edge_ipv4()
                    delay = (2 ** falhas_sem_progresso) + random.uniform(0, 1)
                    falhas_sem_progresso += 1
                    logger.warning(f"Bloco {arquivo_saida} tentativa {tentativa + 1}/{tentativas}: {e}")
            finally:
                if token_palavras is not None:
                    _PALAVRAS_EDGE_ATUAIS.reset(token_palavras)
                if token_fronteiras is not None:
                    _FRONTEIRAS_ATUAIS.reset(token_fronteiras)
                _limpar_parciais_edge(try_mp3)

            if tentativa < tentativas - 1:
                if orcamento is not None:
                    rest = orcamento.restante()
                    if rest <= 0:
                        break
                    delay = min(delay, rest)
                await asyncio.sleep(delay)

        return False


# Vozes pt-BR do Paradee (ids kokoro-*). RN-1 do PLANO_MELHORIAS_V6: os ids
# "kokoro-pf-dora/pm-alex" NÃO carregam "-pt-" nem sufixo "-pt" — a heurística de
# string abaixo não os detectaria e a normalização cairia em "en" (números/datas lidos em
# inglês). Lista explícita = mesma regra do lang explícito por voz no lado Kotlin.
_KOKORO_VOZES_PT = frozenset({
    "kokoro-pf-dora", "kokoro-pm-alex",
})
_KOKORO_VOZES_ES = frozenset({"kokoro-em-alex"})
_POCKET_VOZES_PT = frozenset({"pocket-ptbr-rafael"})
_POCKET_VOZES_ES = frozenset({"pocket-es-lola"})

_IDIOMAS_DE_VOZ = ("pt", "en", "es")
# Locale no começo do id: "pt-BR-FranciscaNeural" (Edge), "en_us..." (Android).
_PREFIXO_DE_LOCALE = re.compile(r"^([a-z]{2})[-_]", re.IGNORECASE)


def _idioma_local_fixo(voz: str) -> str | None:
    """Idioma de vozes locais que o próprio id declara (listas, prefixos de motor, piper-<locale>,
    sufixo "-pt"). None quando o id não diz nada."""
    if voz in _POCKET_VOZES_PT or voz in _KOKORO_VOZES_PT:
        return "pt"
    if voz in _POCKET_VOZES_ES or voz in _KOKORO_VOZES_ES:
        return "es"
    # Sufixo "-pt" no id da voz (ou da voz dentro do pacote): supertonic-f1-pt, mms-por::main-pt,
    # pocket-pt-x. Vem antes do "pocket-/kokoro-" → inglês, que sem isso engoliria as pt desconhecidas.
    alvo = voz.split("::")[-1].lower()
    if "-pt-" in alvo or alvo.endswith("-pt"):
        return "pt"
    if voz.startswith(("pocket-", "kokoro-")):
        return "en"
    if voz.startswith("tinyvoca-"):
        return "pt"
    if voz.startswith("kitten-"):
        # kitten-<tamanho>-<idioma>-<voz>: o idioma é a 3ª parte; sem ela, inglês (como antes).
        partes = voz.split("-")
        return partes[2] if len(partes) > 2 and partes[2] in ("pt", "es") else "en"
    if voz.startswith("moss-ptbr-"):
        return "pt"
    if voz.startswith("zonos3-"):
        # zonos3-<idioma>-<nome>: o idioma é a 2ª parte (pt, en ou es); sem ela, o do livro.
        partes = voz.split("-")
        return partes[1] if len(partes) > 1 and partes[1] in _IDIOMAS_DE_VOZ else None
    if voz.startswith("pokka-"):
        # pokka-<pacote>-<idioma>-<nome>: o idioma é a 3ª parte (pt, en ou es); sem ela, o do livro.
        partes = voz.split("-")
        return partes[2] if len(partes) > 2 and partes[2] in _IDIOMAS_DE_VOZ else None
    if voz.startswith("neutts-"):
        # neutts-pt-*, neutts-en-*, neutts-es-*, neutts-clone-<uuid>
        partes = voz.split("-")
        return partes[1] if len(partes) > 1 and partes[1] in _IDIOMAS_DE_VOZ else "pt"
    if voz.startswith("phonon-"):
        # phonon-ptbr-* (pacote multilíngue), phonon-pt-* (pacote só em português), phonon-en-*, phonon-es-*:
        # o idioma vem do id da voz; phonon-pt-* é português de forma explícita.
        return {"ptbr": "pt", "pt": "pt", "en": "en", "es": "es"}.get(voz.split("-")[1], "pt")
    if voz.startswith("piper-"):
        # piper-<locale>-<modelo>, ex.: piper-ptbr-razo, piper-enus-ljspeech-medium.
        locale = voz[len("piper-"):].split("-")[0][:2].lower()
        return locale if locale in _IDIOMAS_DE_VOZ else "en"
    return None


def _idioma_do_prefixo(voz: str) -> str | None:
    """Idioma do locale no começo do id (Edge "xx-YY-...", Android "android::<pacote>::<locale>...").
    Locale fora de pt/en/es vira "en", como antes. None sem locale."""
    alvo = voz
    if voz.startswith("android::"):
        partes = voz.split("::", 2)
        if len(partes) < 3:
            return None
        alvo = partes[2]
    casamento = _PREFIXO_DE_LOCALE.match(alvo)
    if not casamento:
        return None
    codigo = casamento.group(1).lower()
    return codigo if codigo in _IDIOMAS_DE_VOZ else "en"


def idioma_da_fala(voz: str) -> str:
    """Idioma de normalização da voz ("pt", "en" ou "es"). Ordem: idioma que o id declara; senão, o do
    livro (vozes multilíngues: Gemini, ElevenLabs, OpenRouter, Supertonic, Edge Multilingual); senão "pt"."""
    fixo = _idioma_local_fixo(voz)
    if fixo:
        return fixo
    livro = idioma_do_livro()
    if "::" in voz and not voz.startswith("android::"):
        # Pacote importado sem "-pt" (o BYOMManager põe o sufixo quando o manifesto declara pt-*): não é pt.
        return "es" if livro == "es" else "en"
    prefixo = _idioma_do_prefixo(voz)
    if "Multilingual" in voz:
        return livro or prefixo or "pt"
    return prefixo or livro or "pt"


def _motivo_eh_chave_elevenlabs(motivo: str) -> bool:
    """Motivo da ponte ElevenLabs que indica chave recusada (HTTP 401/403) ou ausente.
    Cota esgotada também volta como 401, mas não é problema de chave: fica de fora (segue o retry)."""
    m = (motivo or "").lower()
    if "quota" in m:
        return False
    return "http 401" in m or "http 403" in m or "chave elevenlabs ausente" in m


def _motivo_eh_config_openai(motivo: str) -> bool:
    """Motivo da ponte OpenAI-compatível que indica erro permanente de configuração ou chave."""
    m = (motivo or "").lower()
    if "quota" in m:
        return False
    return (
        "http 401" in m
        or "http 403" in m
        or "url ausente" in m
        or "url invalida" in m
        or "http apenas rede local" in m
    )


def _motivo_eh_config_azure(motivo: str) -> bool:
    """Motivo da ponte Azure Speech que indica chave ou região inválida/ausente."""
    m = (motivo or "").lower()
    if "quota" in m:
        return False
    return (
        "http 401" in m
        or "http 403" in m
        or "chave ausente" in m
        or "regiao ausente" in m
        or "regiao invalida" in m
    )


def numeros_soltos_para_voz(voz: str) -> bool:
    """Vozes que precisam dos números soltos por extenso: o tokenizador do Pocket não lê dígitos e o
    Supertonic lê mal ("99", "500"). A leitura guiada já faz o mesmo (TtsSynthesizer.kt), então o
    audiobook soa igual à leitura guiada."""
    return voz.startswith(("pocket-", "supertonic-"))


# Vozes que leem travessão no início do trecho como ruído ou abrem o áudio com vazio. Única lista da regra:
# converter_tts_auto e a revisão de normalização (audiobook_android) usam voz_sem_travessoes.
_PREFIXOS_SEM_TRAVESSOES = (
    "pocket-", "piper-", "phonon-", "moss-ptbr-", "neutts-", "tinyvoca-", "kitten-", "zonos3-", "pokka-",
)


def voz_sem_travessoes(voz: str) -> bool:
    """Se o texto vai para a voz sem travessões (sem_travessoes=True na normalização)."""
    return voz.startswith(_PREFIXOS_SEM_TRAVESSOES) or voz in VOZES_PARADEE


def modelo_da_voz(voz: str) -> str:
    """Pacote que o motor carrega para a voz, nos motores com dois pacotes e um modelo por vez na memória
    (Phonon e Pokka). Vazio nos demais. Os ids são os de PhononVozes.kt e PokkaVozes.kt: mudam juntos."""
    if voz.startswith("phonon-"):
        return "phonon-40m-pt" if voz.startswith("phonon-pt-") else "phonon-40m"
    if voz.startswith("pokka-"):
        return "-".join(voz.split("-")[:2])
    return ""


def motor_da_voz(voz: str) -> str:
    """Motor que converter_tts_auto usa para a voz: android, onnx, elevenlabs, pocket, kokoro,
    openrouter, gemini ou edge (default). Única fonte da classificação por voz."""
    if voz.startswith("android::"):
        return "android"
    if voz.startswith("supertonic-"):
        return "onnx"
    if voz.startswith("elevenlabs-"):
        return "elevenlabs"
    if voz.startswith("openai-"):
        return "openai"
    if voz.startswith("azure-"):
        return "azure"
    if voz.startswith("pocket-"):
        return "pocket"
    if voz.startswith("moss-ptbr-"):
        return "moss"
    if voz.startswith("zonos3-"):
        return "zonos"
    if voz.startswith("pokka-"):
        return "pokka"
    if voz.startswith("neutts-"):
        return "neutts"
    if voz.startswith("phonon-"):
        return "phonon"
    if voz.startswith(("kokoro-", "tinyvoca-", "kitten-")):
        # Tiny-Voca e KittenTTS 2: mesma ponte Kotlin do kokoro, que delega ao processo isolado.
        return "kokoro"
    if "::" in voz:
        # Voz de pacote local (BYOM da V6 Parte B, "byom-*", OU um pacote de 1ª classe que
        # reaproveita o mesmo formato, como o MMS-TTS da Parte A, "mms-por") — mesma ponte
        # Kotlin do kokoro (KokoroSynthBridge já é genérica por voiceId; o motor Kotlin resolve
        # o pacote/arquitetura internamente). "android::" já foi tratado acima, então qualquer
        # "::" que sobra até aqui é sempre um pacote local, nunca um motor de nuvem.
        return "kokoro"
    if voz.startswith("openrouter-"):
        return "openrouter"
    if voz in {v for cat in _config.GEMINI_VOICES.values() for v in cat.values()}:
        return "gemini"
    return "edge"


async def converter_tts_auto(
    texto: str, voz: str, arquivo_saida: str,
    velocidade: str = "+0%", tom: str = "+0Hz", *, aplicar_pronuncias: bool = True, ajustes=()
) -> bool:
    """Dispatcher Edge/Gemini/ONNX conforme a voz selecionada (Auto-Routing)."""
    # Garante o diretório-pai do arquivo de saída (job dir pode ter sumido entre rodadas).
    try:
        _d = os.path.dirname(arquivo_saida)
        if _d:
            os.makedirs(_d, exist_ok=True)
    except Exception:
        pass
    voz = migrar_voz_kokoro_removida(voz)
    if aplicar_pronuncias:
        texto = _pronuncias.aplicar(texto)  # antes de normalizar
    texto = _normalizar_texto(
        texto,
        idioma=idioma_da_fala(voz),
        # Pocket e Supertonic: números soltos por extenso (ver numeros_soltos_para_voz).
        numeros_soltos=numeros_soltos_para_voz(voz),
        # Travessão/hífen no início abre o áudio com vazio + som avulso no Pocket e no Piper (ver voz_sem_travessoes).
        sem_travessoes=voz_sem_travessoes(voz),
    )
    motor = motor_da_voz(voz)

    if motor == "android":
        # A síntese Android (voz nativa instalada no aparelho) é delegada ao motor Kotlin via
        # AndroidSynthBridge — o TextToSpeech do Android precisa rodar numa thread com Looper,
        # que o Chaquopy não tem; o lado Kotlin cuida disso internamente.
        # As pontes Kotlin são síncronas (bloqueiam até o fim da síntese). Para não travar o event
        # loop (batimento e "Tempo" congelados), rodam numa thread de worker via to_thread.
        try:
            from com.jonjonesbr.audiobookgen.tts import AndroidSynthBridge
            ok = bool(await asyncio.to_thread(AndroidSynthBridge.synthesize, texto, voz, arquivo_saida))
            if not ok:
                logger.warning(f"[TTS] Motor Android (Kotlin) falhou para voz '{voz}'.")
            return ok
        except Exception as e:
            logger.error(f"Erro na síntese Android via ponte Kotlin: {e}")
            return False

    if motor == "onnx":
        # A síntese ONNX (Supertonic) é delegada ao motor Kotlin via OnnxSynthBridge.
        # O caminho Python (local_tts) dependia do módulo `onnxruntime`, indisponível no
        # Chaquopy → falhava ("No module named 'onnxruntime'"). O motor Kotlin já funciona
        # e roda o Supertonic no processo isolado. Escreve um WAV.
        try:
            from com.jonjonesbr.audiobookgen.tts import OnnxSynthBridge
            sintetizar = OnnxSynthBridge.synthesizeWithSettings if ajustes else OnnxSynthBridge.synthesize
            ok = bool(await asyncio.to_thread(sintetizar, texto, voz, arquivo_saida, *ajustes))
            if not ok:
                logger.warning(
                    f"[TTS] Motor ONNX (Kotlin) falhou para voz '{voz}'. "
                    f"Verifique se o modelo foi baixado em Configurações → Vozes Offline."
                )
            return ok
        except Exception as e:
            logger.error(f"Erro na síntese ONNX via ponte Kotlin: {e}")
            return False

    if motor == "kokoro":
        # A síntese Kokoro (Sherpa-ONNX local, processo isolado :sherpa) é delegada ao motor
        # Kotlin via KokoroSynthBridge — mesmo fluxo do Supertonic (onnx): o motor Kotlin roda
        # a síntese no processo isolado e escreve um WAV por chunk.
        try:
            from com.jonjonesbr.audiobookgen.tts import KokoroSynthBridge
            ok = bool(await asyncio.to_thread(KokoroSynthBridge.synthesize, texto, voz, arquivo_saida))
            if not ok:
                logger.warning(
                    f"[TTS] Motor Kokoro (Kotlin) falhou para voz '{voz}'. "
                    f"Verifique se o modelo foi baixado em Configurações → Vozes Offline."
                )
            return ok
        except Exception as e:
            logger.error(f"Erro na síntese Kokoro via ponte Kotlin: {e}")
            return False

    if motor == "pocket":
        # A conversão de audiobook usa a mesma sessão Pocket isolada e o cache Kotlin da
        # leitura guiada, sem carregar os pesos ONNX pelo Chaquopy/Python.
        try:
            from com.jonjonesbr.audiobookgen.tts import PocketSynthBridge
            sintetizar = PocketSynthBridge.synthesizeWithSettings if ajustes else PocketSynthBridge.synthesize
            ok = bool(await asyncio.to_thread(sintetizar, texto, voz, arquivo_saida, *ajustes))
            if not ok:
                logger.warning(
                    f"[TTS] Pocket TTS falhou para '{voz}'. "
                    "Verifique se o pacote do idioma foi baixado em Vozes Offline."
                )
            return ok
        except Exception as e:
            logger.error(f"Erro na síntese Pocket via ponte Kotlin: {e}")
            return False

    if motor == "moss":
        try:
            from com.jonjonesbr.audiobookgen.tts import MossSynthBridge
            ok = bool(await asyncio.to_thread(MossSynthBridge.synthesize, texto, voz, arquivo_saida))
            if not ok:
                logger.warning(f"[TTS] MOSS falhou para '{voz}'. Verifique se o pacote MOSS foi baixado.")
            return ok
        except Exception as e:
            logger.error(f"Erro na síntese MOSS via ponte Kotlin: {e}")
            return False

    if motor == "zonos":
        try:
            from com.jonjonesbr.audiobookgen.tts import ZonosSynthBridge
            ok = bool(await asyncio.to_thread(ZonosSynthBridge.synthesize, texto, voz, arquivo_saida))
            if not ok:
                logger.warning(f"[TTS] ZONOS3-Mini falhou para '{voz}'. Verifique se o pacote ZONOS3-Mini foi baixado.")
            return ok
        except Exception as e:
            logger.error(f"Erro na síntese ZONOS3-Mini via ponte Kotlin: {e}")
            return False

    if motor == "pokka":
        try:
            from com.jonjonesbr.audiobookgen.tts import PokkaSynthBridge
            ok = bool(await asyncio.to_thread(PokkaSynthBridge.synthesize, texto, voz, arquivo_saida))
            if not ok:
                logger.warning(f"[TTS] Pokka falhou para '{voz}'. Verifique se o pacote Pokka foi baixado.")
            return ok
        except Exception as e:
            logger.error(f"Erro na síntese Pokka via ponte Kotlin: {e}")
            return False

    if motor == "neutts":
        try:
            from com.jonjonesbr.audiobookgen.tts import NeuTtsSynthBridge
            ok = bool(await asyncio.to_thread(NeuTtsSynthBridge.synthesize, texto, voz, arquivo_saida))
            if not ok:
                logger.warning(f"[TTS] NeuTTS falhou para '{voz}'. Verifique se o pacote NeuTTS foi baixado.")
            return ok
        except Exception as e:
            logger.error(f"Erro na síntese NeuTTS via ponte Kotlin: {e}")
            return False

    if motor == "phonon":
        # Mesmo caminho do Pocket: sessão Phonon isolada (:phonon) e cache Kotlin compartilhado
        # com a leitura guiada; nada de pesos carregados pelo Chaquopy.
        try:
            from com.jonjonesbr.audiobookgen.tts import PhononSynthBridge
            ok = bool(await asyncio.to_thread(PhononSynthBridge.synthesize, texto, voz, arquivo_saida))
            if not ok:
                logger.warning(
                    f"[TTS] Phonon falhou para '{voz}'. "
                    "Verifique se o pacote Phonon foi baixado em Vozes Offline."
                )
            return ok
        except Exception as e:
            logger.error(f"Erro na síntese Phonon via ponte Kotlin: {e}")
            return False

    if motor == "elevenlabs":
        # A síntese ElevenLabs (API oficial, chave própria do usuário) é delegada ao motor
        # Kotlin via ElevenLabsSynthBridge — chamada HTTP simples, sem depender de nenhum
        # pacote pip novo no Chaquopy. Escreve um MP3.
        try:
            from com.jonjonesbr.audiobookgen.tts import ElevenLabsSynthBridge
            erro = await asyncio.to_thread(
                ElevenLabsSynthBridge.synthesizeComMotivo, texto, voz, arquivo_saida
            )
            if erro is None:
                return True
            motivo = str(erro).strip() or "motivo desconhecido"
            logger.warning(
                f"[TTS] Motor ElevenLabs (Kotlin) falhou para voz '{voz}': {motivo}"
            )
            if _motivo_eh_chave_elevenlabs(motivo):
                raise ErroDeChave(
                    f"ElevenLabs: chave recusada ou ausente ({motivo[:200]}). "
                    "Revise a chave salva nas configurações."
                )
            return False
        except ErroDeChave:
            raise
        except Exception as e:
            logger.error(f"Erro na síntese ElevenLabs via ponte Kotlin: {e}")
            return False

    if motor == "openai":
        try:
            from com.jonjonesbr.audiobookgen.tts import OpenAiCompatibleSynthBridge
            erro = await asyncio.to_thread(
                OpenAiCompatibleSynthBridge.synthesizeComMotivo, texto, voz, arquivo_saida
            )
            if erro is None:
                return True
            motivo = str(erro).strip() or "motivo desconhecido"
            logger.warning(
                f"[TTS] Motor OpenAI-compatível (Kotlin) falhou para voz '{voz}': {motivo}"
            )
            if _motivo_eh_config_openai(motivo):
                raise ErroDeChave(
                    f"OpenAI TTS: configuração ou chave recusada ({motivo[:200]}). "
                    "Revise a URL e a chave nas configurações."
                )
            return False
        except ErroDeChave:
            raise
        except Exception as e:
            logger.error(f"Erro na síntese OpenAI-compatível via ponte Kotlin: {e}")
            return False

    if motor == "azure":
        try:
            from com.jonjonesbr.audiobookgen.tts import AzureSpeechSynthBridge
            erro = await asyncio.to_thread(
                AzureSpeechSynthBridge.synthesizeComMotivo, texto, voz, arquivo_saida
            )
            if erro is None:
                return True
            motivo = str(erro).strip() or "motivo desconhecido"
            logger.warning(
                f"[TTS] Motor Azure Speech (Kotlin) falhou para voz '{voz}': {motivo}"
            )
            if _motivo_eh_config_azure(motivo):
                raise ErroDeChave(
                    f"Azure Speech: chave ou região recusada ({motivo[:200]}). "
                    "Revise a chave e a região nas configurações."
                )
            return False
        except ErroDeChave:
            raise
        except Exception as e:
            logger.error(f"Erro na síntese Azure Speech via ponte Kotlin: {e}")
            return False

    if motor == "gemini":
        from gemini_tts import KeyManager, GeminiTTSClient
        km = KeyManager(list(_config.GEMINI_API_KEYS))
        if not km.has_keys:
            logger.warning("Gemini sem chaves. Usando Edge TTS como fallback.")
            return await converter_tts_bloco(texto, voz, arquivo_saida, velocidade, tom)

        # synth_chunk sempre salva WAV (PCM 24000Hz, mono, 16-bit).
        # Quando FFmpeg está no PATH, converte para MP3; no Android (sem FFmpeg),
        # grava direto em arquivo_saida (MediaPlayer detecta WAV pelo cabeçalho "RIFF").
        voz_gemini     = voz if "-" not in voz else _config.CONFIG.get("voz_gemini", "Enceladus")
        speaking_rate  = _config.CONFIG.get("gemini_speaking_rate", 0.85)
        tem_ffmpeg     = _binario_disponivel("ffmpeg")
        destino_synth  = (arquivo_saida.rsplit(".", 1)[0] + "_gem.wav") if tem_ffmpeg else arquivo_saida

        async with _config.get_semaforo("gemini"):
            sess = _obter_sessao_http("gemini", 120)
            async with GeminiTTSClient(
                km, _config.MODELOS_GEMINI,
                speaking_rate=speaking_rate, enable_ssml=False, session=sess,
            ) as client:
                await _config.wait_for_tts_slot("gemini")
                ok = await client.synth_chunk(texto, voz_gemini, destino_synth)
        if not ok:
            return False
        if not tem_ffmpeg:
            return True

        # Tenta FFmpeg WAV->MP3
        sucesso = await executar_ffmpeg(
            "-y", "-i", destino_synth,
            "-c:a", "libmp3lame", "-q:a", "2", arquivo_saida,
        )
        if sucesso:
            try:
                os.remove(destino_synth)
            except OSError:
                pass
            return True

        # FFmpeg falhou: move WAV como-está (MediaPlayer lê pelo magic bytes)
        logger.warning("FFmpeg indisponível: arquivo Gemini será WAV salvo como .mp3.")
        try:
            shutil.move(destino_synth, arquivo_saida)
            return True
        except Exception as _e:
            logger.error(f"Erro ao mover áudio Gemini: {_e}")
            return False

    if motor == "openrouter":
        from openrouter_tts import KeyManager, OpenRouterTTSClient, extrair_modelo_voz
        km = KeyManager(list(_config.OPENROUTER_API_KEYS))
        if not km.has_keys:
            logger.warning("OpenRouter sem chaves. Usando Edge TTS como fallback.")
            return await converter_tts_bloco(texto, voz, arquivo_saida, velocidade, tom)

        model, voice_name = extrair_modelo_voz(voz)
        speed_val = _config.CONFIG.get("openrouter_speed", 1.0)
        http_referer = _config.CONFIG.get("openrouter_referer", "")
        x_title = _config.CONFIG.get("openrouter_title", "LylyReader")

        tem_ffmpeg = _binario_disponivel("ffmpeg")
        destino_synth = (arquivo_saida.rsplit(".", 1)[0] + "_or.wav") if tem_ffmpeg else arquivo_saida

        async with _config.get_semaforo("openrouter"):
            sess = _obter_sessao_http("openrouter", 180)
            async with OpenRouterTTSClient(
                km, model=model, voice=voice_name,
                speed=speed_val, http_referer=http_referer, x_title=x_title, session=sess,
            ) as client:
                await _config.wait_for_tts_slot("openrouter")
                ok = await client.synth_chunk(texto, destino_synth)
        if not ok:
            return False
        if not tem_ffmpeg:
            return True

        sucesso = await executar_ffmpeg(
            "-y", "-i", destino_synth,
            "-c:a", "libmp3lame", "-q:a", "2", arquivo_saida,
        )
        if sucesso:
            try:
                os.remove(destino_synth)
            except OSError:
                pass
            return True

        logger.warning("FFmpeg indisponível: arquivo OpenRouter será WAV salvo como .mp3.")
        try:
            shutil.move(destino_synth, arquivo_saida)
            return True
        except Exception as _e:
            logger.error(f"Erro ao mover áudio OpenRouter: {_e}")
            return False

    return await converter_tts_bloco(texto, voz, arquivo_saida, velocidade, tom)


async def validar_voz_tts(voz: str, velocidade: str = "+0%", tom: str = "+0Hz") -> bool:
    # A validação prévia às vezes causava falsos positivos ou lentidão excessiva.
    # Retornamos True direto para deixar a síntese real tratar a conexão e evitar
    # que o app fique travado no "Testando motor de voz".
    return True


async def executar_ffmpeg(*args) -> bool:
    if not _binario_disponivel("ffmpeg"):
        return False
    try:
        proc = await asyncio.create_subprocess_exec(
            "ffmpeg", *args,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )
        _, stderr = await proc.communicate()
        if proc.returncode != 0:
            logger.error(f"ffmpeg erro: {stderr.decode(errors='ignore')[-500:]}")
            return False
        return True
    except FileNotFoundError:
        logger.error("ffmpeg não encontrado no PATH do dispositivo.")
        return False
    except Exception as e:
        logger.error(f"Erro ffmpeg: {e}")
        return False


async def obter_duracao_ffprobe(caminho: str) -> float:
    if _binario_disponivel("ffprobe"):
        try:
            proc = await asyncio.create_subprocess_exec(
                "ffprobe", "-v", "quiet",
                "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1",
                caminho,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.PIPE,
            )
            stdout, _ = await proc.communicate()
            return float(stdout.decode().strip())
        except Exception as e:
            # No Android não há ffprobe: o tempo do audiobook aparecia sempre como "0s". Plano B: mutagen (já embutido).
            logger.warning(f"ffprobe indisponível ({e}); usando mutagen")
    # WAV disfarçado de .mp3 (motor local/Gemini sem FFmpeg): o mutagen não lê, então usa o cabeçalho.
    if _is_wav(caminho):
        return _duracao_wav(caminho)
    try:
        return float(MP3(caminho).info.length)
    except Exception as e:
        logger.error(f"duração via mutagen falhou: {e}")
        return 0.0


async def agrupar_blocos_por_limite(
    arquivos: list, limite_bytes: int = None, limite_segundos: float = None
) -> list:
    grupos = [[]]
    acumulado = 0.0
    for arq in arquivos:
        if not os.path.exists(arq):
            continue
        if limite_bytes:
            valor = os.path.getsize(arq)
            limite = limite_bytes
        elif limite_segundos:
            valor = await obter_duracao_ffprobe(arq)
            limite = limite_segundos
        else:
            grupos[0].append(arq)
            continue
        if acumulado + valor > limite and grupos[-1]:
            grupos.append([])
            acumulado = 0
        grupos[-1].append(arq)
        acumulado += valor
    return [g for g in grupos if g]


def _escapar_caminho_ffmpeg(caminho: str) -> str:
    """Escapa o caminho para o formato 'file' do concat demuxer do FFmpeg."""
    # No Windows, converte barras invertidas e escapa aspas simples
    return caminho.replace("\\", "/").replace("'", "\\'")


async def _concatenar_lista(arquivos: list, saida: str, estrito: bool = False) -> bool:
    """
    Tenta concatenar via FFmpeg (preferencial); cai para Python puro se
    FFmpeg não estiver disponível (caso do Android sem FFmpeg instalado).
    """
    ffmpeg_tentado = False
    if _binario_disponivel("ffmpeg"):
        list_file = saida + ".list.txt"
        try:
            with open(list_file, "w", encoding="utf-8") as f:
                for arq in arquivos:
                    caminho = _escapar_caminho_ffmpeg(os.path.abspath(arq))
                    f.write(f"file '{caminho}'\n")

            ffmpeg_tentado = True
            ok = await executar_ffmpeg(
                "-y", "-f", "concat", "-safe", "0",
                "-i", list_file, "-c", "copy", saida,
            )
            if ok:
                return True

            logger.warning("concat -c copy falhou; tentando com re-encoding...")
            ok = await executar_ffmpeg(
                "-y", "-f", "concat", "-safe", "0",
                "-i", list_file,
                "-c:a", "libmp3lame", "-q:a", "2", saida,
            )
            if ok:
                return True

        except Exception as e:
            logger.warning(f"FFmpeg indisponível ou com erro: {e}")
        finally:
            if os.path.exists(list_file):
                try:
                    os.remove(list_file)
                except OSError:
                    pass

    # Fallback final: concatenação MP3 em Python puro (funciona no Android)
    if ffmpeg_tentado:
        logger.info("Usando concatenação MP3 Python puro (FFmpeg indisponível).")
    if estrito:
        return await asyncio.to_thread(_concatenar_mp3_puro, arquivos, saida, True)
    return await asyncio.to_thread(_concatenar_mp3_puro, arquivos, saida)


async def concatenar_grupo(
    arquivos: list, saida: str, on_progress: Optional[Callable[[float], None]] = None,
    cancelado: Optional[Callable[[], bool]] = None, estrito: bool = False,
) -> bool:
    """`on_progress(fracao)` (0..1) informa o andamento. Em listas grandes, os lotes ocupam 0..0.9
    e a junção final o restante; em listas pequenas só há o 1.0 ao fim.
    `cancelado()` é consultado antes de cada lote: se devolver True, levanta JuncaoCancelada.
    `estrito=True` propaga validação rígida de todos os arquivos para a junção."""
    if cancelado and cancelado():
        raise JuncaoCancelada()
    if not arquivos:
        return False
    if len(arquivos) == 1:
        if estrito:
            arq = arquivos[0]
            try:
                if _is_wav(arq):
                    itens, fmt = _varrer_wav_puro([arq], estrito=True)
                    if not itens or fmt is None:
                        return False
                else:
                    with open(arq, "rb") as f:
                        if os.fstat(f.fileno()).st_size <= _offset_mp3_aberto(f):
                            return False
            except OSError:
                return False
        # copyfile (não copy2): o Android bloqueia copiar xattr/metadados (SELinux) no
        # filesDir do app → copy2 lançava PermissionError em _copyxattr.
        shutil.copyfile(arquivos[0], saida)
        if on_progress:
            on_progress(1.0)
        return True

    # Para listas pequenas, concatena diretamente
    if len(arquivos) <= _CONCAT_BATCH_SIZE:
        ok = await _concatenar_lista(arquivos, saida, estrito=estrito)
        if ok and on_progress:
            on_progress(1.0)
        return ok

    # Para listas grandes (ebooks longos), concatenação hierárquica em lotes.
    # Divide a lista em lotes, concatena cada lote num arquivo temporário,
    # depois concatena os temporários - processo se repete recursivamente
    # até caber num único lote.
    lotes = [
        arquivos[i:i + _CONCAT_BATCH_SIZE]
        for i in range(0, len(arquivos), _CONCAT_BATCH_SIZE)
    ]
    temp_dir = str(Path(saida).parent)
    nome_base = Path(saida).name
    lote_files: List[str] = []
    fracao_lotes = 0.9  # o restante (10%) é a junção final dos lotes
    try:
        for idx, lote in enumerate(lotes):
            if cancelado and cancelado():
                raise JuncaoCancelada()
            f_lote = os.path.join(temp_dir, f"_lote{idx}_{nome_base}")
            ok = await _concatenar_lista(lote, f_lote, estrito=estrito)
            if not ok:
                return False
            lote_files.append(f_lote)
            if on_progress:
                on_progress(fracao_lotes * (idx + 1) / len(lotes))
        # Recursão: permite listas com qualquer número de arquivos. Seu progresso é
        # reescalado para a faixa final (0.9..1.0).
        sub_progresso = (
            (lambda f: on_progress(fracao_lotes + (1.0 - fracao_lotes) * f)) if on_progress else None
        )
        return await concatenar_grupo(lote_files, saida, sub_progresso, cancelado, estrito=estrito)
    finally:
        for f in lote_files:
            if os.path.exists(f):
                try:
                    os.remove(f)
                except OSError:
                    pass


def _gravar_pausa(out, formato, quadro, ms, cache):
    """Escreve pausas sem criar arquivos. Mantém até quatro durações de até 64 KiB cada."""
    if ms in cache:
        out.write(cache[ms])
        return
    if formato:
        taxa, canais, bits = formato
        unidade = b'\0'
        quantidade = _amostras_silencio(ms, taxa) * (canais * bits // 8)
    elif quadro:
        unidade, duracao = quadro
        quantidade = _quadros_silencio(ms, duracao)
    else:
        raise ValueError("Formato de áudio sem silêncio conhecido")
    por_bloco = 65536 // len(unidade)
    if quantidade > por_bloco:
        bloco = unidade * por_bloco
        inteiros, resto = divmod(quantidade, por_bloco)
        for _ in range(inteiros):
            out.write(bloco)
        out.write(unidade * resto)
    else:
        dados = unidade * quantidade
        if len(cache) < 4:
            cache[ms] = dados
        out.write(dados)


def _copiar_mp3_estrito(out, arquivo, primeiro, buffer):
    with open(arquivo, 'rb') as entrada:
        tamanho = os.fstat(entrada.fileno()).st_size
        if entrada.read(4) == b"RIFF":
            raise ValueError("WAV misturado com MP3")
        entrada.seek(0)
        inicio = _offset_mp3_aberto(entrada)
        if tamanho <= inicio:
            raise ValueError(f"MP3 sem áudio em {arquivo}")
        offset = 0 if primeiro else inicio
        entrada.seek(offset)
        copiados = 0
        while (n := entrada.readinto(buffer)):
            out.write(buffer[:n])
            copiados += n
        if copiados != tamanho - offset:
            raise OSError(f"Leitura curta em {arquivo}")


def _juntar_direto(arquivos, saida, pausas, progresso, cancelado, ganhos=None):
    """Escreve no temporário do job. Só os part_* e o checkpoint são necessários para retomar."""
    wav = _is_wav(arquivos[0])
    formato = None
    silencio = None
    cache = {}
    total = len(arquivos)
    try:
        # A sincronia só pode contabilizar pausas se reconhecer o formato do primeiro bloco.
        if wav and any(int(pausas[i] or 0) > 0 for i in range(total - 1)):
            formato = _formato_wav(arquivos[0])
            if formato is None:
                return False
        tamanho = min(_COPIA_BUFFER_BYTES, max(65536, os.path.getsize(arquivos[0])))
        if tamanho % 2 == 1:
            tamanho += 1
        buffer = memoryview(bytearray(tamanho))
        with open(saida, "wb") as out:
            if wav:
                out.write(bytes(44))  # Preencher após conhecer a duração, sem reler o áudio.
            for i, arquivo in enumerate(arquivos):
                if cancelado and cancelado():
                    raise JuncaoCancelada()
                if wav:
                    itens, atual = _varrer_wav_puro([arquivo], estrito=True)
                    if not itens or not atual or (formato is not None and atual != formato):
                        raise ValueError(f"WAV ausente, incompleto ou incompatível em {arquivo}")
                    formato = atual
                    ganho = (
                        float(ganhos[i])
                        if ganhos is not None and i < len(ganhos) and atual[2] == 16
                        else 1.0
                    )
                    _copiar_pcm(out, itens, buffer, True, ganho=ganho)
                else:
                    _copiar_mp3_estrito(out, arquivo, i == 0, buffer)
                ms = int(pausas[i] or 0)
                if i + 1 < total and ms > 0:
                    if not wav and silencio is None:
                        silencio = _quadro_mp3_silencioso(arquivos[0])
                    _gravar_pausa(out, formato, silencio, ms, cache)
                if progresso and (i + 1) % _CONCAT_BATCH_SIZE == 0 and i + 1 < total:
                    progresso((i + 1) / total)
            fim = out.tell()
            if wav:
                out.seek(0)
                out.write(_cabecalho_pcm(*formato, fim - 44))
        return fim > 0 and os.path.getsize(saida) == fim
    except (OSError, ValueError, OverflowError, struct.error) as erro:
        logger.error(f"Falha na junção direta: {erro}")
        return False


async def concatenar_grupo_com_pausa(
    arquivos: list, saida: str, pausa_ms: int = 600, pausas_ms: list = None,
    on_progress: Optional[Callable[[float], None]] = None,
    cancelado: Optional[Callable[[], bool]] = None,
    estrito: bool = False,
    ganhos: Optional[list] = None,
) -> bool:
    """Junta os arquivos com silêncio entre eles. `pausas_ms[i]` (opcional) é a pausa depois do
    arquivo i; None ou ausente = `pausa_ms`. Usado pelo modo multi-personagem (trocas de voz curtas).
    `on_progress` (opcional) recebe a fração 0..1 da junção (ver concatenar_grupo).
    `cancelado` (opcional) é repassado à concatenação (ver concatenar_grupo).
    `estrito=True` exige todos os arquivos íntegros e compatíveis."""
    if not arquivos:
        return False
    if len(arquivos) == 1:
        return await concatenar_grupo(arquivos, saida, on_progress, cancelado, estrito=estrito)

    pasta = str(Path(saida).parent)
    pausas = [
        pausas_ms[i] if pausas_ms and i < len(pausas_ms) and pausas_ms[i] is not None else pausa_ms
        for i in range(len(arquivos))
    ]
    if estrito and shutil.which("ffmpeg") is None:
        # No Android o arquivo final já é temporário e a publicação é atômica no chamador.
        # A cópia roda fora do loop, mas o progresso continua na thread da conversão.
        loop = asyncio.get_running_loop()
        progresso = (lambda f: loop.call_soon_threadsafe(on_progress, f)) if on_progress else None
        if cancelado and cancelado():
            raise JuncaoCancelada()
        interromper = False

        def parar():
            return interromper or (cancelado and cancelado())

        tarefa = asyncio.create_task(
            asyncio.to_thread(_juntar_direto, arquivos, saida, pausas, progresso, parar, ganhos=ganhos)
            if ganhos is not None
            else asyncio.to_thread(_juntar_direto, arquivos, saida, pausas, progresso, parar)
        )
        try:
            ok = await asyncio.shield(tarefa)
        except asyncio.CancelledError:
            # A thread deve soltar o temporário antes de o chamador fazer a limpeza.
            interromper = True
            await asyncio.gather(tarefa, return_exceptions=True)
            raise
        if ok and on_progress:
            on_progress(1.0)
        return ok

    silencios: dict = {}
    try:
        # Silêncio gerado em Python puro, no formato dos blocos (o Android não tem FFmpeg).
        intercalados = intercalar_silencios(arquivos, pausas, pasta, silencios)
        if intercalados is None:
            if estrito:
                logger.error("Formato de áudio sem silêncio conhecido na junção estrita.")
                return False
            logger.warning("Formato de áudio sem silêncio conhecido: junção sem pausas entre blocos.")
            return await concatenar_grupo(arquivos, saida, on_progress, cancelado, estrito=estrito)
        return await concatenar_grupo(intercalados, saida, on_progress, cancelado, estrito=estrito)
    finally:
        apagar_silencios(silencios)


def montar_filtro_timbre(tom_meios_tons: int, agudos_db: int) -> str:
    """Filtro ffmpeg do timbre: tom em meios-tons de semitom (sem mudar a duração) e prateleira de
    agudos. Devolve "" quando nada precisa ser feito."""
    partes = []
    if tom_meios_tons:
        fator = 2.0 ** (tom_meios_tons / 24.0)
        taxa = 24000
        # reamostra para a taxa fixa, muda a taxa "aparente" (sobe/desce o tom) e compensa a duração
        partes.append(
            f"aformat=sample_rates={taxa}:channel_layouts=mono,asetrate={int(round(taxa * fator))},"
            f"aresample={taxa},atempo={1.0 / fator:.6f}"
        )
    if agudos_db:
        partes.append(f"treble=g=-{int(agudos_db)}:f=6000:t=s")
    return ",".join(partes)


async def aplicar_timbre(arquivo: str, tom_meios_tons: int, agudos_db: int, bitrate_kbps: int = 64) -> bool:
    """Reescreve o MP3 final com o timbre escolhido. Se o ffmpeg falhar, o arquivo original é mantido."""
    filtro = montar_filtro_timbre(tom_meios_tons, agudos_db)
    if not filtro or not os.path.exists(arquivo):
        return False
    temporario = arquivo + ".timbre.mp3"
    ok = await executar_ffmpeg(
        "-y", "-i", arquivo, "-af", filtro,
        "-c:a", "libmp3lame", "-b:a", f"{int(bitrate_kbps)}k", temporario,
    )
    if ok and os.path.exists(temporario) and os.path.getsize(temporario) > 500:
        os.replace(temporario, arquivo)
        return True
    if os.path.exists(temporario):
        try:
            os.remove(temporario)
        except OSError:
            pass
    return False


def _carregar_tags_mp3(filepath: str) -> ID3:
    try:
        return ID3(filepath)
    except ID3NoHeaderError:
        return ID3()


def _aplicar_metadados(
    tags: ID3, titulo: str, artista: str, album: str, genero: str, comentario: str, capa_bytes: bytes,
    marcador: str = "",
) -> None:
    if titulo:
        tags.add(TIT2(encoding=3, text=titulo))
    if artista:
        tags.add(TPE1(encoding=3, text=artista))
    if album:
        tags.add(TALB(encoding=3, text=album))
    # Compositor (TCOM) como marcador do app: o MediaMetadataRetriever lê este campo, não o "encoded by".
    if marcador:
        tags.add(TCOM(encoding=3, text=marcador))
    if genero:
        tags.add(TCON(encoding=3, text=genero))
    tags.add(TDRC(encoding=3, text=str(datetime.now().year)))
    if comentario:
        tags.add(COMM(encoding=3, lang='por', desc='', text=comentario))
    if capa_bytes and len(capa_bytes) > 1000:
        tags.add(APIC(encoding=3, mime="image/jpeg", type=3, desc="Cover", data=capa_bytes))


def _aplicar_capitulos(tags: ID3, capitulos: list) -> None:
    for key in list(tags.keys()):
        if key.startswith("CHAP:") or key.startswith("CTOC:"):
            del tags[key]
    ids = [f"ch{i}" for i in range(len(capitulos))]
    tags.add(CTOC(
        element_id="toc",
        flags=CTOCFlags.TOP_LEVEL | CTOCFlags.ORDERED,
        child_element_ids=ids,
        sub_frames=[TIT2(encoding=3, text="Índice")],
    ))
    for i, cap in enumerate(capitulos):
        tags.add(CHAP(
            element_id=ids[i],
            start_time=cap["inicio_ms"],
            end_time=cap["fim_ms"],
            start_offset=0xFFFFFFFF,
            end_offset=0xFFFFFFFF,
            sub_frames=[TIT2(encoding=3, text=cap["titulo"])],
        ))


def _padding_id3(info) -> int:
    """Padding do ID3 ao salvar: o mínimo de _ID3_PADDING_MINIMO, ou o padrão do mutagen se for maior."""
    return max(info.get_default_padding(), _ID3_PADDING_MINIMO)


def adicionar_metadados_e_capitulos_mp3(
    filepath: str, titulo: str = "", artista: str = "LylyReader",
    album: str = "Audiobook", genero: str = "Audiobook", comentario: str = "",
    capa_bytes: bytes = None, capitulos: list = None, marcador: str = "",
) -> bool:
    """Grava metadados e chapter marks numa única passada de tags (P3.4): o arquivo inteiro é
    reescrito uma vez, e não duas.
    Sem capítulos, grava só os metadados. Reserva padding (_padding_id3) para updates futuros.
    Com `marcador`, grava-o no compositor (TCOM); vazio não grava nada.
    WAV disfarçado de .mp3 é ignorado (não recebe ID3)."""
    try:
        # WAV disfarçado de .mp3: ID3 corromperia o RIFF header
        with open(filepath, 'rb') as _f:
            if _f.read(4) == b'RIFF':
                return False
        tags = _carregar_tags_mp3(filepath)
        _aplicar_metadados(tags, titulo, artista, album, genero, comentario, capa_bytes, marcador)
        if capitulos:
            try:
                _aplicar_capitulos(tags, capitulos)
            except Exception as e:
                # Capítulos são opcionais: sem eles, metadados e capa seguem gravados.
                logger.warning(f"Capítulos não gravados (metadados e capa seguem): {e}")
                for key in list(tags.keys()):
                    if key.startswith("CHAP:") or key.startswith("CTOC:"):
                        del tags[key]
        tags.save(filepath, padding=_padding_id3)
        return True
    except Exception as e:
        logger.warning(f"Falha ao gravar metadados e capítulos: {e}")
        return False
