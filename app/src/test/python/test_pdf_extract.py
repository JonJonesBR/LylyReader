import sys
import unittest
from pathlib import Path


PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import pdf_extract  # noqa: E402
from audiobook_android import _capitulos_pdf, _sumario_pdf  # noqa: E402


class PaginaFalsa:
    """Imita a página do pypdf: extract_text(extraction_mode=...) devolve o texto ou lança."""

    def __init__(self, layout=None, padrao=None, falha_layout=False):
        self.layout = layout
        self.padrao = padrao
        self.falha_layout = falha_layout

    def extract_text(self, extraction_mode="plain"):
        if extraction_mode == "layout":
            if self.falha_layout:
                raise ValueError("layout quebrado")
            return self.layout
        return self.padrao


class DestinoFalso:
    def __init__(self, titulo, pagina):
        self.title = titulo
        self.page = pagina


class LeitorFalso:
    def __init__(self, outline, paginas):
        self.outline = outline
        self._paginas = paginas

    def get_destination_page_number(self, destino):
        return destino.page


class PdfExtractTest(unittest.TestCase):

    def textos(self, *paginas):
        return [p["texto"] for p in pdf_extract.paragrafos_do_pdf(list(paginas))]

    def test_recuo_separa_paragrafos_e_junta_as_linhas_de_cada_um(self):
        pagina = (
            "      Era uma vez um homem que morava numa casa muito grande perto do mar\n"
            "e que gostava de contar histórias para todas as crianças da vizinhança\n"
            "      Certa noite, a lua apareceu cheia sobre as árvores do jardim velho\n"
            "e ninguém dormiu até o amanhecer chegar.\n"
        )
        self.assertEqual(
            [
                "Era uma vez um homem que morava numa casa muito grande perto do mar e que gostava de contar histórias para todas as crianças da vizinhança",
                "Certa noite, a lua apareceu cheia sobre as árvores do jardim velho e ninguém dormiu até o amanhecer chegar.",
            ],
            self.textos(pagina),
        )

    def test_linha_em_branco_separa_paragrafos(self):
        pagina = "Primeira parte do texto que termina sem pontuação final\n\nSegunda parte começa depois do branco e segue"
        self.assertEqual(
            ["Primeira parte do texto que termina sem pontuação final", "Segunda parte começa depois do branco e segue"],
            self.textos(pagina),
        )

    def test_falas_curtas_separadas_por_branco_continuam_separadas(self):
        pagina = "Oi, tudo bem\n\nTudo sim\nE com você\n\nTambém\n\nQue bom"
        self.assertEqual(4, len(self.textos(pagina)))

    def test_travessao_de_dialogo_comeca_paragrafo(self):
        pagina = "Ele falou com calma sobre o tempo que faria amanhã\n— Vamos então, disse ela sorrindo para o pai"
        self.assertEqual(
            ["Ele falou com calma sobre o tempo que faria amanhã", "— Vamos então, disse ela sorrindo para o pai"],
            self.textos(pagina),
        )

    def test_linha_curta_terminada_em_pontuacao_fecha_paragrafo(self):
        pagina = (
            "Este trecho do livro é uma linha bem comprida que ocupa a largura inteira da página\n"
            "e continua até o fim.\n"
            "Esta linha segue depois da curta e também é bem comprida para o teste da extração\n"
            "e termina sem ponto aqui."
        )
        self.assertEqual(
            [
                "Este trecho do livro é uma linha bem comprida que ocupa a largura inteira da página e continua até o fim.",
                "Esta linha segue depois da curta e também é bem comprida para o teste da extração e termina sem ponto aqui.",
            ],
            self.textos(pagina),
        )

    def test_frase_que_atravessa_a_pagina_e_juntada(self):
        primeira = "      Era uma vez um homem que morava numa casa grande\nperto do mar e que"
        segunda = "gostava de contar histórias. Fim."
        self.assertEqual(
            ["Era uma vez um homem que morava numa casa grande perto do mar e que gostava de contar histórias. Fim."],
            self.textos(primeira, segunda),
        )

    def test_paragrafo_novo_na_pagina_seguinte_nao_e_juntado(self):
        primeira = "      Era uma vez um homem que morava numa casa grande\nperto do mar e que"
        segunda = "      Certa noite a lua apareceu cheia sobre o jardim velho.\nSegue o texto sem recuo algum para o teste."
        self.assertEqual(2, len(self.textos(primeira, segunda)))

    def test_paragrafo_da_pagina_seguinte_guarda_a_pagina_em_que_comeca(self):
        primeira = "      Era uma vez um homem que morava numa casa grande perto do mar."
        segunda = "      Certa noite a lua apareceu cheia sobre o jardim velho e grande."
        paragrafos = pdf_extract.paragrafos_do_pdf([primeira, segunda])
        self.assertEqual([0, 1], [p["pagina"] for p in paragrafos])

    def test_pdf_sem_recuo_em_blocos_continua_com_um_paragrafo_por_bloco(self):
        pagina = (
            "Primeiro bloco do texto que segue sem recuo nenhum aqui para o teste.\n\n"
            "Segundo bloco do texto também sem recuo nenhum, bem parecido com o primeiro."
        )
        self.assertEqual(
            [
                "Primeiro bloco do texto que segue sem recuo nenhum aqui para o teste.",
                "Segundo bloco do texto também sem recuo nenhum, bem parecido com o primeiro.",
            ],
            self.textos(pagina),
        )

    def test_hifenizacao_de_fim_de_linha_continua_funcionando(self):
        pagina = "Esta é uma cons-\ntituição do Estado.\nEle deve dar-\nlhe o documento."
        texto = " ".join(self.textos(pagina))
        self.assertIn("constituição", texto)
        self.assertIn("dar-lhe", texto)

    def test_juntar_une_palavra_partida_comum(self):
        self.assertEqual("exemplo", pdf_extract._juntar("exem-", "plo"))

    def test_juntar_mantem_hifen_antes_de_pronome(self):
        self.assertEqual("disse-lhe", pdf_extract._juntar("disse-", "lhe"))

    def test_juntar_mantem_hifen_entre_digitos(self):
        self.assertEqual("1990-2000", pdf_extract._juntar("1990-", "2000"))

    def test_juntar_mantem_hifen_antes_de_nome_proprio(self):
        self.assertEqual("Rio-São Paulo", pdf_extract._juntar("Rio-", "São Paulo"))

    def test_juntar_une_palavra_toda_maiuscula_mesmo_com_proxima_maiuscula(self):
        self.assertEqual("CASAMENTO", pdf_extract._juntar("CASA-", "MENTO"))

    def test_juntar_mantem_hifen_da_forma_que_existe_no_livro(self):
        vocabulario = frozenset({"guarda-chuva"})
        self.assertEqual("guarda-chuva", pdf_extract._juntar("guarda-", "chuva", vocabulario))

    def test_juntar_reconhece_composta_de_tres_partes(self):
        vocabulario = frozenset({"pé-de-moleque"})
        self.assertEqual("pé-de-moleque", pdf_extract._juntar("pé-de-", "moleque", vocabulario))
        self.assertEqual("pé-de-moleque", pdf_extract._juntar("pé-", "de-moleque", vocabulario))

    def test_juntar_une_composta_que_o_livro_nao_traz_com_hifen(self):
        self.assertEqual("guardachuva", pdf_extract._juntar("guarda-", "chuva", frozenset()))

    def test_juntar_mantem_hifen_de_prefixo_sem_forma_unida_no_livro(self):
        self.assertEqual("pré-escolar", pdf_extract._juntar("pré-", "escolar", frozenset({"escolar"})))
        self.assertEqual("recém-nascido", pdf_extract._juntar("recém-", "nascido"))

    def test_juntar_une_prefixo_quando_o_livro_traz_a_forma_unida(self):
        self.assertEqual("préescolar", pdf_extract._juntar("pré-", "escolar", frozenset({"préescolar"})))

    def test_juntar_mantem_hifen_dos_dias_da_semana(self):
        self.assertEqual("Na segunda-feira", pdf_extract._juntar("Na segunda-", "feira"))
        self.assertEqual("de segunda a sexta-feira", pdf_extract._juntar("de segunda a sexta-", "feira"))
        self.assertEqual("terças e quartas", pdf_extract._juntar("terças e quar-", "tas"))

    def test_juntar_ex_so_e_prefixo_diante_de_palavra_do_livro(self):
        self.assertEqual("ele explicou", pdf_extract._juntar("ele ex-", "plicou", frozenset({"marido"})))
        self.assertEqual("o próximo", pdf_extract._juntar("o pró-", "ximo"))
        self.assertEqual("o ex-marido", pdf_extract._juntar("o ex-", "marido", frozenset({"marido"})))

    def test_vocabulario_tem_a_forma_com_hifen(self):
        vocabulario = pdf_extract._vocabulario([[(0, "Compra o guarda-chuva hoje.")]])
        self.assertIn("guarda-chuva", vocabulario)

    def test_vocabulario_deixa_de_fora_os_pedacos_de_palavra_partida(self):
        vocabulario = pdf_extract._vocabulario([[(0, "Ele me deu um exem-"), (0, "")], [(0, "plo do mercado.")]])
        self.assertNotIn("exem", vocabulario)
        self.assertNotIn("plo", vocabulario)
        self.assertIn("mercado", vocabulario)

    def test_hifen_composto_que_o_livro_traz_inteiro_continua_com_hifen(self):
        pagina = (
            "Ele saiu com o guarda-\nchuva novo que comprou no centro da cidade ontem à tarde.\n\n"
            "Depois o guarda-chuva ficou na porta de casa para o resto da semana toda."
        )
        textos = self.textos(pagina)
        self.assertEqual(2, len(textos))
        self.assertTrue(textos[0].startswith("Ele saiu com o guarda-chuva novo"))

    def test_justificacao_com_espacos_duplos_vira_um_espaco(self):
        pagina = "      Girando  em  torno       deste  sol,  a  uma  distância"
        self.assertEqual(["Girando em torno deste sol, a uma distância"], self.textos(pagina))

    def test_titulo_de_capitulo_fica_em_bloco_proprio(self):
        pagina = (
            "Fim do capítulo anterior termina sem pontuação\n"
            "\n"
            "Capítulo 2\n"
            "O texto do novo capítulo começa aqui e segue por bastante tempo"
        )
        self.assertEqual(
            ["Fim do capítulo anterior termina sem pontuação", "Capítulo 2", "O texto do novo capítulo começa aqui e segue por bastante tempo"],
            self.textos(pagina),
        )

    def test_capitulo_no_meio_de_frase_nao_vira_titulo(self):
        pagina = (
            "Leia o livro no\n"
            "Capítulo 3 deste livro, que trata de tudo o que importa para quem começa."
        )
        self.assertEqual(
            ["Leia o livro no Capítulo 3 deste livro, que trata de tudo o que importa para quem começa."],
            self.textos(pagina),
        )

    def test_capitulo_em_minusculas_nunca_e_titulo(self):
        pagina = (
            "Leia o livro no\n"
            "capítulo 3 deste livro, que trata de tudo o que importa para quem começa."
        )
        self.assertEqual(
            ["Leia o livro no capítulo 3 deste livro, que trata de tudo o que importa para quem começa."],
            self.textos(pagina),
        )

    def test_pagina_com_linha_em_branco_entre_todas_as_linhas_nao_quebra_paragrafo(self):
        pagina = (
            "Primeira linha da página com texto corrido\n"
            "\n"
            "Segunda linha continua a frase sem pontuação\n"
            "\n"
            "Terceira linha também segue a frase\n"
            "\n"
            "Quarta linha fecha o trecho aqui."
        )
        self.assertEqual(
            ["Primeira linha da página com texto corrido Segunda linha continua a frase sem pontuação Terceira linha também segue a frase Quarta linha fecha o trecho aqui."],
            self.textos(pagina),
        )

    def test_pagina_de_duas_colunas_usa_modo_padrao(self):
        coluna = [f"Texto da coluna esquerda número {i} com palavras" + " " * 12 + f"texto da direita {i}" for i in range(12)]
        layout = "\n".join(coluna)
        padrao = "Texto da coluna esquerda número 0 com palavras\nTexto da coluna direita 0"
        textos = pdf_extract.texto_das_paginas([PaginaFalsa(layout=layout, padrao=padrao)])
        self.assertEqual([padrao], textos)

    def test_pagina_com_vao_em_poucas_linhas_continua_no_layout(self):
        layout = "Título centralizado" + " " * 20 + "\n" + "\n".join(f"Linha de texto corrido número {i}" for i in range(12))
        textos = pdf_extract.texto_das_paginas([PaginaFalsa(layout=layout, padrao="fora")])
        self.assertEqual([layout], textos)

    def test_c_seguido_de_e_acento_nao_e_capitular(self):
        self.assertEqual(
            ["C é uma letra do alfabeto e aparece em muitas palavras."],
            self.textos("C é uma letra do alfabeto e aparece em muitas palavras."),
        )

    def test_titulo_colado_ao_texto_na_mesma_linha_e_separado(self):
        pagina = "CAPITULO 1 A estória até aqui: No princípio o Universo foi criado e isso irritou muitas pessoas."
        textos = self.textos(pagina)
        self.assertEqual(["CAPITULO 1", "A estória até aqui: No princípio o Universo foi criado e isso irritou muitas pessoas."], textos)

    def test_capitular_solta_junta_consoante_maiuscula_no_inicio_de_paragrafo(self):
        pagina = "N o topo da colina havia uma casa velha e silenciosa.\n\nD essa forma o caminho começou naquele dia."
        self.assertEqual(
            ["No topo da colina havia uma casa velha e silenciosa.", "Dessa forma o caminho começou naquele dia."],
            self.textos(pagina),
        )

    def test_capitular_solta_junta_depois_de_titulo_de_capitulo(self):
        pagina = "Capítulo 3\nN o topo da colina havia uma casa velha e silenciosa."
        self.assertEqual(["Capítulo 3", "No topo da colina havia uma casa velha e silenciosa."], self.textos(pagina))

    def test_vogal_isolada_e_palavra_nao_sao_juntadas(self):
        pagina = "A casa é bonita.\n\nE agora? O menino correu para casa.\n\nÉ isso mesmo que ele disse."
        self.assertEqual(
            ["A casa é bonita.", "E agora? O menino correu para casa.", "É isso mesmo que ele disse."],
            self.textos(pagina),
        )

    def test_numero_de_pagina_e_cabecalho_repetido_saem(self):
        paginas = [
            "Livro de Teste\n      Era uma vez um homem que morava numa casa grande perto do mar.\n- 1 -",
            "Livro de Teste\n      Certa noite a lua apareceu cheia sobre o jardim velho e grande.\n- 2 -",
            "Livro de Teste\n      Depois a manhã chegou e todos acordaram com o canto dos pássaros.\n- 3 -",
        ]
        textos = self.textos(*paginas)
        self.assertEqual(3, len(textos))
        self.assertTrue(all("Livro de Teste" not in t and "- " not in t for t in textos))

    def test_pagina_so_com_numeros_nao_vira_paragrafo(self):
        self.assertEqual([], self.textos("12\n\n7", "", "   "))

    def test_texto_das_paginas_usa_modo_padrao_quando_layout_falha_ou_vem_vazio(self):
        paginas = [
            PaginaFalsa(layout="  Layout da página um com texto", padrao="padrão um"),
            PaginaFalsa(falha_layout=True, padrao="padrão dois"),
            PaginaFalsa(layout="   ", padrao="padrão três"),
        ]
        self.assertEqual(
            ["  Layout da página um com texto", "padrão dois", "padrão três"],
            pdf_extract.texto_das_paginas(paginas),
        )

    def test_remover_ruido_paginas_mantem_so_o_texto(self):
        paginas = [
            "Universidade Exemplo\nPágina 1\nPrimeiro trecho narrativo.",
            "Universidade Exemplo\n2 / 3\nSegundo trecho narrativo.",
        ]
        self.assertEqual(
            ["Primeiro trecho narrativo.", "Segundo trecho narrativo."],
            pdf_extract.remover_ruido_paginas(paginas),
        )


