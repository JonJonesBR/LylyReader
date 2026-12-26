import importlib.util
import math
import os
import pathlib
import tempfile
import unittest
import wave

import numpy as np

ROOT = pathlib.Path(__file__).parents[2] / "main" / "python" / "voice_persona.py"
SPEC = importlib.util.spec_from_file_location("voice_persona", ROOT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


def _escrever_wav_senoide(caminho: str, freq_hz: float, dur_s: float = 1.0, sr: int = 24000, canais: int = 1) -> None:
    t = np.arange(int(sr * dur_s), dtype=np.float32) / sr
    sinal = (0.5 * np.sin(2.0 * math.pi * freq_hz * t) * 20000.0).astype(np.int16)
    if canais > 1:
        sinal = np.stack([sinal] * canais, axis=1).reshape(-1)
    with wave.open(caminho, "wb") as w:
        w.setnchannels(canais)
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes(sinal.tobytes())


class VoicePersonaTest(unittest.TestCase):
    def test_normalizar_perfil_limites_e_inativo(self):
        self.assertIsNone(MODULE.normalizar_perfil(None))
        self.assertIsNone(MODULE.normalizar_perfil({"tom_meios_tons": 0, "agudos_db": 0, "velocidade_pct": 0}))
        norm = MODULE.normalizar_perfil({"tom_meios_tons": 99, "agudos_db": -5, "velocidade_pct": -99})
        self.assertEqual(
            {"tom_meios_tons": MODULE.TOM_MAX_MEIOS_TONS, "agudos_db": 0, "velocidade_pct": MODULE.VELOCIDADE_MIN_PCT},
            norm,
        )

    def test_combinar_parametros_edge(self):
        self.assertEqual("+16%", MODULE.combinar_velocidade_edge("+10%", 6))
        self.assertEqual("-15%", MODULE.combinar_velocidade_edge("-10%", -5))
        self.assertEqual("-8Hz", MODULE.combinar_tom_edge("+0Hz", -2))
        self.assertEqual("+22Hz", MODULE.combinar_tom_edge("+10Hz", 3))
        self.assertEqual("+50Hz", MODULE.combinar_tom_edge("+40Hz", 6))

    def test_aplicar_perfil_wav_desloca_tom_e_ritmo(self):
        with tempfile.TemporaryDirectory() as tmp:
            caminho = os.path.join(tmp, "fala.wav")
            _escrever_wav_senoide(caminho, freq_hz=200.0, dur_s=1.0, sr=24000)

            ok = MODULE.aplicar_perfil_wav_pcm16(
                caminho,
                {"tom_meios_tons": -4, "agudos_db": 3, "velocidade_pct": -10},
            )
            self.assertTrue(ok)

            with wave.open(caminho, "rb") as w:
                sr = w.getframerate()
                frames = w.readframes(w.getnframes())
            amostras = np.frombuffer(frames, dtype=np.int16).astype(np.float32)
            # Ritmo -10% (fator 0,90) → duração ~1,11 s (~26667 amostras).
            self.assertGreater(len(amostras), 25000)
            self.assertLess(len(amostras), 28500)
            # Tom -4 meios-tons (-2 semitons) → 200 * 2^(-2/12) ≈ 178,2 Hz.
            espectro = np.abs(np.fft.rfft(amostras))
            freqs = np.fft.rfftfreq(len(amostras), 1.0 / sr)
            pico_hz = float(freqs[int(np.argmax(espectro[10:])) + 10])
            esperado_hz = 200.0 * (2.0 ** (-4 / 24.0))
            self.assertAlmostEqual(esperado_hz, pico_hz, delta=5.0)

    def test_aplicar_perfil_ignora_inativo_ou_arquivo_nao_wav(self):
        with tempfile.TemporaryDirectory() as tmp:
            caminho_mp3 = os.path.join(tmp, "fala.mp3")
            with open(caminho_mp3, "wb") as f:
                f.write(b"ID3fake-mp3-data")
            self.assertFalse(
                MODULE.aplicar_perfil_wav_pcm16(caminho_mp3, {"tom_meios_tons": -2, "agudos_db": 0, "velocidade_pct": 0})
            )
            caminho_wav = os.path.join(tmp, "neutro.wav")
            _escrever_wav_senoide(caminho_wav, freq_hz=180.0, dur_s=0.3)
            self.assertFalse(
                MODULE.aplicar_perfil_wav_pcm16(caminho_wav, {"tom_meios_tons": 0, "agudos_db": 0, "velocidade_pct": 0})
            )

    def test_aplicar_perfil_preserva_estereo(self):
        with tempfile.TemporaryDirectory() as tmp:
            caminho = os.path.join(tmp, "estereo.wav")
            _escrever_wav_senoide(caminho, freq_hz=220.0, dur_s=0.5, sr=24000, canais=2)
            ok = MODULE.aplicar_perfil_wav_pcm16(
                caminho,
                {"tom_meios_tons": 2, "agudos_db": 0, "velocidade_pct": 5},
            )
            self.assertTrue(ok)
            with wave.open(caminho, "rb") as w:
                self.assertEqual(2, w.getnchannels())
                self.assertEqual(24000, w.getframerate())
                self.assertGreater(w.getnframes(), 0)


if __name__ == "__main__":
    unittest.main()
