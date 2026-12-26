import array
import importlib.util
import math
import pathlib
import tempfile
import unittest
import wave

ROOT = pathlib.Path(__file__).parents[2] / "main" / "python" / "volume_balance.py"
SPEC = importlib.util.spec_from_file_location("volume_balance", ROOT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


def _gravar_senoide_wav(caminho: pathlib.Path, amplitude: int, n_amostras: int = 2400) -> str:
    amostras = array.array(
        "h",
        (int(amplitude * math.sin(2.0 * math.pi * 440.0 * i / 24000.0)) for i in range(n_amostras)),
    )
    with wave.open(str(caminho), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(24000)
        w.writeframes(amostras.tobytes())
    return str(caminho)


class VolumeBalanceTest(unittest.TestCase):
    def test_equilibra_voz_mais_baixa_e_mais_alta_em_relacao_ao_narrador(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = pathlib.Path(tmp)
            f_narr = _gravar_senoide_wav(p / "narr.wav", amplitude=6000)
            f_baixa = _gravar_senoide_wav(p / "baixa.wav", amplitude=3000)
            f_alta = _gravar_senoide_wav(p / "alta.wav", amplitude=12000)

            ganhos = MODULE.calcular_ganhos_por_voz(
                [f_narr, f_baixa, f_alta],
                ["voz-narr", "voz-baixa", "voz-alta"],
                "voz-narr",
            )
            self.assertAlmostEqual(1.0, ganhos["voz-narr"], places=3)
            self.assertGreater(ganhos["voz-baixa"], 1.8)
            self.assertLessEqual(ganhos["voz-baixa"], MODULE.GANHO_MAX)
            self.assertLess(ganhos["voz-alta"], 0.6)
            self.assertGreaterEqual(ganhos["voz-alta"], MODULE.GANHO_MIN)

    def test_ignora_voz_unica_e_zona_morta(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = pathlib.Path(tmp)
            f1 = _gravar_senoide_wav(p / "a.wav", amplitude=6000)
            f2 = _gravar_senoide_wav(p / "b.wav", amplitude=6300)

            self.assertEqual({}, MODULE.calcular_ganhos_por_voz([f1, f2], ["v1", "v1"], "v1"))
            ganhos = MODULE.calcular_ganhos_por_voz([f1, f2], ["v1", "v2"], "v1")
            self.assertEqual(1.0, ganhos["v2"])

    def test_aplicar_ganho_pcm16_escala_e_satura_sem_estourar(self):
        amostras = array.array("h", [1000, -1000, 25000, -25000])
        escalado = MODULE.aplicar_ganho_pcm16(amostras.tobytes(), 2.0)
        out = array.array("h")
        out.frombytes(escalado)
        self.assertEqual(2000, out[0])
        self.assertEqual(-2000, out[1])
        self.assertEqual(32767, out[2])
        self.assertEqual(-32768, out[3])


if __name__ == "__main__":
    unittest.main()
