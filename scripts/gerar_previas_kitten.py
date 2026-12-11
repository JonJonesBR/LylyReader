"""
Gera os 30 clipes de prévia MP3 (24 kHz, mono, 48 kbps) do KittenTTS 2 (Pico e Nano)
em app/src/main/assets/previas/kitten-preview-<id sem "kitten-">.mp3.

Uso: python scripts/gerar_previas_kitten.py
"""

import glob
import json
import math
import os
import re
import shutil
import subprocess
import sys
import urllib.request
import wave

import numpy as np
import onnxruntime as ort

sys.stdout.reconfigure(encoding="utf-8")

RAIZ = os.path.join(os.environ["LOCALAPPDATA"], "lylyreader-previas")
CACHE = os.path.join(RAIZ, "cache", "kitten")
TMP = os.path.join(RAIZ, "tmp", "kitten")
SAIDA = os.path.abspath(os.path.join("app", "src", "main", "assets", "previas"))

ESPEAK_NG = r"C:\Program Files\eSpeak NG\espeak-ng.EXE"
SAMPLE_RATE = 24_000
END_TOKEN = 10

TEXTO_PREVIA = {
    "pt": "Olá! Esta é uma prévia da voz selecionada para a leitura do seu livro.",
    "en": "Hello! This is a preview of the selected voice for reading your book.",
    "es": "¡Hola! Esta es una vista previa de la voz seleccionada para leer tu libro.",
}

BASE_PICO = "https://huggingface.co/KittenML/kitten-tts-2-pico/resolve/main"
BASE_NANO = "https://huggingface.co/KittenML/kitten-tts-2-nano/resolve/main"

PACOTES = [
    ("pico-pt", BASE_PICO, "kitten_tts_2_pico_pt.onnx", "voices_pt.npz", "pt", "pt-br", ["juliana", "larissa", "gustavo", "caio"]),
    ("pico-en", BASE_PICO, "kitten_tts_2_pico_en.onnx", "voices_en.npz", "en", "en-us", ["eleanor", "edith", "otis", "frank"]),
    ("pico-es", BASE_PICO, "kitten_tts_2_pico_es.onnx", "voices_es.npz", "es", "es", ["sofia", "elena", "pablo", "mateo"]),
    ("nano-pt", BASE_NANO, "kitten_tts_2_nano_pt.onnx", "voices_pt.npz", "pt", "pt-br", ["juliana", "larissa", "gustavo", "caio"]),
    ("nano-en", BASE_NANO, "kitten_tts_2_nano_en.onnx", "voices_en.npz", "en", "en-us",
     ["eleanor", "martha", "serena", "iris", "grace", "edith", "otis", "vincent", "max", "danny"]),
    ("nano-es", BASE_NANO, "kitten_tts_2_nano_es.onnx", "voices_es.npz", "es", "es", ["sofia", "elena", "pablo", "mateo"]),
]

E2M = [
    ("a^ɪ", "I"), ("a^ʊ", "W"), ("d^z", "ʣ"), ("d^ʒ", "ʤ"),
    ("e^ɪ", "A"), ("o^ʊ", "O"), ("ə^ʊ", "Q"), ("s^s", "S"),
    ("t^s", "ʦ"), ("t^ʃ", "ʧ"), ("ɔ^ɪ", "Y"),
]
FOLD = [
    ("\u032a", ""), ("\u0329", ""), ("\u030d", ""), ("\u032f", ""),
    ("\u026d", "l"), ("\u026b", "l"), ("\u0275", "\u00f8"),
    ("\u03b5", "\u025b"), ("g", "ɡ"),
]
PONTUACAO_VOCAB = set(",.!?;:—…()\"“”")
ABERTURA = set("(“\"")


def baixar(url, dest):
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        return dest
    print(f"  baixando {os.path.basename(dest)}...")
    req = urllib.request.Request(url, headers={"User-Agent": "lylyreader-previas"})
    with urllib.request.urlopen(req, timeout=120) as r, open(dest + ".part", "wb") as f:
        shutil.copyfileobj(r, f, 1 << 20)
    os.replace(dest + ".part", dest)
    return dest


def normalizar_fonemas(bruto):
    ps = bruto.strip()
    for a, b in E2M:
        ps = ps.replace(a, b)
    ps = ps.replace("^", "").replace("-", "")
    for a, b in FOLD:
        ps = ps.replace(a, b)
    return re.sub(r"\s+", " ", ps).strip()


