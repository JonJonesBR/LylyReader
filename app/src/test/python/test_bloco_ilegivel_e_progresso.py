import json
import os
import struct
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))
sys.path.insert(0, str(Path(__file__).parent))

import core_processor_android as core  # noqa: E402
from fabricas_audio import gravar, mp3_falso, wav_falso  # noqa: E402

JH = "0123456789abcdef"
# Bytes que não são RIFF nem quadro MP3: o mutagen não lê, então _duracao_ms_bloco devolve None.
LIXO = b"\x00" * 1000


def _wav_com_fmt_e_sem_data(byte_rate: int, bytes_extras: int) -> bytes:
    """WAV cortado: cabeçalho e chunk fmt válidos, sem chunk 'data', seguido de bytes que não formam um chunk."""
    fmt = struct.pack("<HHIIHH", 1, 1, 44100, byte_rate, 2, 16)
    return b"RIFF" + struct.pack("<I", 0) + b"WAVE" + b"fmt " + struct.pack("<I", len(fmt)) + fmt + b"\x01" * bytes_extras


class BlocoIlegivelTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.pasta = self.tmp.name
        os.makedirs(os.path.join(self.pasta, f"job_{JH}"))
        patch.object(core, "TEMP_DIR", self.pasta).start()
        self.addCleanup(patch.stopall)
        self.addCleanup(self.tmp.cleanup)
        self.addCleanup(core._zerar_job_ativo)
        self.saida = os.path.join(self.pasta, "final.mp3")

    def _pf(self) -> str:
        return os.path.join(self.pasta, f"job_{JH}", "progress.json")

    def test_mp3_ilegivel_sem_vizinhos_usa_6000_bytes_por_segundo(self):
        caminho = gravar(os.path.join(self.pasta, "ruim.mp3"), LIXO)
        self.assertIsNone(core._duracao_ms_bloco(caminho))
        self.assertEqual(1000 * 1000 // 6000, core._estimar_duracao_ms_bloco(caminho, []))

    def test_bloco_que_nao_existe_estima_zero(self):
        self.assertEqual(0, core._estimar_duracao_ms_bloco(os.path.join(self.pasta, "nao_existe.mp3"), []))

    def test_wav_com_riff_invalido_e_estimado_e_nao_vira_zero(self):
        caminho = gravar(os.path.join(self.pasta, "riff.mp3"), b"RIFF" + b"\x00" * 996)
        self.assertIsNone(core._duracao_ms_bloco(caminho))
        ok = gravar(os.path.join(self.pasta, "ok.mp3"), wav_falso(2400))
        _, duracoes, _ = core._inicios_dos_chunks([ok, caminho], [ok, caminho], self.saida, None, None)
        self.assertGreater(duracoes[caminho], 0)

    def test_wav_truncado_estima_pelo_byte_rate_do_fmt(self):
        caminho = gravar(os.path.join(self.pasta, "cortado.mp3"), _wav_com_fmt_e_sem_data(88200, 4000))
        self.assertIsNone(core._duracao_ms_bloco(caminho))
        self.assertEqual(3992000 // 88200, core._estimar_duracao_ms_bloco(caminho, []))

    def test_estimativa_pela_razao_do_vizinho_legivel(self):
        vizinho = gravar(os.path.join(self.pasta, "viz.mp3"), mp3_falso(4170))
        medido = core._duracao_ms_bloco(vizinho)
        self.assertGreater(medido, 0)
        ruim = gravar(os.path.join(self.pasta, "ruim.mp3"), LIXO)
        _, duracoes, _ = core._inicios_dos_chunks([vizinho, ruim], [vizinho, ruim], self.saida, None, None)
        esperado = 1000 * medido // os.path.getsize(vizinho)
        self.assertEqual(esperado, duracoes[ruim])
        self.assertNotEqual(1000 * 1000 // 6000, duracoes[ruim])

    def test_zero_de_checkpoint_antigo_e_medido_de_novo(self):
        ok = gravar(os.path.join(self.pasta, "ok.mp3"), wav_falso(2400))
        medido = core._duracao_ms_bloco(ok)
        self.assertGreater(medido, 0)
        _, duracoes, _ = core._inicios_dos_chunks([ok], [ok], self.saida, {0: 0}, None)
        self.assertEqual(medido, duracoes[ok])

    def test_wav_usa_o_byte_rate_do_proprio_bloco_antes_da_razao_do_vizinho(self):
        vizinho = gravar(os.path.join(self.pasta, "viz.mp3"), wav_falso(2400))
        caminho = gravar(os.path.join(self.pasta, "cortado.mp3"), _wav_com_fmt_e_sem_data(88200, 4000))
        referencia = [(vizinho, core._duracao_ms_bloco(vizinho))]
        self.assertEqual(3992000 // 88200, core._estimar_duracao_ms_bloco(caminho, referencia))

    def test_bloco_ilegivel_nao_vira_zero_no_mapa_de_capitulos(self):
        ok = gravar(os.path.join(self.pasta, "ok.mp3"), wav_falso(2400))
        ruim = gravar(os.path.join(self.pasta, "ruim.mp3"), LIXO)
        with patch.object(core.logger, "warning") as aviso:
            _, duracoes, _ = core._inicios_dos_chunks([ok, ruim], [ok, ruim], self.saida, None, None)
        self.assertGreater(duracoes[ruim], 0)
        aviso.assert_called()

    def test_previa_estima_bloco_ilegivel_em_vez_de_zero(self):
        gravar(os.path.join(self.pasta, f"job_{JH}", "part_0.mp3"), wav_falso(2400))
        gravar(os.path.join(self.pasta, f"job_{JH}", "part_1.mp3"), LIXO)
        with open(self._pf(), "w") as f:
            json.dump({"completed": [0, 1]}, f)
        core._job_ativo.update(jh=JH, total=2)

        with patch.object(core, "_limitar_por_duracao", wraps=core._limitar_por_duracao) as limitar:
            core._arquivos_da_previa()

        duracoes = limitar.call_args[0][1]
        self.assertEqual(100, duracoes[0])
        self.assertGreater(duracoes[1], 0)
        with open(self._pf()) as f:
            self.assertNotIn("duracoes_ms", json.load(f))


class SalvarProgressoTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.pasta = self.tmp.name
        os.makedirs(os.path.join(self.pasta, f"job_{JH}"))
        patch.object(core, "TEMP_DIR", self.pasta).start()
        self.addCleanup(patch.stopall)
        self.addCleanup(self.tmp.cleanup)

    def _pf(self) -> str:
        return os.path.join(self.pasta, f"job_{JH}", "progress.json")

    def test_falha_de_escrita_nao_lanca_avisa_e_apaga_o_tmp(self):
        with patch.object(core.os, "replace", side_effect=OSError("disco cheio")), \
                patch.object(core.logger, "warning") as aviso:
            core._salvar_progresso(JH, {0}, {0: 1000})

        aviso.assert_called_once()
        self.assertFalse(os.path.exists(self._pf() + ".tmp"))
        self.assertFalse(os.path.exists(self._pf()))


if __name__ == "__main__":
    unittest.main()
