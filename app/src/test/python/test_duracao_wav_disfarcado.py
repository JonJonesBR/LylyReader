import asyncio
import struct
import sys
import tempfile
import unittest
import wave
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

try:
    import tts
except ImportError:  # dependências de conversão ausentes no ambiente de teste
    tts = None


def _gravar_wav_silencio(caminho: Path, segundos: float = 2.0, taxa: int = 24000) -> None:
    with wave.open(str(caminho), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(taxa)
        w.writeframes(b"\x00\x00" * int(taxa * segundos))


def _gravar_wav_com_data(caminho: Path, tamanho_declarado: int, segundos: float = 2.0, taxa: int = 24000) -> None:
    """WAV escrito à mão com o campo de tamanho do chunk 'data' controlado (ex.: 0xFFFFFFFF)."""
    pcm = b"\x00\x00" * int(taxa * segundos)
    hdr = bytearray()
    hdr += b"RIFF" + struct.pack("<I", 36 + len(pcm)) + b"WAVE"
    hdr += b"fmt " + struct.pack("<IHHIIHH", 16, 1, 1, taxa, taxa * 2, 2, 16)
    hdr += b"data" + struct.pack("<I", tamanho_declarado)
    caminho.write_bytes(bytes(hdr) + pcm)


class _LeitorLimitado:
    """Envolve um arquivo binário e falha em read() sem limite ou acima de max_por_leitura."""

    def __init__(self, arquivo, max_por_leitura: int = 64):
        self._arquivo = arquivo
        self._max_por_leitura = max_por_leitura
        self.bytes_lidos = 0

    def read(self, size=-1):
        if size is None or size < 0 or size > self._max_por_leitura:
            raise AssertionError(f"read() excedeu o limite: size={size!r}")
        bloco = self._arquivo.read(size)
        self.bytes_lidos += len(bloco)
        return bloco

    def seek(self, offset, whence=0):
        return self._arquivo.seek(offset, whence)

    def fileno(self):
        return self._arquivo.fileno()

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return self._arquivo.__exit__(exc_type, exc, tb)


def _gravar_wav_esparso(caminho: Path, tamanho_pcm: int, taxa: int = 24000) -> None:
    hdr = bytearray()
    hdr += b"RIFF" + struct.pack("<I", 36 + tamanho_pcm) + b"WAVE"
    hdr += b"fmt " + struct.pack("<IHHIIHH", 16, 1, 1, taxa, taxa * 2, 2, 16)
    hdr += b"data" + struct.pack("<I", tamanho_pcm)
    with open(caminho, "wb") as f:
        f.write(hdr)
        f.truncate(len(hdr) + tamanho_pcm)


def _gravar_wav_com_junk_impar(caminho: Path, segundos: float = 2.0, taxa: int = 24000) -> None:
    pcm = b"\x00\x00" * int(taxa * segundos)
    junk = b"12345"  # tamanho ímpar -> exige 1 byte de alinhamento
    hdr = bytearray()
    hdr += b"RIFF" + struct.pack("<I", 4 + 24 + 8 + len(junk) + 1 + 8 + len(pcm)) + b"WAVE"
    hdr += b"fmt " + struct.pack("<IHHIIHH", 16, 1, 1, taxa, taxa * 2, 2, 16)
    hdr += b"JUNK" + struct.pack("<I", len(junk)) + junk + b"\x00"
    hdr += b"data" + struct.pack("<I", len(pcm))
    caminho.write_bytes(bytes(hdr) + pcm)


@unittest.skipIf(tts is None, "módulo tts indisponível")
class DuracaoWavDisfarcadoTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self._tmp.name)
        # Simula o Android sem ffprobe: o create_subprocess_exec falha e cai no plano B.
        patcher = mock.patch("tts.asyncio.create_subprocess_exec", side_effect=FileNotFoundError("ffprobe"))
        patcher.start()
        self.addCleanup(patcher.stop)

    def tearDown(self):
        self._tmp.cleanup()

    def _duracao(self, caminho: Path) -> float:
        return asyncio.run(tts.obter_duracao_ffprobe(str(caminho)))

    def test_wav_disfarcado_de_mp3_devolve_duracao_do_cabecalho(self):
        arq = self.dir / "capitulo.mp3"
        _gravar_wav_silencio(arq, segundos=2.0)
        self.assertAlmostEqual(2.0, self._duracao(arq), places=2)

    def test_duracao_considera_taxa_de_amostragem_do_arquivo(self):
        arq = self.dir / "taxa44.mp3"
        _gravar_wav_silencio(arq, segundos=3.0, taxa=44100)
        self.assertAlmostEqual(3.0, self._duracao(arq), places=2)

    def test_chunk_data_com_tamanho_0xFFFFFFFF_usa_tamanho_real_do_arquivo(self):
        arq = self.dir / "streaming.mp3"
        _gravar_wav_com_data(arq, tamanho_declarado=0xFFFFFFFF, segundos=2.0)
        self.assertAlmostEqual(2.0, self._duracao(arq), places=2)

    def test_chunk_data_maior_que_o_arquivo_usa_tamanho_real(self):
        arq = self.dir / "inconsistente.mp3"
        _gravar_wav_com_data(arq, tamanho_declarado=10_000_000, segundos=2.0)
        self.assertAlmostEqual(2.0, self._duracao(arq), places=2)

    def test_arquivo_que_nao_e_wav_nem_mp3_devolve_zero(self):
        arq = self.dir / "lixo.mp3"
        arq.write_bytes(b"\x01" * 200)
        self.assertEqual(0.0, self._duracao(arq))

    def _medir_bytes_lidos(self, caminho: Path) -> tuple[float, int]:
        real_open = open
        leitores = []

        def open_limitado(file, mode="r", *args, **kwargs):
            arq = real_open(file, mode, *args, **kwargs)
            if Path(file) == caminho and "b" in mode:
                leitor = _LeitorLimitado(arq, max_por_leitura=64)
                leitores.append(leitor)
                return leitor
            return arq

        with mock.patch("builtins.open", side_effect=open_limitado):
            duracao = tts._duracao_wav(str(caminho))
        self.assertEqual(1, len(leitores))
        return duracao, leitores[0].bytes_lidos

    def test_wav_esparso_48mb_le_quantidade_constante(self):
        pequeno = self.dir / "pequeno.mp3"
        grande = self.dir / "grande.mp3"
        _gravar_wav_esparso(pequeno, tamanho_pcm=48_000)  # 1 s
        _gravar_wav_esparso(grande, tamanho_pcm=48_000_000)  # 1000 s
        dur_p, lidos_p = self._medir_bytes_lidos(pequeno)
        dur_g, lidos_g = self._medir_bytes_lidos(grande)
        self.assertAlmostEqual(1.0, dur_p, places=2)
        self.assertAlmostEqual(1000.0, dur_g, places=2)
        self.assertEqual(lidos_p, lidos_g)
        self.assertLessEqual(lidos_g, 64)

    def test_chunk_junk_impar_preserva_alinhamento(self):
        arq = self.dir / "junk_impar.mp3"
        _gravar_wav_com_junk_impar(arq, segundos=2.5)
        self.assertAlmostEqual(2.5, self._duracao(arq), places=2)

    def test_chunk_data_vazio_devolve_zero(self):
        arq = self.dir / "vazio.mp3"
        _gravar_wav_esparso(arq, tamanho_pcm=0)
        self.assertEqual(0.0, tts._duracao_wav(str(arq)))

    def test_cabecalho_truncado_byterate_zero_e_erro_io_devolvem_zero(self):
        truncado = self.dir / "truncado.wav"
        truncado.write_bytes(b"RIFF\x24\x00\x00\x00WA")
        self.assertEqual(0.0, tts._duracao_wav(str(truncado)))

        byterate_zero = self.dir / "byterate_zero.wav"
        hdr = bytearray()
        hdr += b"RIFF" + struct.pack("<I", 36) + b"WAVE"
        hdr += b"fmt " + struct.pack("<IHHIIHH", 16, 1, 1, 24000, 0, 2, 16)
        hdr += b"data" + struct.pack("<I", 100)
        byterate_zero.write_bytes(bytes(hdr) + b"\x00" * 100)
        self.assertEqual(0.0, tts._duracao_wav(str(byterate_zero)))

        with mock.patch("builtins.open", side_effect=OSError("falha simulada")):
            self.assertEqual(0.0, tts._duracao_wav(str(byterate_zero)))


if __name__ == "__main__":
    unittest.main()
