import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parents[2] / "main" / "python"))

from text_normalizer import esquecer_vocabularios, normalizar, registrar_vocabulario


class _Casos(unittest.TestCase):
    def setUp(self):
        esquecer_vocabularios()

    def tearDown(self):
        esquecer_vocabularios()

    def _conferir(self, casos, **opcoes):
        for entrada, esperado in casos.items():
            with self.subTest(entrada=entrada):
                self.assertEqual(esperado, normalizar(entrada, "pt", **opcoes))


class ValorComRestoTest(_Casos):
    def test_nome_da_moeda_vai_para_o_fim_do_valor(self):
        self._conferir({
            "Custou R$ 2 mil e quinhentos.": "Custou dois mil e quinhentos reais.",
            "Custou R$ 2 mil e quinhentos reais à vista.": "Custou dois mil e quinhentos reais à vista.",
            "Pagou R$ 1 mil e cento e vinte e cinco por mês.": "Pagou mil e cento e vinte e cinco reais por mês.",
            "R$ 2 mil e 500": "dois mil e quinhentos reais",
            "US$ 3 mil e duzentos, disse.": "três mil e duzentos dólares, disse.",
            "R$ 2 milhões e quinhentos mil.": "dois milhões e quinhentos mil reais.",
            "R$ 1 milhão e 300 mil de lucro": "um milhão e trezentos mil reais de lucro",
            "R$ 2 bilhões e 300 milhões.": "dois bilhões e trezentos milhões de reais.",
        })

    def test_outra_coisa_contada_depois_do_valor_nao_entra(self):
        self._conferir({
            "Pagou R$ 15 mil e dois anos depois saiu.": "Pagou quinze mil reais e dois anos depois saiu.",
            "Juntou R$ 2 mil e cem pessoas.": "Juntou dois mil reais e cem pessoas.",
            "Levou R$ 15 mil e vinte e dois livros.": "Levou quinze mil reais e vinte e dois livros.",
            "Ganhou R$ 2 mil reais e cem de bônus.": "Ganhou dois mil reais e cem de bônus.",
            "R$ 2 milhões e meio": "dois milhões e meio de reais",
        })


class AnoAbreviadoTest(_Casos):
    def test_intervalo_com_dois_algarismos(self):
        self._conferir({
            "A guerra de 1914-18 acabou.": "A guerra de mil novecentos e quatorze a dezoito acabou.",
            "A guerra de 1914–18 acabou.": "A guerra de mil novecentos e quatorze a dezoito acabou.",
            "Em 1904-05, chovia.": "Em mil novecentos e quatro a cinco, chovia.",
            "Temporada 2020-21.": "Temporada dois mil e vinte a vinte e um.",
        })

    def test_codigo_mes_e_ordem_trocada_ficam(self):
        for entrada in ("Data 2020-12.", "Conta 1534-56.", "Peça 1234-56.", "1918-14", "1914-18-20", "Cep 1914-18",
                        "Conta n. 1914-18", "Código: 1914-18", "Conta corrente 1914-18"):
            with self.subTest(entrada=entrada):
                self.assertEqual(entrada, normalizar(entrada, "pt"))

    def test_protocolo_com_numero_ordinal_nao_vira_intervalo(self):
        self.assertIn("2001-13", normalizar("Protocolo n.º 2001-13", "pt"))


class FracaoComMedidaNoFimTest(_Casos):
    def test_primeira_fracao_concorda_com_a_medida(self):
        self._conferir({
            "Misture 1/2 e 1/4 de xícara": "Misture meia e um quarto de xícara",
            "Use 1/2 ou 3/4 xícara": "Use meia ou três quartos de xícara",
            "Misture 1/2 e 1/4 de litro": "Misture meio e um quarto de litro",
            "1/2 e 1/4 kg": "meio e um quarto de quilo",
        })


class InicialOuRuaTest(_Casos):
    def test_ano_depois_do_nome_e_pessoa(self):
        for entrada in ("O filósofo R. Descartes, 1596", "Escrito por R. Descartes, 1637.", "Vi R. Silva, 45 anos."):
            with self.subTest(entrada=entrada):
                self.assertEqual(entrada, normalizar(entrada, "pt"))

    def test_endereco_continua_rua(self):
        self._conferir({
            "R. Augusta, 1500": "rua Augusta, 1500",
            "Moro na R. Augusta, 1500.": "Moro na rua Augusta, 1500.",
            "Visite a R. Augusta, 1500": "Visite a rua Augusta, 1500",
            "Clínica Vida (R. Augusta, 1500)": "Clínica Vida (rua Augusta, 1500)",
            "O endereço é R. Augusta, 1500": "O endereço é rua Augusta, 1500",
            "Endereço: R. da Bahia, 1148": "Endereço: rua da Bahia, 1148",
            "Entregar em casa. R. Augusta, 100": "Entregar em casa. rua Augusta, 100",
            "Loja R. Augusta, nº 1500": "Loja rua Augusta, número mil e quinhentos",
        })


class VerboViTest(_Casos):
    def test_vi_maiusculo_antes_de_artigo_e_verbo(self):
        self._conferir({
            "Eu e Maria VI o mar.": "Eu e Maria vi o mar.",
            "Dom João VI o nomeou.": "Dom João sexto o nomeou.",
            "A rainha Maria II chegou.": "A rainha Maria segunda chegou.",
        })


class ReisDoLivroTest(_Casos):
    def test_sozinho_e_dolar(self):
        self._conferir({"Custou $500.": "Custou quinhentos dólares."})

    def test_trecho_que_fala_em_reis(self):
        self._conferir({
            "Pagou $500 réis.": "Pagou quinhentos réis.",
            "Dez mil-réis e mais $500.": "Dez mil-réis e mais quinhentos réis.",
            "Sem um tostão, devia $500.": "Sem um tostão, devia quinhentos dólares.",
        })

    def test_livro_que_usa_reis(self):
        for texto in ("O bonde custava 1$200 naquele tempo.", "Ganhava dez mil-réis."):
            registrar_vocabulario("livro", texto)
            self._conferir({"Custou $500.": "Custou quinhentos réis."})

    def test_livro_ou_conversao_que_fala_em_dolar_fica_em_dolar(self):
        registrar_vocabulario("livro", "O bonde custava 1$200, ou um dólar.")
        self._conferir({"Custou $500.": "Custou quinhentos dólares."})
        registrar_vocabulario("livro", "O bonde custava 1$200.")
        registrar_vocabulario("conversao", "Ele gastou US$ 20.")
        self._conferir({"Custou $500.": "Custou quinhentos dólares."})


if __name__ == "__main__":
    unittest.main()
