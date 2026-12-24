import sys
import unittest
from pathlib import Path


PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

from text_normalizer import normalizar


class DecimaisTest(unittest.TestCase):
    """A parte decimal é lida como aparece no texto ('3,5' → cinco, não cinquenta)."""

    def test_porcentagem_decimal(self):
        self.assertEqual(normalizar("Subiu 3,5%.", "pt-BR"), "Subiu três vírgula cinco por cento.")

    def test_unidade_decimal(self):
        self.assertEqual(normalizar("Pesa 2,5 kg.", "pt-BR"), "Pesa dois vírgula cinco quilos.")

    def test_decimal_com_zero_a_esquerda_e_com_duas_casas(self):
        self.assertEqual(normalizar("Deu 2,05%.", "pt-BR"), "Deu dois vírgula zero cinco por cento.")
        self.assertEqual(normalizar("Deu 3,50%.", "pt-BR"), "Deu três vírgula cinquenta por cento.")

    def test_decimal_inteiro_nao_le_virgula(self):
        self.assertEqual(normalizar("Deu 5,0%.", "pt-BR"), "Deu cinco por cento.")

    def test_milhar_com_ponto_e_lido_como_inteiro(self):
        self.assertEqual(normalizar("Pesa 1.234 kg.", "pt-BR"), "Pesa mil duzentos e trinta e quatro quilos.")

    def test_moeda_real_continua_igual(self):
        self.assertIn("vinte e cinco reais e cinquenta centavos", normalizar("Custa R$ 25,50.", "pt-BR"))


class AbreviacaoCapTest(unittest.TestCase):
    def test_cap_seguido_de_numero_ou_romano_e_capitulo(self):
        self.assertEqual(normalizar("Veja o Cap. 7.", "pt-BR"), "Veja o capítulo sete.")
        self.assertEqual(normalizar("Veja o cap. 12.", "pt-BR"), "Veja o capítulo doze.")
        self.assertEqual(normalizar("Veja o Cap. IV.", "pt-BR"), "Veja o capítulo quatro.")

    def test_cap_seguido_de_nome_continua_capitao(self):
        self.assertEqual(normalizar("O Cap. Nemo chegou.", "pt-BR"), "O capitão Nemo chegou.")


class SaoEMoedasTest(unittest.TestCase):
    def test_s_ponto_diante_de_nome_proprio_e_sao(self):
        self.assertEqual(normalizar("Nasceu em S. Paulo.", "pt-BR"), "Nasceu em são Paulo.")
        self.assertEqual(normalizar("Sta. Ana e S. João.", "pt-BR"), "santa Ana e são João.")

    def test_s_minusculo_solto_nao_vira_sul(self):
        self.assertEqual(normalizar("Ele disse s. e foi.", "pt-BR"), "Ele disse s. e foi.")

    def test_euro_depois_do_valor(self):
        self.assertEqual(
            normalizar("Custou 1.234,56 €.", "pt-BR"),
            "Custou mil duzentos e trinta e quatro euros e cinquenta e seis centavos.",
        )
        self.assertEqual(normalizar("Pagou 50 € hoje.", "pt-BR"), "Pagou cinquenta euros hoje.")

    def test_dolar_com_prefixo(self):
        self.assertEqual(normalizar("US$ 10,50", "pt-BR"), "dez dólares e cinquenta centavos")


