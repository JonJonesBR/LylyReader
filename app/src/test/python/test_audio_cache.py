import os
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

PYTHON_DIR = Path(__file__).resolve().parents[2] / "main" / "python"
if str(PYTHON_DIR) not in sys.path:
    sys.path.insert(0, str(PYTHON_DIR))

from audio_cache import AudioCache, copy_cache_to


class AudioCacheTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.cache = AudioCache()
        self.cache.DIR = Path(self.tmp.name) / "audio_chunks"

    def tearDown(self):
        self.tmp.cleanup()

    def test_put_from_file_e_copy_to_preservam_bytes(self):
        origem = Path(self.tmp.name) / "origem.mp3"
        destino = Path(self.tmp.name) / "destino.mp3"
        payload = b"ID3" + (b"\x55" * 1024)
        origem.write_bytes(payload)

        self.assertTrue(self.cache.put_from_file("Olá mundo", "voz-1", "edge:+0%:+0Hz", origem))
        self.assertTrue(self.cache.copy_to("Olá mundo", "voz-1", "edge:+0%:+0Hz", destino))
        self.assertEqual(payload, destino.read_bytes())

    def test_marcas_so_valem_para_o_audio_original_e_seguem_a_limpeza(self):
        chave = ("Oi", "voz", "edge:+0%:+0Hz")
        audio = Path(self.tmp.name) / "trecho.mp3"
        audio.write_bytes(b"a" * 1024)
        marcas = [{"inicio_ms": 0, "fim_ms": 150, "texto": "Oi"}]
        self.assertTrue(self.cache.put_from_file(*chave, audio))
        self.assertTrue(self.cache.put_words(*chave, audio, marcas))
        self.assertEqual(marcas, self.cache.get_words(*chave, audio))
        self.assertEqual([], self.cache.get_words("Oi", "outra", chave[2], audio))

        audio.write_bytes(b"b" * 1024)
        self.assertTrue(self.cache.put_from_file(*chave, audio))
        self.assertEqual([], self.cache.get_words(*chave, audio))
        with mock.patch("audio_cache.time.time", return_value=time.time() + 10):
            self.cache.clear_all()
        self.assertEqual([], list(self.cache.DIR.iterdir()))

    def test_marcas_corrompidas_nao_impedem_reuso_do_audio(self):
        chave = ("Oi", "voz", "edge:+0%:+0Hz")
        audio = Path(self.tmp.name) / "trecho.mp3"
        self.assertTrue(self.cache.put(*chave, b"a" * 1024))
        self.cache._path(*chave).with_suffix(".words.bin").write_bytes(b"{")
        self.assertTrue(self.cache.copy_to(*chave, audio))
        self.assertEqual([], self.cache.get_words(*chave, audio))
        self.assertEqual(b"a" * 1024, audio.read_bytes())

    def test_put_from_file_rejeita_arquivo_pequeno_ou_ausente(self):
        pequeno = Path(self.tmp.name) / "curto.mp3"
        pequeno.write_bytes(b"abc")
        self.assertFalse(self.cache.put_from_file("x", "v", "e", pequeno))
        self.assertFalse(self.cache.put_from_file("x", "v", "e", Path(self.tmp.name) / "nao_existe.mp3"))

    def test_trim_to_max_bytes_remove_mais_antigos_e_protege_recentes(self):
        self.cache.DIR.mkdir(parents=True, exist_ok=True)
        agora = time.time()
        f1 = self.cache.DIR / "a.bin"
        f2 = self.cache.DIR / "b.bin"
        f3 = self.cache.DIR / "c.bin"
        for idx, (arq, idade) in enumerate(((f1, 600), (f2, 300), (f3, 5))):
            arq.write_bytes(bytes([idx + 1]) * 500)
            ts = agora - idade
            os.utime(arq, (ts, ts))

        # Total = 1500 bytes, teto = 1000 bytes -> alvo = 800 bytes. Remove a.bin e b.bin, preserva c.bin (recente).
        removidos = self.cache.trim_to_max_bytes(max_bytes=1000, now=agora)
        self.assertEqual(2, removidos)
        self.assertFalse(f1.exists())
        self.assertFalse(f2.exists())
        self.assertTrue(f3.exists())

    def test_recria_diretorio_quando_dir_muda(self):
        payload = b"ID3" + (b"\x11" * 512)
        self.assertTrue(self.cache.put("a", "v", "e", payload))
        self.cache.DIR = Path(self.tmp.name) / "outra_pasta"
        self.assertTrue(self.cache.put("b", "v", "e", payload))
        self.assertEqual(payload, self.cache.get("b", "v", "e"))

    def test_respeita_patch_em_get_e_put(self):
        origem = Path(self.tmp.name) / "origem.mp3"
        destino = Path(self.tmp.name) / "destino.mp3"
        payload = b"ID3" + (b"\x22" * 512)
        origem.write_bytes(payload)
        salvos = {}
        with mock.patch.object(self.cache, "put", side_effect=lambda t, v, e, b: salvos.__setitem__((t, v, e), b) or True), \
                mock.patch.object(self.cache, "get", side_effect=lambda t, v, e: salvos.get((t, v, e))):
            self.assertTrue(self.cache.put_from_file("oi", "v", "e", origem))
            self.assertTrue(self.cache.copy_to("oi", "v", "e", destino))
        self.assertEqual(payload, salvos[("oi", "v", "e")])
        self.assertEqual(payload, destino.read_bytes())

    def test_copy_cache_to_usa_get_em_mock(self):
        destino = Path(self.tmp.name) / "mock.wav"
        falso = mock.MagicMock()
        falso.get.return_value = None
        self.assertFalse(copy_cache_to(falso, "oi", "v", "e", destino))
        self.assertFalse(destino.exists())

        payload = b"RIFF" + (b"\x00" * 256)
        falso.get.return_value = payload
        self.assertTrue(copy_cache_to(falso, "oi", "v", "e", destino))
        self.assertEqual(payload, destino.read_bytes())

    def test_podar_uma_passada_expira_antigos_e_aplica_teto_em_unica_varredura(self):
        self.cache.DIR.mkdir(parents=True, exist_ok=True)
        agora = time.time()
        expirado = self.cache.DIR / "expirado.bin"
        velho = self.cache.DIR / "velho.bin"
        medio = self.cache.DIR / "medio.bin"
        recente = self.cache.DIR / "recente.bin"
        # expirado: 10 dias; velho: 600s; medio: 300s; recente: 5s (protegido).
        for idx, (arq, idade) in enumerate(((expirado, 10 * 86400), (velho, 600), (medio, 300), (recente, 5))):
            arq.write_bytes(bytes([idx + 1]) * 500)
            ts = agora - idade
            os.utime(arq, (ts, ts))

        with mock.patch("audio_cache.os.scandir", wraps=os.scandir) as scandir_spy:
            removidos = self.cache._podar_uma_passada(max_age_days=7, max_bytes=1000, now=agora)

        self.assertEqual(1, scandir_spy.call_count)
        self.assertEqual(3, removidos)
        self.assertFalse(expirado.exists())
        self.assertFalse(velho.exists())
        self.assertFalse(medio.exists())
        self.assertTrue(recente.exists())

    def test_maybe_trim_nao_varre_na_primeira_gravacao_e_dispara_no_limite(self):
        payload = b"ID3" + (b"\x33" * 512)
        with mock.patch.object(self.cache, "_podar_uma_passada", return_value=0) as podar_spy:
            self.assertTrue(self.cache.put("t0", "v", "e", payload))
            self.assertEqual(0, podar_spy.call_count)
            for i in range(1, self.cache.TRIM_EVERY_WRITES):
                self.assertTrue(self.cache.put(f"t{i}", "v", "e", payload))
            self.assertEqual(1, podar_spy.call_count)


if __name__ == "__main__":
    unittest.main()