def fonemizar_trecho(trecho, voz_espeak):
    r = subprocess.run(
        [ESPEAK_NG, "-q", "--ipa", "--tie=^", "-v", voz_espeak, trecho],
        capture_output=True, text=True, encoding="utf-8", check=True,
    )
    return r.stdout


def fonemizar(texto, voz_espeak):
    saida = []
    bloco = []
    def flush():
        t = "".join(bloco).strip()
        bloco.clear()
        if not t:
            return
        f = normalizar_fonemas(fonemizar_trecho(t, voz_espeak))
        if not f:
            return
        if saida and saida[-1] not in ABERTURA:
            saida.append(" ")
        saida.append(f)

    for ch in texto:
        if ch in PONTUACAO_VOCAB:
            flush()
            if ch in ABERTURA and saida and saida[-1] != " ":
                saida.append(" ")
            saida.append(ch)
        else:
            bloco.append(ch)
    flush()
    return re.sub(r"\s+", " ", "".join(saida)).strip()


def tokenizar(fonemas, vocab):
    ids = [0]
    for ch in fonemas:
        if ch in vocab:
            ids.append(int(vocab[ch]))
    ids.append(END_TOKEN)
    ids.append(0)
    return np.array([ids], dtype=np.int64)


def main():
    os.makedirs(SAIDA, exist_ok=True)
    os.makedirs(TMP, exist_ok=True)
    ffmpeg = glob.glob(os.path.join(os.environ["LOCALAPPDATA"], "Microsoft", "WinGet", "Packages", "*FFmpeg*", "*", "bin", "ffmpeg.exe"))[0]
    ffprobe = os.path.join(os.path.dirname(ffmpeg), "ffprobe.exe")

    total = 0
    falhas = []
    for sub, base, modelo, npz_nome, lang, voz_espeak, vozes in PACOTES:
        pasta = os.path.join(CACHE, sub)
        modelo_path = baixar(f"{base}/{modelo}", os.path.join(pasta, modelo))
        npz_path = baixar(f"{base}/{npz_nome}", os.path.join(pasta, npz_nome))
        vocab_path = baixar(f"{base}/vocab.json", os.path.join(pasta, "vocab.json"))

        with open(vocab_path, "r", encoding="utf-8") as f:
            vocab = json.load(f)
        estilos = np.load(npz_path)
        sess = ort.InferenceSession(modelo_path, providers=["CPUExecutionProvider"])

        fonemas = fonemizar(TEXTO_PREVIA[lang], voz_espeak)
        input_ids = tokenizar(fonemas, vocab)
        n_tokens = input_ids.shape[1]
        speed = np.array([1.0], dtype=np.float32)

        for chave in vozes:
            arq = f"kitten-preview-{sub}-{chave}.mp3"
            emb_all = estilos[chave]
            idx = min(max(n_tokens - 1, 0), emb_all.shape[0] - 1)
            style = emb_all[idx:idx + 1].astype(np.float32)

            out = sess.run(None, {"input_ids": input_ids, "style": style, "speed": speed})[0]
            audio = np.nan_to_num(np.squeeze(out).astype(np.float32), nan=0.0, posinf=1.0, neginf=-1.0)
            pcm = np.clip(audio * 32767.0, -32768.0, 32767.0).astype(np.int16)

            wav = os.path.join(TMP, arq.replace(".mp3", ".wav"))
            mp3 = os.path.join(SAIDA, arq)
            with wave.open(wav, "wb") as wf:
                wf.setnchannels(1)
                wf.setsampwidth(2)
                wf.setframerate(SAMPLE_RATE)
                wf.writeframes(pcm.tobytes())
            subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-i", wav, "-ac", "1", "-c:a", "libmp3lame", "-b:a", "48k", mp3], check=True)

            dur = float(subprocess.check_output([ffprobe, "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", mp3], text=True).strip())
            rms = float(np.sqrt(np.mean(pcm.astype(np.float64) ** 2)) / 32768.0)
            rms_db = 20 * math.log10(rms) if rms > 0 else float("-inf")
            tam = os.path.getsize(mp3)
            total += 1
            if not (2.0 <= dur <= 12.0) or rms_db < -40 or tam < 5_000:
                falhas.append((arq, dur, rms_db, tam))
                print(f"ATENCAO {arq}: dur={dur:.2f}s rms={rms_db:.1f}dBFS tam={tam}")
            else:
                print(f"OK {arq:38s} {dur:5.2f}s {tam/1024:5.1f}KB {rms_db:6.1f}dBFS")

    print(f"Total: {total} arquivos, falhas: {len(falhas)}")
    if falhas:
        sys.exit(1)


if __name__ == "__main__":
    main()