class IniciaisEAbreviacoesTest(unittest.TestCase):
    """Iniciais de nomes ficam intactas; abreviações só viram palavra no contexto certo."""

    def test_iniciais_de_nomes_ficam_intactas(self):
        self.assertEqual(normalizar("C. S. Lewis escreveu.", "pt-BR"), "C. S. Lewis escreveu.")
        self.assertEqual(normalizar("George R. R. Martin escreveu.", "pt-BR"), "George R. R. Martin escreveu.")
        self.assertEqual(normalizar("J. R. R. Tolkien escreveu.", "pt-BR"), "J. R. R. Tolkien escreveu.")
        self.assertEqual(normalizar("R. L. Stevenson escreveu.", "pt-BR"), "R. L. Stevenson escreveu.")
        self.assertEqual(normalizar("Robert R. Livingston escreveu.", "pt-BR"), "Robert R. Livingston escreveu.")
        self.assertEqual(normalizar("D. H. Lawrence escreveu.", "pt-BR"), "D. H. Lawrence escreveu.")
        self.assertEqual(normalizar("S. S. Van Dine escreveu.", "pt-BR"), "S. S. Van Dine escreveu.")
        self.assertEqual(normalizar("R. Descartes escreveu.", "pt-BR"), "R. Descartes escreveu.")
        self.assertEqual(normalizar("S. Holmes entrou.", "pt-BR"), "S. Holmes entrou.")

    def test_s_diante_de_santo_comum_vira_sao_ou_santo(self):
        self.assertEqual(normalizar("S. Paulo e S. João.", "pt-BR"), "são Paulo e são João.")
        self.assertEqual(normalizar("Fica em S. Antônio.", "pt-BR"), "Fica em santo Antônio.")

    def test_sa_de_sociedade_e_esse_a(self):
        self.assertEqual(normalizar("A Petrobras S.A. lucrou.", "pt-BR"), "A Petrobras esse á lucrou.")
        self.assertEqual(normalizar("Era a Oi S.A. Depois mudou.", "pt-BR"), "Era a Oi esse á. Depois mudou.")
        self.assertEqual(normalizar("O S. A. Silva veio.", "pt-BR"), "O S. A. Silva veio.")

    def test_rua_com_numero_e_rua_com_preposicao(self):
        self.assertEqual(normalizar("Morava na R. Augusta, 100.", "pt-BR"), "Morava na rua Augusta, 100.")
        self.assertEqual(normalizar("Fica na R. das Flores.", "pt-BR"), "Fica na rua das Flores.")
        self.assertEqual(normalizar("Mora na R. Direita, nº 5.", "pt-BR"), "Mora na rua Direita, número cinco.")

    def test_etc_no_meio_e_no_fim_de_frase(self):
        self.assertEqual(normalizar("ele gostou, etc. Depois saiu.", "pt-BR"), "ele gostou, etcetera. Depois saiu.")
        self.assertEqual(normalizar("maçãs, etc. e tal", "pt-BR"), "maçãs, etcetera e tal")
        self.assertEqual(normalizar("Comprou pão, etc.", "pt-BR"), "Comprou pão, etcetera.")
        self.assertEqual(normalizar("Comprou pão, etc., e leite.", "pt-BR"), "Comprou pão, etcetera, e leite.")
        self.assertEqual(normalizar("Comprou (pão, etc.) hoje.", "pt-BR"), "Comprou (pão, etcetera) hoje.")

    def test_seculo_paginas_inciso_paragrafo_apartamento(self):
        self.assertEqual(normalizar("séc. XIX", "pt-BR"), "século dezenove")
        self.assertEqual(normalizar("No séc. XIX.", "pt-BR"), "No século dezenove.")
        self.assertEqual(normalizar("págs. 10-15", "pt-BR"), "páginas dez a quinze")
        self.assertEqual(normalizar("inc. II, § 2º", "pt-BR"), "inciso dois, parágrafo segundo")
        self.assertEqual(normalizar("apto. 12", "pt-BR"), "apartamento doze")
        self.assertEqual(normalizar("p. ex.", "pt-BR"), "por exemplo")

    def test_edicao(self):
        self.assertEqual(normalizar("2ª ed. revista", "pt-BR"), "segunda edição revista")
        self.assertEqual(normalizar("Saiu a 3. ed. Depois sumiu.", "pt-BR"), "Saiu a terceira edição. Depois sumiu.")
        self.assertEqual(normalizar("ed. 5", "pt-BR"), "edição cinco")
        self.assertEqual(normalizar("Red. Ed. Moderna", "pt-BR"), "Red. Ed. Moderna")

    def test_dom_e_dona_so_antes_de_nomes_da_lista(self):
        self.assertEqual(normalizar("D. Pedro II", "pt-BR"), "dom Pedro segundo")
        self.assertEqual(normalizar("D. Maria chegou.", "pt-BR"), "dona Maria chegou.")
        self.assertEqual(normalizar("D. Antônio chegou.", "pt-BR"), "D. Antônio chegou.")

    def test_romano_de_reis_e_papas_nao_vira_palavra(self):
        self.assertEqual(normalizar("O rei D. João VI chegou.", "pt-BR"), "O rei dom João sexto chegou.")
        self.assertEqual(normalizar("Pio XII e Paulo VI.", "pt-BR"), "Pio doze e Paulo sexto.")
        self.assertEqual(normalizar("EU VI O MAR", "pt-BR"), "Eu vi o mar")

    def test_series_de_romanos(self):
        casos = {
            "Entre os séculos XV e XVI, Portugal": "Entre os séculos quinze e dezesseis, Portugal",
            "sécs. XV, XVI e XVII.": "séculos quinze, dezesseis e dezessete.",
            "séculos XVIII-XIX": "séculos dezoito a dezenove",
            "caps. I a III": "capítulos um a três",
        }
        for entrada, esperado in casos.items():
            with self.subTest(entrada=entrada):
                self.assertEqual(normalizar(entrada, "pt-BR"), esperado)

    def test_letras_milhares_e_nomes_nao_mudam(self):
        for frase in ("Partes C e D do anexo.", "Veja a página 1.234.", "Disse R. Dawkins em 3 livros."):
            with self.subTest(frase=frase):
                self.assertEqual(normalizar(frase, "pt-BR"), frase)
        self.assertEqual(
            normalizar("No capítulo 3 - 4 pessoas saíram.", "pt-BR"), "No capítulo três - 4 pessoas saíram."
        )
        self.assertEqual(normalizar("Veja a página 2.", "pt-BR"), "Veja a página dois.")

    def test_tratamentos_formais(self):
        self.assertEqual(normalizar("V. Exa. decide.", "pt-BR"), "Vossa Excelência decide.")
        self.assertEqual(normalizar("Exmo. Sr. Silva.", "pt-BR"), "excelentíssimo senhor Silva.")


if __name__ == "__main__":
    unittest.main()
