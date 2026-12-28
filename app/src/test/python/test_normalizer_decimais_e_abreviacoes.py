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


class UnidadesTest(unittest.TestCase):
    """Unidade no singular quando o valor é menor que 2; sigla maiúscula de rede (4G) não é grama."""

    def test_unidades_singular_e_plural(self):
        casos = {
            "Anda 1 km.": "Anda um quilômetro.",
            "Anda 2 km.": "Anda dois quilômetros.",
            "Pesa 1 kg.": "Pesa um quilo.",
            "Pesa 1,5 kg.": "Pesa um vírgula cinco quilo.",
            "Anda 0,5 km.": "Anda zero vírgula cinco quilômetro.",
            "Tem 1 m.": "Tem um metro.",
            "Pesa 200 g.": "Pesa duzentos gramas.",
            "Pesa 1 g.": "Pesa um grama.",
            "Pesa 10 Kg.": "Pesa dez quilos.",
            "Anda 5 KM.": "Anda cinco quilômetros.",
        }
        for entrada, esperado in casos.items():
            with self.subTest(entrada=entrada):
                self.assertEqual(normalizar(entrada, "pt-BR"), esperado)

    def test_velocidade_com_singular_e_plural(self):
        self.assertEqual(normalizar("Corre 3 km/h.", "pt-BR"), "Corre três quilômetros por hora.")
        self.assertEqual(normalizar("Corre 1 km/h.", "pt-BR"), "Corre um quilômetro por hora.")

    def test_milhar_com_pontos_e_unidade(self):
        self.assertEqual(
            normalizar("Viajou 1.234.567 km.", "pt-BR"),
            "Viajou um milhão duzentos e trinta e quatro mil quinhentos e sessenta e sete quilômetros.",
        )
        self.assertEqual(normalizar("Andou 1.234 km.", "pt-BR"), "Andou mil duzentos e trinta e quatro quilômetros.")

    def test_minutos_colados_ou_com_espaco(self):
        self.assertEqual(normalizar("Dura 45min.", "pt-BR"), "Dura quarenta e cinco minutos.")
        self.assertEqual(normalizar("Dura 45 min.", "pt-BR"), "Dura quarenta e cinco minutos.")

    def test_area_e_volume(self):
        self.assertEqual(normalizar("Área de 10 m².", "pt-BR"), "Área de dez metros quadrados.")
        self.assertEqual(normalizar("Volume de 5 m³.", "pt-BR"), "Volume de cinco metros cúbicos.")
        self.assertEqual(normalizar("Área de 1 m².", "pt-BR"), "Área de um metro quadrado.")

    def test_armazenamento_digital(self):
        self.assertEqual(normalizar("Usa 5 GB e 200 MB.", "pt-BR"), "Usa cinco gigabytes e duzentos megabytes.")

    def test_rede_movel_nao_vira_grama(self):
        self.assertEqual(normalizar("Rede 4G e 5G.", "pt-BR"), "Rede quatro gê e cinco gê.")
        self.assertEqual(normalizar("Rede 3G/4G/5G.", "pt-BR"), "Rede três gê/quatro gê/cinco gê.")

    def test_temperatura_no_singular(self):
        self.assertEqual(normalizar("Fazia menos 1 °C.", "pt-BR"), "Fazia menos um grau celsius.")

    def test_ponto_final_depois_da_unidade_fica(self):
        self.assertEqual(normalizar("Pesa 5 kg. Depois saiu.", "pt-BR"), "Pesa cinco quilos. Depois saiu.")

    def test_letra_solta_e_hora_nao_mudam(self):
        self.assertEqual(normalizar("Às 10 h. Foi.", "pt-BR"), "Às 10 h. Foi.")
        self.assertEqual(normalizar("Foto 10x15 cm.", "pt-BR"), "Foto 10x15 cm.")