class CapitulosDoPdfTest(unittest.TestCase):

    def paragrafos(self, *itens):
        return [{"texto": texto, "pagina": pagina} for texto, pagina in itens]

    def test_sumario_do_pdf_define_capitulos_e_intro(self):
        paragrafos = self.paragrafos(
            ("Prefácio longo o bastante para ser narrado.", 0),
            ("Texto da primeira parte do livro, bem longo.", 1),
            ("Texto da segunda parte do livro, também longo.", 3),
        )
        resultado = _capitulos_pdf(paragrafos, [("Parte A", 1), ("Parte B", 3)])
        self.assertEqual(["Introducao", "Parte A", "Parte B"], [c["titulo"] for c in resultado["capitulos"]])
        self.assertEqual([0, 1, 2], [p["capitulo_idx"] for p in resultado["paragrafos"]])

    def test_um_so_item_de_sumario_nao_basta_e_cai_nos_titulos(self):
        paragrafos = self.paragrafos(
            ("Capítulo 1", 0),
            ("Primeiro parágrafo bem longo para o teste de capítulo.", 0),
            ("Capítulo 2", 1),
            ("Segundo parágrafo bem longo para o teste de capítulo.", 1),
        )
        resultado = _capitulos_pdf(paragrafos, [("Só um", 1)])
        self.assertEqual(["Capítulo 1", "Capítulo 2"], [c["titulo"] for c in resultado["capitulos"]])

    def test_sem_sumario_nem_titulos_vira_pagina(self):
        paragrafos = self.paragrafos(
            ("Texto corrido da página um, sem nenhum marcador de capítulo.", 0),
            ("Texto corrido da página dois, sem nenhum marcador de capítulo.", 1),
            ("Mais texto da página dois.", 1),
        )
        resultado = _capitulos_pdf(paragrafos, [])
        self.assertEqual(["Página 1", "Página 2"], [c["titulo"] for c in resultado["capitulos"]])
        self.assertEqual([0, 1, 1], [p["capitulo_idx"] for p in resultado["paragrafos"]])

    def test_sumario_le_entradas_aninhadas_e_descarta_as_invalidas(self):
        outline = [DestinoFalso("Cap A", 0), [DestinoFalso("Sub", 1)], DestinoFalso("", 2), DestinoFalso("Fora", 99)]
        leitor = LeitorFalso(outline, paginas=4)
        self.assertEqual([("Cap A", 0), ("Sub", 1)], _sumario_pdf(leitor, 4))

    def test_sumario_com_entradas_na_mesma_pagina_cai_nos_titulos(self):
        paragrafos = [
            {"texto": "Abertura do livro com texto corrido.", "pagina": 0},
            {"texto": "Capítulo 1", "pagina": 0},
            {"texto": "Texto do primeiro capítulo com bastante conteúdo aqui.", "pagina": 0},
            {"texto": "Capítulo 2", "pagina": 0},
            {"texto": "Texto do segundo capítulo com bastante conteúdo aqui.", "pagina": 0},
        ]
        resultado = _capitulos_pdf(paragrafos, [("Cap A", 0), ("Cap B", 0)])
        self.assertEqual(
            ["Introducao", "Capítulo 1", "Capítulo 2"],
            [c["titulo"] for c in resultado["capitulos"]],
        )


if __name__ == "__main__":
    unittest.main()
