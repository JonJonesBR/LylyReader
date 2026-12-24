import json
import sys
import time
import unittest
from pathlib import Path

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import limpeza_v1
import migracao_limpeza


def _sem_apagar(paragrafos, formato="epub", idioma="pt", blacklist=None):
    """Limpeza de teste: não apaga nem reescreve nenhum parágrafo."""
    return list(paragrafos), 0


def _tudo_diferente(paragrafos, formato="epub", idioma="pt", blacklist=None):
    """Limpeza de teste: reescreve todo parágrafo, sem nada em comum com o antigo."""
    return ["xyz qwe" for _ in paragrafos], 0


def _apaga_o_do_meio(paragrafos, formato="epub", idioma="pt", blacklist=None):
    """Limpeza de teste: apaga o parágrafo de índice 1 (vira vazio, e a saída fica sem ele)."""
    return [texto if indice != 1 else "" for indice, texto in enumerate(paragrafos)], 0


class LimpezaV1CongeladaTest(unittest.TestCase):
    EXEMPLOS = [
        ["Sumário", "Capítulo 1 .......... 3", "Capítulo 2 .......... 9", "Texto narrativo que segue."],
        ["Dedicatória", "Aos meus pais.", "Para minha surpresa, choveu.", "Fim."],
        ["Dr. Lima chegou às 10h.", "Custou R$ 10,50 em 12/03/2020.", "capítulo IV", "42", "***"],
        ["Ele disse¹ que sim[12].", "[1] Nota de rodapé.", "1. A partida", "Texto final."],
    ]

    def _pdf_com_cabecalho(self):
        paragrafos = []
        for numero in range(1, 26):
            paragrafos.append("Livro de Exemplo - Página %d" % numero)
            paragrafos.append("Parágrafo %d com texto narrativo, vírgulas e um número 1.234." % numero)
        paragrafos.append("Anúncio da editora que aparece no fim.")
        return paragrafos

    # Saídas da limpeza v1 gravadas à mão (congeladas): não podem mudar com a limpeza atual.
    SAIDAS_V1 = [
        (["", "", "", ""], 4),
        (["", "", "", "Fim."], 3),
        (["doutor Lima chegou às 10h.",
          "Custou dez reais e cinquenta centavos em doze de março de dois mil e vinte.",
          "capítulo quatro", "", ""], 2),
        (["Ele disse que sim.", "", "1. A partida", "Texto final."], 1),
    ]

    def test_v1_congelada_repete_a_limpeza_de_hoje(self):
        for formato in ("epub", "pdf"):
            for exemplo, (esperado, removidas) in zip(self.EXEMPLOS, self.SAIDAS_V1):
                with self.subTest(formato=formato, exemplo=exemplo):
                    obtido = limpeza_v1.smart_clean_paragraphs_for_tts(exemplo, formato, "pt", [])
                    self.assertEqual((esperado, removidas), obtido)

    def test_v1_congelada_com_pdf_cabecalho_blacklist_e_idiomas(self):
        paragrafos = self._pdf_com_cabecalho()
        blacklist = ["Anúncio da editora"]
        esperado = []
        for numero in range(1, 26):
            esperado.append("Livro de Exemplo - Página %d" % numero)
            esperado.append("Parágrafo %d com texto narrativo, vírgulas e um número 1.234." % numero)
        esperado.append("que aparece no fim.")
        for idioma in ("pt", "en", "es"):
            with self.subTest(idioma=idioma):
                obtido = limpeza_v1.smart_clean_paragraphs_for_tts(paragrafos, "pdf", idioma, blacklist)
                self.assertEqual((esperado, 1), obtido)


