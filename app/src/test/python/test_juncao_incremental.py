import asyncio
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, patch

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))
sys.path.insert(0, str(Path(__file__).parent))

import core_processor_android as core  # noqa: E402
import tts  # noqa: E402
from fabricas_audio import gravar, mp3_falso, wav_falso  # noqa: E402

JH = "0123456789abcdef"


def _tamanho_mp3(i: int) -> int:
    return 600 + (i * 137) % 2400


class JuncaoIncrementalTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.pasta = self.tmp.name
        self.job = os.path.join(self.pasta, f"job_{JH}")
        os.makedirs(self.job)
        patch.object(core, "TEMP_DIR", self.pasta).start()
        # Android: sem FFmpeg. A junção cai na concatenação binária pura, que é o que se compara aqui.
        patch("tts.executar_ffmpeg", new=AsyncMock(return_value=False)).start()
        core._reset_cancelar()

    def tearDown(self):
        patch.stopall()
        core._reset_cancelar()
        self.tmp.cleanup()

    def _blocos_mp3(self, n: int) -> list:
        return [
            gravar(os.path.join(self.job, f"part_{i}.mp3"),
                   mp3_falso(_tamanho_mp3(i), com_id3=(i % 7 == 0), semente=i))
            for i in range(n)
        ]

    def _blocos_wav(self, n: int) -> list:
        return [
            gravar(os.path.join(self.job, f"part_{i}.mp3"), wav_falso(400 + (i * 53) % 900, semente=i))
            for i in range(n)
        ]

    def _direta(self, blocos: list, pausas: list) -> bytes:
        saida = os.path.join(self.pasta, "direta.mp3")
        self.assertTrue(asyncio.run(tts.concatenar_grupo_com_pausa(blocos, saida, 600, pausas)))
        with open(saida, "rb") as f:
            return f.read()

    def _juntar(self, blocos, pausas, **opcoes):
        with patch("tts.shutil.which", return_value=None):
            return asyncio.run(tts.concatenar_grupo_com_pausa(
                blocos, os.path.join(self.pasta, "final.mp3"), 600, pausas, estrito=True, **opcoes,
            ))

    def _comparar(self, blocos):
        pausas = [0, 160, 600, 15, 100, 200, 2000] * (1 + len(blocos) // 7)
        esperado = self._direta(blocos, pausas)
        progresso = []
        with patch("tts.intercalar_silencios", side_effect=AssertionError("pausa no disco")), \
                patch("tts._concatenar_lista", side_effect=AssertionError("lote no disco")):
            self.assertTrue(self._juntar(blocos, pausas, on_progress=progresso.append))
        self.assertEqual(esperado, Path(self.pasta, "final.mp3").read_bytes())
        self.assertEqual(sorted(progresso), progresso)
        self.assertGreater(len(progresso), 1)
        self.assertEqual(1.0, progresso[-1])

    def test_mp3_com_id3_e_pausas_igual_a_juncao_em_lotes(self):
        self._comparar(self._blocos_mp3(121))

    def test_wav_com_pausas_igual_a_juncao_em_lotes(self):
        self._comparar(self._blocos_wav(103))

    def test_nao_gera_pausa_que_a_sincronia_nao_reconhece(self):
        blocos = self._blocos_wav(2)
        with patch("tts._formato_wav", return_value=None):
            self.assertFalse(self._juntar(blocos, [100, 0]))
            self.assertTrue(self._juntar(blocos, [0, 0]))

    def test_nao_reutiliza_pausa_antiga(self):
        blocos = self._blocos_mp3(50)
        self.assertTrue(self._juntar(blocos, [600] * 50))
        self.assertTrue(self._juntar(blocos, [300] * 50))
        self.assertEqual(self._direta(blocos, [300] * 50), Path(self.pasta, "final.mp3").read_bytes())

    def test_formato_misto_falha_nas_duas_ordens(self):
        blocos = self._blocos_mp3(50)
        gravar(blocos[-1], wav_falso(400))
        self.assertFalse(self._juntar(blocos, [0] * 50))
        self.assertFalse(self._juntar(blocos[::-1], [0] * 50))

    def test_bloco_alterado_e_lido_de_novo(self):
        blocos = self._blocos_mp3(50)
        self.assertTrue(self._juntar(blocos, [0] * 50))
        gravar(blocos[5], mp3_falso(900, semente=9))
        self.assertTrue(self._juntar(blocos, [0] * 50))
        self.assertEqual(self._direta(blocos, [0] * 50), Path(self.pasta, "final.mp3").read_bytes())

    def test_bloco_faltando_ou_truncado_aborta_a_juncao(self):
        blocos = self._blocos_wav(120)
        ultimo = Path(blocos[-1])
        ultimo.write_bytes(ultimo.read_bytes()[:-1])
        self.assertFalse(self._juntar(blocos, [600] * 120))
        ultimo.unlink()
        self.assertFalse(self._juntar(blocos, [600] * 120))

    def test_taxa_de_amostragem_diferente_aborta_a_juncao(self):
        blocos = self._blocos_wav(52)
        with open(blocos[-1], "r+b") as f:
            f.seek(24)
            f.write((44100).to_bytes(4, "little"))
        self.assertFalse(self._juntar(blocos, [600] * 52))

    def test_cancelamento_durante_copia_preserva_originais(self):
        blocos = self._blocos_mp3(120)
        chamadas = iter([False] * 55 + [True])
        with self.assertRaises(tts.JuncaoCancelada):
            self._juntar(blocos, [600] * 120, cancelado=lambda: next(chamadas))
        self.assertTrue(all(Path(b).is_file() for b in blocos))

    def test_limpar_lotes_antigos_apaga_so_os_lotes(self):
        blocos = self._blocos_mp3(50)
        Path(self.job, "batch_0.mp3").write_bytes(mp3_falso(600))
        Path(self.job, "batch_0.json").write_text("{}")
        core._limpar_lotes(JH)
        self.assertFalse(list(Path(self.job).glob("batch_*")))
        self.assertTrue(all(os.path.exists(b) for b in blocos))

    def test_cancelamento_entre_lotes_levanta_juncao_cancelada_sem_gravar_saida(self):
        blocos = self._blocos_mp3(120)
        saida = os.path.join(self.pasta, "final.mp3")
        chamadas = [0]

        def cancelado() -> bool:
            chamadas[0] += 1
            return chamadas[0] > 2  # 1ª checagem (entrada) e 2ª (1º lote) passam; a 3ª (2º lote) cancela

        with self.assertRaises(tts.JuncaoCancelada):
            asyncio.run(tts.concatenar_grupo(blocos, saida, cancelado=cancelado))
        self.assertFalse(os.path.exists(saida))
        self.assertEqual(3, chamadas[0])
        self.assertFalse(any(nome.startswith("_lote") for nome in os.listdir(self.pasta)))

    def test_cancelamento_antes_da_juncao_nao_grava_saida(self):
        blocos = self._blocos_mp3(3)
        saida = os.path.join(self.pasta, "final.mp3")
        with self.assertRaises(tts.JuncaoCancelada):
            asyncio.run(tts.concatenar_grupo_com_pausa(blocos, saida, 600, None, cancelado=lambda: True))
        self.assertFalse(os.path.exists(saida))

    def test_cancelamento_preserva_blocos_e_checkpoint_e_limpa_lotes(self):
        blocos = self._blocos_mp3(50)
        Path(self.job, "batch_0.mp3").write_bytes(mp3_falso(600))
        core._salvar_progresso(JH, set(range(50)), {i: 100 for i in range(50)})
        core.cancelar()
        retorno = core._retorno_cancelado(JH)
        self.assertFalse(retorno["ok"])
        self.assertEqual(JH, retorno["job"])
        self.assertTrue(all(os.path.exists(b) for b in blocos))
        self.assertTrue(os.path.exists(os.path.join(self.job, "progress.json")))
        self.assertFalse(list(Path(self.job).glob("batch_*")))


if __name__ == "__main__":
    unittest.main()
