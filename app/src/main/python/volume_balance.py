"""Equilíbrio leve de volume relativo (RMS) entre vozes distintas em audiobooks multi-voz.

Opera sobre PCM 16-bit (WAV) em Python puro / stdlib (`audioop` quando disponível, com fallback
em `array('h')`), sem depender de FFmpeg e sem carregar o livro inteiro em memória.
"""

from __future__ import annotations

import array
import math
import os
import statistics
import wave
from typing import Optional

try:
    import audioop  # type: ignore[import-not-found]
except Exception:  # pragma: no cover - Python 3.13+
    audioop = None

# Limites conservadores (~-6 dB a +6 dB) para igualar vozes sem distorcer nem amplificar ruído.
GANHO_MIN = 0.5
GANHO_MAX = 2.0
# Zona morta (~±1 dB): evita reescrever amostras quando as vozes já estão equilibradas.
ZONA_MORTA_MIN = 0.90
ZONA_MORTA_MAX = 1.12
# Amostras por voz suficientes para estimar o nível médio com custo de poucos milissegundos.
MAX_AMOSTRAS_POR_VOZ = 5
# RMS mínimo (escala PCM 16-bit) para considerar um trecho com fala real (ignora silêncio).
RMS_MINIMO_FALA = 80.0
# Teto de pico para evitar clipping ao subir o ganho de uma voz baixa.
TETO_PICO_PCM16 = 31_000.0


def _rms_e_pico_pcm16(pcm: bytes) -> tuple[float, int]:
    """RMS e pico absoluto de um buffer PCM 16-bit signed little-endian."""
    n = len(pcm) - (len(pcm) % 2)
    if n <= 0:
        return 0.0, 0
    fatia = pcm[:n]
    if audioop is not None:
        return float(audioop.rms(fatia, 2)), int(audioop.max(fatia, 2))
    amostras = array.array("h")
    amostras.frombytes(fatia)
    if not amostras:
        return 0.0, 0
    soma = sum(a * a for a in amostras)
    pico = max(abs(a) for a in amostras)
    return math.sqrt(soma / len(amostras)), pico


def medir_wav_pcm16(caminho: str) -> Optional[tuple[float, int]]:
    """Devolve (rms, pico) de um WAV PCM 16-bit, ou None se não for WAV PCM16 legível."""
    if not caminho or not os.path.isfile(caminho):
        return None
    try:
        with wave.open(caminho, "rb") as w:
            if w.getsampwidth() != 2 or w.getnframes() <= 0:
                return None
            dados = w.readframes(w.getnframes())
        return _rms_e_pico_pcm16(dados)
    except Exception:
        return None


def calcular_ganhos_por_voz(
    arquivos: list[str],
    vozes: list[str],
    voz_narrador: str,
) -> dict[str, float]:
    """Calcula ganho relativo por voz usando o RMS mediano do narrador como referência.

    Devolve `{}` quando há menos de 2 vozes distintas ou quando os blocos não são WAV PCM16.
    """
    if len(arquivos) != len(vozes) or len(set(vozes)) < 2:
        return {}

    amostras_por_voz: dict[str, list[tuple[float, int]]] = {}
    for arquivo, voz in zip(arquivos, vozes):
        lista = amostras_por_voz.setdefault(voz, [])
        if len(lista) >= MAX_AMOSTRAS_POR_VOZ:
            continue
        medida = medir_wav_pcm16(arquivo)
        if medida is not None and medida[0] >= RMS_MINIMO_FALA:
            lista.append(medida)

    rms_por_voz = {
        voz: statistics.median(m[0] for m in medidas)
        for voz, medidas in amostras_por_voz.items()
        if medidas
    }
    pico_por_voz = {
        voz: max(m[1] for m in medidas)
        for voz, medidas in amostras_por_voz.items()
        if medidas
    }
    if len(rms_por_voz) < 2:
        return {}

    alvo = rms_por_voz.get(voz_narrador) or statistics.median(rms_por_voz.values())
    if alvo < RMS_MINIMO_FALA:
        return {}

    ganhos: dict[str, float] = {}
    for voz, rms in rms_por_voz.items():
        if voz == voz_narrador or rms < RMS_MINIMO_FALA:
            ganhos[voz] = 1.0
            continue
        bruto = alvo / rms
        if ZONA_MORTA_MIN <= bruto <= ZONA_MORTA_MAX:
            ganhos[voz] = 1.0
            continue
        ganho = max(GANHO_MIN, min(GANHO_MAX, bruto))
        pico = pico_por_voz.get(voz, 0)
        if ganho > 1.0 and pico > 0:
            teto_seguro = TETO_PICO_PCM16 / pico
            ganho = min(ganho, max(1.0, teto_seguro))
        ganhos[voz] = round(ganho, 4)
    return ganhos


def aplicar_ganho_pcm16(pcm: bytes | memoryview, ganho: float) -> bytes | memoryview:
    """Aplica [ganho] em PCM 16-bit com saturação segura em ±32767. Sem custo quando ganho == 1.0."""
    if abs(ganho - 1.0) < 1e-3 or not pcm:
        return pcm
    n = len(pcm) - (len(pcm) % 2)
    if n <= 0:
        return pcm
    dados = bytes(pcm[:n])
    if audioop is not None:
        return audioop.mul(dados, 2, ganho)
    amostras = array.array("h")
    amostras.frombytes(dados)
    for i, a in enumerate(amostras):
        v = int(round(a * ganho))
        if v > 32767:
            v = 32767
        elif v < -32768:
            v = -32768
        amostras[i] = v
    return amostras.tobytes()