class FracoesTest(unittest.TestCase):
    def test_meio_feminino_e_masculino_pela_palavra_seguinte(self):
        self.assertEqual(normalizar("Misture 1/2 xícara de açúcar.", "pt-BR"), "Misture meia xícara de açúcar.")
        self.assertEqual(normalizar("Use 1/2.", "pt-BR"), "Use meio.")

    def test_fracoes_com_numerador_maior_que_um(self):
        self.assertEqual(normalizar("Coloque 3/4 de xícara.", "pt-BR"), "Coloque três quartos de xícara.")
        self.assertEqual(normalizar("Divida 2/3 do total.", "pt-BR"), "Divida dois terços do total.")

    def test_inteiro_com_fracao_simples(self):
        self.assertEqual(normalizar("Coloque 1 1/2 xícara.", "pt-BR"), "Coloque uma xícara e meia.")

    def test_fracoes_tipograficas_e_mistas_na_narracao(self):
        casos = {
            "Frações: ¼ ½ ¾.": "Frações: um quarto meio três quartos.",
            "De ½ em ½ hora.": "De meia em meia hora.",
            "Espere 1½ hora.": "Espere uma hora e meia.",
            "Use ½ xícara de leite.": "Use meia xícara de leite.",
            "Faltam ¾ de hora.": "Faltam três quartos de hora.",
            "Corte ¼ do bolo.": "Corte um quarto do bolo.",
            "Reserve ⅔ da massa.": "Reserve dois terços da massa.",
            "Caminhou 2½ km.": "Caminhou dois quilômetros e meio.",
            "Pesava 1½kg.": "Pesava um quilo e meio.",
            "Use 1 e 1/2 colher de sal.": "Use uma colher e meia de sal.",
            "Use 1½ xícaras.": "Use uma xícara e meia.",
            "Use ¾ xícara.": "Use três quartos de xícara.",
            "Espere 2½ h.": "Espere duas horas e meia.",
            "Reduziu de ½ para ¼.": "Reduziu de meio para um quarto.",
            "Bebeu 1¼ litro.": "Bebeu um litro e um quarto.",
            "Cobriu 1⁄2 m².": "Cobriu meio metro quadrado.",
        }
        for entrada, esperado in casos.items():
            for soltos in (False, True):
                with self.subTest(entrada=entrada, soltos=soltos):
                    self.assertEqual(normalizar(entrada, "pt-BR", soltos, soltos), esperado)

    def test_fracoes_tipograficas_so_em_portugues(self):
        for idioma in ("en", "es"):
            self.assertEqual(normalizar("½ kg.", idioma), "½ kg.")

    def test_fracao_com_medida_e_depois_de_preposicao(self):
        casos = {
            "Comprou 1/2 kg de carne.": "Comprou meio quilo de carne.",
            "Bebeu 3/4 l de leite.": "Bebeu três quartos de litro de leite.",
            "Mistura de 1/2 xícara.": "Mistura de meia xícara.",
            "Em 3/4 dos casos.": "Em três quartos dos casos.",
            "Leve 2 1/2 litros.": "Leve dois litros e meio.",
            "Pôs 1/2 colher de sal.": "Pôs meia colher de sal.",
            "Cobriu 3/4 m².": "Cobriu três quartos de metro quadrado.",
            "De 1/2 em 1/2 hora.": "De meia em meia hora.",
        }
        for entrada, esperado in casos.items():
            with self.subTest(entrada=entrada):
                self.assertEqual(normalizar(entrada, "pt-BR"), esperado)

    def test_datas_e_razoes_nao_viram_fracao(self):
        casos = ["A nota 9/10.", "Prazo 21/12.", "Atendimento 24/7.", "Viagem dia 3/4.", "Reunião de 3/4 a 5/4.", "Lista 9/11.",
                 "Parte 1/3.", "Os dias 1/2 e 2/3."]
        for entrada in casos:
            with self.subTest(entrada=entrada):
                self.assertEqual(normalizar(entrada, "pt-BR"), entrada)

    def test_data_completa_continua_por_extenso(self):
        self.assertEqual(
            normalizar("Dia 21/12/2026.", "pt-BR"), "Dia vinte e um de dezembro de dois mil e vinte e seis."
        )


class PlacarTest(unittest.TestCase):
    """'3x1' só vira placar com palavra de jogo na mesma frase; foto e multiplicação ficam."""

    def test_placar_com_palavra_de_jogo(self):
        self.assertEqual(normalizar("Ganhou de 3x1.", "pt-BR"), "Ganhou de três a um.")
        self.assertEqual(normalizar("Venceu por 3 x 1.", "pt-BR"), "Venceu por três a um.")
        self.assertEqual(normalizar("Empatou em 2x2.", "pt-BR"), "Empatou em dois a dois.")

    def test_sem_palavra_de_jogo_fica_como_esta(self):
        casos = ["Foto 3x4 para o documento.", "Caixa 3 x 4 x 5.", "Venceu 3 x 4 x 5.", "Tela 1920x1080.", "Dobrou 2x ao dia."]
        for entrada in casos:
            with self.subTest(entrada=entrada):
                self.assertEqual(normalizar(entrada, "pt-BR"), entrada)


class IntervalosTest(unittest.TestCase):
    def test_intervalo_de_anos_com_hifen_ou_meia_risca(self):
        self.assertEqual(
            normalizar("Entre 1990-2000 houve.", "pt-BR"),
            "Entre mil novecentos e noventa a dois mil houve.",
        )
        self.assertEqual(
            normalizar("Entre 1990–2000 houve.", "pt-BR"),
            "Entre mil novecentos e noventa a dois mil houve.",
        )

    def test_paginas_e_capitulos_em_intervalo(self):
        self.assertEqual(normalizar("Veja págs. 10-15.", "pt-BR"), "Veja páginas dez a quinze.")
        self.assertEqual(normalizar("Veja pp. 10–15.", "pt-BR"), "Veja páginas dez a quinze.")
        self.assertEqual(normalizar("Veja capítulos 3 a 5.", "pt-BR"), "Veja capítulos três a cinco.")

    def test_meia_risca_fora_de_anos_e_paginas_mantem_a_pausa(self):
        self.assertEqual(normalizar("Durou 3–5 anos.", "pt-BR"), "Durou 3 — 5 anos.")
        self.assertEqual(normalizar("O jogo acabou 2–1.", "pt-BR"), "O jogo acabou 2 — 1.")
        self.assertEqual(normalizar("Pesa 5–6 kg.", "pt-BR"), "Pesa 5 — seis quilos.")

    def test_valor_e_medida_nao_sao_lidos_como_anos(self):
        self.assertEqual(normalizar("Custa R$ 1000-2000.", "pt-BR"), "Custa mil reais-2000.")
        self.assertEqual(normalizar("Custa US$ 1500-2000.", "pt-BR"), "Custa mil e quinhentos dólares-2000.")
        self.assertEqual(normalizar("Andou 1000-2000 km.", "pt-BR"), "Andou mil a dois mil quilômetros.")
        self.assertEqual(normalizar("Andou 1000-2000 Km.", "pt-BR"), "Andou mil a dois mil quilômetros.")

    def test_telefone_cpf_cep_e_isbn_nao_viram_intervalo(self):
        casos = [
            "Ligue 21 99999-1234.",
            "Número 123.456.789-00.",
            "Endereço 20000-000.",
            "Livro 978-85-359-0277-5.",
            "Código 1234-5678.",
        ]
        for entrada in casos:
            with self.subTest(entrada=entrada):
                self.assertEqual(normalizar(entrada, "pt-BR"), entrada)


if __name__ == "__main__":
    unittest.main()