class MigrarTest(unittest.TestCase):
    def test_mapa_quando_paragrafo_apagado_volta(self):
        paragrafos = ["A.", "Para minha surpresa, choveu.", "B."]
        resultado = migracao_limpeza.migrar(paragrafos, "epub", "pt", [], 1, [], limpeza_atual=_sem_apagar)
        self.assertEqual(["A.", "B."], resultado["antigos"])
        self.assertEqual(["A.", "Para minha surpresa, choveu.", "B."], resultado["novos"])
        self.assertEqual([0, 2], resultado["mapa"])
        self.assertEqual([True, True], resultado["exatos"])

    def test_destaque_segue_o_texto(self):
        # A limpeza antiga lê "Dr." como "doutor"; a atual deixa o texto como está.
        paragrafos = ["Dr. Lima chegou."]
        itens = [{"id": "d1", "indice": 0, "inicio": 7, "fim": 11}]
        resultado = migracao_limpeza.migrar(paragrafos, "epub", "pt", [], 1, itens, limpeza_atual=_sem_apagar)
        self.assertEqual("doutor Lima chegou.", resultado["antigos"][0])
        item = resultado["itens"][0]
        self.assertEqual("Lima", item["trecho"])
        self.assertEqual(("d1", 0), (item["id"], item["indice"]))

    def test_paragrafo_sem_correspondencia_nao_perde_item(self):
        paragrafos = ["Texto antigo longo.", "Outro parágrafo."]
        itens = [
            {"id": "d1", "indice": 0, "inicio": 2, "fim": 6},
            {"id": "m1", "indice": 1, "inicio": 0, "fim": 0},
        ]
        resultado = migracao_limpeza.migrar(
            paragrafos, "epub", "pt", [], 1, itens,
            limpeza_atual=_tudo_diferente, limpeza_antiga=_sem_apagar,
        )
        self.assertEqual(len(itens), len(resultado["itens"]))
        self.assertEqual(["d1", "m1"], [item["id"] for item in resultado["itens"]])
        destaque, marcador = resultado["itens"]
        self.assertTrue(destaque["trecho"])
        self.assertEqual((0, 0), (marcador["inicio"], marcador["fim"]))

    def test_marcador_fica_com_inicio_e_fim_zero(self):
        paragrafos = ["A.", "B."]
        itens = [{"id": "m1", "indice": 1, "inicio": 0, "fim": 0}]
        resultado = migracao_limpeza.migrar(paragrafos, "epub", "pt", [], 1, itens, limpeza_atual=_sem_apagar)
        self.assertEqual((1, 0, 0, ""), (
            resultado["itens"][0]["indice"], resultado["itens"][0]["inicio"],
            resultado["itens"][0]["fim"], resultado["itens"][0]["trecho"],
        ))

    def test_migrar_json_devolve_as_cinco_chaves(self):
        saida = json.loads(migracao_limpeza.migrar_json(
            json.dumps(["A.", "B."]), "epub", "pt", "[]", 1, json.dumps([]),
        ))
        self.assertEqual({"antigos", "novos", "mapa", "exatos", "itens"}, set(saida))

    def test_casa_em_casamento_com_texto_igual_nao_muda(self):
        itens = [{"id": "d1", "indice": 0, "inicio": 0, "fim": 4}]
        resultado = migracao_limpeza.migrar(
            ["casamento"], "epub", "pt", [], 1, itens,
            limpeza_atual=_sem_apagar, limpeza_antiga=_sem_apagar,
        )
        self.assertEqual((0, 4, "casa"), (resultado["itens"][0]["inicio"], resultado["itens"][0]["fim"],
                                          resultado["itens"][0]["trecho"]))

    def test_gato_em_paragrafo_removido_cobre_o_paragrafo_todo(self):
        paragrafos = ["Primeiro.", "O gato dormiu.", "Último."]
        itens = [{"id": "d1", "indice": 1, "inicio": 2, "fim": 6}]
        resultado = migracao_limpeza.migrar(
            paragrafos, "epub", "pt", [], 1, itens,
            limpeza_atual=_apaga_o_do_meio, limpeza_antiga=_sem_apagar,
        )
        self.assertEqual([True, False, True], resultado["exatos"])
        # O parágrafo "O gato dormiu." sumiu: o destaque vai para o próximo parágrafo que existe, inteiro.
        item = resultado["itens"][0]
        self.assertEqual(("Último.", 1, 0), (item["trecho"], item["indice"], item["inicio"]))

    def test_inicio_utf16_depois_de_emoji(self):
        # "😀" ocupa duas unidades UTF-16: "Lima" começa em 3 (e não em 2, como em code points).
        paragrafos = ["😀 Lima chegou."]
        itens = [{"id": "d1", "indice": 0, "inicio": 3, "fim": 7}]
        resultado = migracao_limpeza.migrar(
            paragrafos, "epub", "pt", [], 1, itens,
            limpeza_atual=_sem_apagar, limpeza_antiga=_sem_apagar,
        )
        item = resultado["itens"][0]
        self.assertEqual("Lima", item["trecho"])
        self.assertEqual((3, 7), (item["inicio"], item["fim"]))

    def test_paragrafo_grande_com_cinco_destaques_e_rapido(self):
        texto = " ".join("palavra%d" % n for n in range(2500))
        itens = [{"id": "d%d" % n, "indice": 0, "inicio": 100 * n, "fim": 100 * n + 8} for n in range(5)]
        inicio = time.time()
        resultado = migracao_limpeza.migrar(
            [texto], "epub", "pt", [], 1, itens,
            limpeza_atual=_tudo_diferente, limpeza_antiga=_sem_apagar,
        )
        self.assertLess(time.time() - inicio, 2.0)
        self.assertEqual(5, len(resultado["itens"]))

    def test_total_salvo_de_outra_divisao_reescala_o_indice(self):
        paragrafos = ["P%d." % n for n in range(50)]
        itens = [{"id": "m1", "indice": 49, "inicio": 0, "fim": 0}]
        com_total = migracao_limpeza.migrar(
            paragrafos, "epub", "pt", [], 1, itens, total_salvo=100,
            limpeza_atual=_sem_apagar, limpeza_antiga=_sem_apagar,
        )
        sem_total = migracao_limpeza.migrar(
            paragrafos, "epub", "pt", [], 1, itens,
            limpeza_atual=_sem_apagar, limpeza_antiga=_sem_apagar,
        )
        # 49 de 100 cai em 24 de 50 (arredondado pelo mais próximo, como reescalarPosicaoLeitura).
        self.assertEqual(24, com_total["itens"][0]["indice"])
        self.assertEqual(49, sem_total["itens"][0]["indice"])


if __name__ == "__main__":
    unittest.main()
