"""Timbre e entonação personalizados por personagem para audiobooks multi-voz.

- Para Edge TTS: ajusta nativamente `rate` e `pitch` (SSML) em cada bloco de fala.
- Para motores locais / WAV PCM16 (Supertonic, Kokoro, Piper, TinyVoca, Paradee, Pocket,
  Kitten, Android TTS, Gemini): aplica pitch-shift WSOLA (preservando duração), ritmo relativo
  e suavização leve de agudos em `numpy`, sem depender de FFmpeg.
"""

from __future__ import annotations

import math
import os
import re
import wave
from typing import Optional

try:
    import numpy as np
except Exception:  # pragma: no cover - ambiente sem numpy
    np = None  # type: ignore[assignment]

TOM_MIN_MEIOS_TONS = -6
TOM_MAX_MEIOS_TONS = 6
AGUDOS_MIN_DB = 0
AGUDOS_MAX_DB = 12
VELOCIDADE_MIN_PCT = -15
VELOCIDADE_MAX_PCT = 15

# 1 meio-semitom ≈ 4 Hz de variação média na fala neural do Edge (faixa segura ±24 Hz).
_EDGE_HZ_POR_MEIO_TOM = 4
_EDGE_HZ_LIMITE = 50
_EDGE_PCT_MIN = -45
_EDGE_PCT_MAX = 100


def normalizar_perfil(perfil: Optional[dict]) -> Optional[dict]:
    """Normaliza e valida um perfil de personagem; devolve None se inativo ou vazio."""
    if not isinstance(perfil, dict):
        return None
    try:
        tom = int(perfil.get("tom_meios_tons", 0) or 0)
        agudos = int(perfil.get("agudos_db", 0) or 0)
        velocidade = int(perfil.get("velocidade_pct", 0) or 0)
    except (TypeError, ValueError):
        return None
    tom = max(TOM_MIN_MEIOS_TONS, min(TOM_MAX_MEIOS_TONS, tom))
    agudos = max(AGUDOS_MIN_DB, min(AGUDOS_MAX_DB, agudos))
    velocidade = max(VELOCIDADE_MIN_PCT, min(VELOCIDADE_MAX_PCT, velocidade))
    if tom == 0 and agudos == 0 and velocidade == 0:
        return None
    return {
        "tom_meios_tons": tom,
        "agudos_db": agudos,
        "velocidade_pct": velocidade,
    }


def perfil_ativo(perfil: Optional[dict]) -> bool:
    """Verdadeiro quando o perfil possui ao menos um ajuste diferente de zero."""
    return normalizar_perfil(perfil) is not None


def _parse_int_prefix(valor: str) -> int:
    m = re.match(r"^\s*([+-]?\d+)", str(valor or ""))
    return int(m.group(1)) if m else 0


def combinar_velocidade_edge(velocidade_base: str, velocidade_pct: int) -> str:
    """Combina a velocidade base do Edge (ex.: '+10%') com o ajuste relativo do personagem."""
    if not velocidade_pct:
        return velocidade_base or "+0%"
    base = _parse_int_prefix(velocidade_base)
    total = max(_EDGE_PCT_MIN, min(_EDGE_PCT_MAX, base + int(velocidade_pct)))
    return f"{total:+d}%"


def combinar_tom_edge(tom_base: str, tom_meios_tons: int) -> str:
    """Combina o tom base do Edge (ex.: '+0Hz') com o deslocamento em meios-tons do personagem."""
    if not tom_meios_tons:
        return tom_base or "+0Hz"
    base_hz = _parse_int_prefix(tom_base)
    delta_hz = int(round(int(tom_meios_tons) * _EDGE_HZ_POR_MEIO_TOM))
    total_hz = max(-_EDGE_HZ_LIMITE, min(_EDGE_HZ_LIMITE, base_hz + delta_hz))
    return f"{total_hz:+d}Hz"


def _wsola_mono(x: "np.ndarray", sr: int, tsm: float) -> "np.ndarray":
    """Altera a duração de um sinal mono por fator `tsm` usando WSOLA (overlap-add com busca de fase)."""
    n = len(x)
    win_len = int(sr * 0.032)
    if win_len % 2:
        win_len += 1
    if win_len < 64 or n < win_len * 2:
        return x
    hop_out = win_len // 2
    hop_in = hop_out / tsm
    search = max(4, int(sr * 0.008))
    window = np.hanning(win_len).astype(np.float32)

    out_len = max(win_len, int(round(n * tsm)))
    out = np.zeros(out_len + win_len, dtype=np.float32)
    norm = np.zeros(out_len + win_len, dtype=np.float32)

    out[:win_len] += x[:win_len] * window
    norm[:win_len] += window

    prev_in = 0
    out_pos = hop_out
    k = 1
    stride_view = np.lib.stride_tricks.sliding_window_view
    while out_pos + win_len <= len(out):
        target_in = int(round(k * hop_in))
        if target_in + win_len >= n:
            break
        ref_start = prev_in + hop_out
        if ref_start + hop_out <= n:
            ref = x[ref_start:ref_start + hop_out:2]
            lo = max(0, target_in - search)
            hi = min(n - win_len, target_in + search)
            if hi > lo:
                cands = stride_view(x[lo:hi + hop_out], hop_out)[:, ::2]
                best_in = lo + int(np.argmax(cands @ ref))
            else:
                best_in = target_in
        else:
            best_in = target_in
        frame = x[best_in:best_in + win_len] * window
        out[out_pos:out_pos + win_len] += frame
        norm[out_pos:out_pos + win_len] += window
        prev_in = best_in
        out_pos += hop_out
        k += 1

    mask = norm > 1e-4
    out[mask] /= norm[mask]
    return out[:out_pos + hop_out]


