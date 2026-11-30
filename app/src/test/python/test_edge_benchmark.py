import sys
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).parents[4] / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import edge_benchmark  # noqa: E402


class EdgeBenchmarkEstatisticasTest(unittest.TestCase):
    def test_calcular_percentil_ignora_none_e_lista_vazia(self):
        self.assertIsNone(edge_benchmark.calcular_percentil([], 50))
        self.assertIsNone(edge_benchmark.calcular_percentil([None, None], 95))
        self.assertEqual(200.0, edge_benchmark.calcular_percentil([400.0, None, 100.0, 200.0, 300.0], 50))
        self.assertEqual(400.0, edge_benchmark.calcular_percentil([400.0, None, 100.0, 200.0, 300.0], 95))

    def test_resumir_lote_calcula_vazao_taxa_de_falha_e_percentis(self):
        blocos = [
            {
                "idx": 0,
                "chars": 1500,
                "ok": True,
                "tentativas": 1,
                "retries": 0,
                "conexao_ms": 100.0,
                "primeiro_byte_ms": 300.0,
                "total_ms": 1000.0,
            },
            {
                "idx": 1,
                "chars": 1500,
                "ok": True,
                "tentativas": 2,
                "retries": 1,
                "conexao_ms": 200.0,
                "primeiro_byte_ms": 500.0,
                "total_ms": 2500.0,
            },
            {
                "idx": 2,
                "chars": 1500,
                "ok": True,
                "tentativas": 1,
                "retries": 0,
                "conexao_ms": 150.0,
                "primeiro_byte_ms": 400.0,
                "total_ms": 1500.0,
            },
            {
                "idx": 3,
                "chars": 1500,
                "ok": False,
                "tentativas": 3,
                "retries": 2,
                "conexao_ms": None,
                "primeiro_byte_ms": None,
                "total_ms": 6000.0,
            },
        ]

        resumo = edge_benchmark.resumir_lote(chunk_limite=1500, blocos=blocos, tempo_parede_s=10.0)

        self.assertEqual(1500, resumo["chunk_limite"])
        self.assertEqual(4, resumo["blocos_total"])
        self.assertEqual(3, resumo["blocos_ok"])
        self.assertEqual(1, resumo["blocos_falhos"])
        self.assertEqual(7, resumo["tentativas_total"])
        self.assertEqual(3, resumo["retries_total"])
        self.assertEqual(4, resumo["tentativas_falhas"])
        self.assertAlmostEqual(0.25, resumo["taxa_falha_blocos"])
        self.assertAlmostEqual(4 / 7, resumo["taxa_falha_tentativas"], places=4)
        self.assertEqual(6000, resumo["chars_total"])
        self.assertEqual(4500, resumo["chars_ok"])
        self.assertAlmostEqual(450.0, resumo["vazao_chars_s"])

        # Apenas blocos OK entram em p50/p95: [100, 150, 200], [300, 400, 500], [1000, 1500, 2500]
        self.assertEqual(150.0, resumo["conexao_ms_p50"])
        self.assertEqual(200.0, resumo["conexao_ms_p95"])
        self.assertEqual(400.0, resumo["primeiro_byte_ms_p50"])
        self.assertEqual(500.0, resumo["primeiro_byte_ms_p95"])
        self.assertEqual(1500.0, resumo["total_ms_p50"])
        self.assertEqual(2500.0, resumo["total_ms_p95"])

    def test_resumir_lote_vazio_ou_todos_falhos_nao_quebra(self):
        vazio = edge_benchmark.resumir_lote(2500, [], 0.0)
        self.assertEqual(0, vazio["blocos_total"])
        self.assertEqual(0.0, vazio["taxa_falha_blocos"])
        self.assertEqual(0.0, vazio["vazao_chars_s"])
        self.assertIsNone(vazio["total_ms_p50"])

        todos_falhos = edge_benchmark.resumir_lote(
            2500,
            [{"idx": 0, "chars": 2500, "ok": False, "tentativas": 2, "total_ms": 4000.0}],
            4.0,
        )
        self.assertEqual(1.0, todos_falhos["taxa_falha_blocos"])
        self.assertEqual(0.0, todos_falhos["vazao_chars_s"])
        self.assertIsNone(todos_falhos["total_ms_p95"])

    def test_formatar_tabela_markdown_inclui_colunas_e_valores(self):
        resumo = edge_benchmark.resumir_lote(
            2500,
            [
                {
                    "idx": 0,
                    "chars": 2500,
                    "ok": True,
                    "tentativas": 1,
                    "conexao_ms": 120.0,
                    "primeiro_byte_ms": 350.0,
                    "total_ms": 1800.0,
                }
            ],
            2.0,
        )
        md = edge_benchmark.formatar_tabela_markdown(
            [{"resumo": resumo}],
            metadata={
                "edge_tts_versao": "7.3.1",
                "voz": "pt-BR-ThalitaMultilingualNeural",
                "workers_inicial": 8,
                "workers_teto": 10,
                "pausa_entre_requisicoes_s": 0.18,
                "dry_run": True,
            },
        )
        self.assertIn("edge-tts==7.3.1", md)
        self.assertIn("| 2500 | 1/1 | 0 | 0.0% | 1250.00 | 120.0 / 120.0 | 350.0 / 350.0 | 1800.0 / 1800.0 | 2.00 |", md)


if __name__ == "__main__":
    unittest.main()