def _suavizar_agudos_mono(x: "np.ndarray", sr: int, agudos_db: int) -> "np.ndarray":
    """Atenuação suave de agudos (mistura com passa-baixas simples de 3 kHz) sem corte seco."""
    if agudos_db <= 0 or len(x) < 16:
        return x
    # Ganho linear da banda aguda (ex.: 6 dB → 0,5; 12 dB → 0,25)
    aten = 10.0 ** (-agudos_db / 20.0)
    peso_suave = 1.0 - aten
    # Filtro passa-baixas móvel curto (~3 kHz em 24 kHz → janela de 5 amostras) vetorizado em numpy.
    largura = max(3, min(11, int(round(sr / 5000.0)) | 1))
    kernel = np.ones(largura, dtype=np.float32) / float(largura)
    suave = np.convolve(x, kernel, mode="same").astype(np.float32)
    return (x * (1.0 - peso_suave) + suave * peso_suave).astype(np.float32)


def _transformar_canal(
    amostras: "np.ndarray",
    sr: int,
    tom_meios_tons: int,
    agudos_db: int,
    velocidade_pct: int,
) -> "np.ndarray":
    """Aplica tom, ritmo e agudos em um único canal float32."""
    x = amostras.astype(np.float32)
    pitch_ratio = 2.0 ** (tom_meios_tons / 24.0)
    speed_factor = max(0.85, min(1.15, 1.0 + velocidade_pct / 100.0))
    tsm = pitch_ratio / speed_factor
    if abs(tsm - 1.0) > 1e-3:
        x = _wsola_mono(x, sr, tsm)
    if abs(pitch_ratio - 1.0) > 1e-3 and len(x) > 4:
        novo_len = max(1, int(round(len(x) / pitch_ratio)))
        idx = np.linspace(0.0, len(x) - 1, novo_len, dtype=np.float32)
        x = np.interp(idx, np.arange(len(x), dtype=np.float32), x).astype(np.float32)
    if agudos_db > 0:
        x = _suavizar_agudos_mono(x, sr, agudos_db)
    return np.clip(np.rint(x), -32768, 32767).astype(np.int16)


def aplicar_perfil_wav_pcm16(caminho_wav: str, perfil: Optional[dict]) -> bool:
    """Reescreve atomicamente um WAV PCM 16-bit com o timbre/entonação do personagem.

    Devolve True se o arquivo foi transformado; False quando o perfil está inativo, o arquivo não
    é WAV PCM16 ou `numpy` não está disponível (mantendo o arquivo original intacto).
    """
    norm = normalizar_perfil(perfil)
    if norm is None or np is None or not caminho_wav or not os.path.isfile(caminho_wav):
        return False
    try:
        with wave.open(caminho_wav, "rb") as w:
            canais = w.getnchannels()
            largura = w.getsampwidth()
            sr = w.getframerate()
            nframes = w.getnframes()
            if largura != 2 or nframes <= 0 or sr <= 0 or canais <= 0:
                return False
            bruto = w.readframes(nframes)
    except Exception:
        return False

    dados = np.frombuffer(bruto, dtype=np.int16)
    if canais == 1:
        saida = _transformar_canal(
            dados, sr, norm["tom_meios_tons"], norm["agudos_db"], norm["velocidade_pct"]
        )
    else:
        matriz = dados.reshape(-1, canais)
        canais_proc = [
            _transformar_canal(
                matriz[:, c], sr, norm["tom_meios_tons"], norm["agudos_db"], norm["velocidade_pct"]
            )
            for c in range(canais)
        ]
        min_len = min(len(c) for c in canais_proc)
        saida = np.stack([c[:min_len] for c in canais_proc], axis=1).reshape(-1)

    temporario = caminho_wav + ".persona.wav"
    try:
        with wave.open(temporario, "wb") as w_out:
            w_out.setnchannels(canais)
            w_out.setsampwidth(2)
            w_out.setframerate(sr)
            w_out.writeframes(saida.tobytes())
        os.replace(temporario, caminho_wav)
        return True
    except Exception:
        try:
            if os.path.exists(temporario):
                os.remove(temporario)
        except OSError:
            pass
        return False
