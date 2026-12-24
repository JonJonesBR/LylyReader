import json
import sys
import unittest
from pathlib import Path

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import migracao_limpeza
import smart_cleaner
from narration_normalizer import sanitize_text_noise
from smart_cleaner import _classificar_linha, smart_clean_paragraphs_json


def _nao_vazios(paragrafos, formato="epub"):
    limpos, _ = smart_cleaner.smart_clean_paragraphs_for_tts(paragrafos, formato, "pt", [])
    return [texto for texto in limpos if texto]


class LimpezaParaTtsTest(unittest.TestCase):
    def test_ligaduras_viram_letras(self):
        self.assertEqual("O fim do fluxo", sanitize_text_noise("O ﬁm do ﬂuxo"))

    def test_hifen_invisivel_some(self):
        self.assertEqual("extraordinário", sanitize_text_noise("extra­ordinário"))

    def test_chamadas_de_nota_somem(self):
        self.assertEqual("Ele disse que sim.", sanitize_text_noise("Ele disse¹ que sim²³."))
        self.assertEqual("Foi o que ele disse.", sanitize_text_noise("Foi o que ele disse[12]."))

    def test_colchete_solto_e_expoente_de_unidade_ficam(self):
        self.assertEqual("item [12] lista", sanitize_text_noise("item [12] lista"))
        self.assertEqual("10 m² e 5 cm³", sanitize_text_noise("10 m² e 5 cm³"))

    def test_titulo_numerado_nao_e_nota(self):
        self.assertIsNone(_classificar_linha("1. A partida"))
        self.assertIsNone(_classificar_linha("12) O retorno"))
        self.assertEqual("nota_rodape", _classificar_linha("1. Ver Platão, A República, p. 42."))
        self.assertEqual("nota_rodape", _classificar_linha("[3] Nota do tradutor"))
        self.assertEqual("nota_rodape", _classificar_linha("2. Cf. Aristóteles, Poética."))
        self.assertEqual("nota_rodape", _classificar_linha("4. In: SILVA, J. Obra. 1999."))

    def test_limpeza_em_json(self):
        saida = json.loads(smart_clean_paragraphs_json(json.dumps(["O ﬁm.", "42"]), "epub", "pt", "[]"))
        self.assertEqual(["O fim.", ""], saida["paragrafos"])
        self.assertEqual(1, saida["removidas"])

    def test_frases_comuns_nao_somem(self):
        frases = [
            "Para minha surpresa, ele voltou.",
            "À minha frente, o mar.",
            "To my surprise, he left.",
            "Aos meus olhos, era lindo.",
            "2. O segundo ponto foi ignorado.",
            "3. Misture a farinha.",
            "1) Abra a porta.",
            "1. Ver para crer.",
            "2. See the doctor.",
            "1. Ver o filme 2 vezes.",
            "3. See you at 10.",
            "1) Idem para o outro lado.",
            "Ele esperou... 10",
        ]
        limpos, removidas = smart_cleaner.smart_clean_paragraphs_for_tts(frases, "epub", "pt", [])
        self.assertEqual(0, removidas)
        self.assertEqual(len(frases), len([texto for texto in limpos if texto]))

    def test_item_de_lista_com_vide_ou_ver_fica(self):
        itens = ["1. Vide bula", "2. Vide a bula antes de usar.", "1. Ver o cap. 3", "3. See the chapter. 2 pages."]
        self.assertEqual(itens, _nao_vazios(itens))

    def test_nota_com_vide_e_referencia_sai(self):
        notas = ["1. Vide Platão, A República, p. 42.", "2. Vide nota 3.", "3. Vide supra.", "4. Ver cap. 3.",
                 "5. Vide SILVA (1999).", "6. Apud Silva."]
        self.assertEqual([], _nao_vazios(notas))

    def test_ruido_continua_saindo(self):
        ruido = [
            "1. Ver Platão, A República, p. 42.",
            "[3] Nota do tradutor",
            "Dedicatória",
            "Epígrafe:",
            "2. Cf. Aristóteles, Poética.",
            "4. In: SILVA, J. Obra. 1999.",
            "5. Ibid., p. 12.",
            "O retorno ........ 45",
        ]
        self.assertEqual([], _nao_vazios(ruido))

    def test_sumario_nao_leva_o_capitulo(self):
        paragrafos = ["Sumário", "Prólogo", "Capítulo 1", "Capítulo 2", "Prólogo", "Era uma vez um rei."]
        self.assertEqual(["Prólogo", "Era uma vez um rei."], _nao_vazios(paragrafos))

    def test_sumario_com_paginas_e_numeracao_sai(self):
        paragrafos = ["Sumário", "Introdução ... 5", "1. A partida", "IV - O fim", "Parte II", "Era uma vez um rei."]
        self.assertEqual(["Era uma vez um rei."], _nao_vazios(paragrafos))

    def test_sumario_de_poesia_nao_leva_os_versos(self):
        # O extrator tira o título de cada poema dos parágrafos: nada se repete, e os versos não têm ponto final.
        versos = ["No meio do caminho tinha uma pedra", "Tinha uma pedra no meio", "Tinha uma pedra"]
        for itens in (["O caminho", "A flor", "O mar"], ["1. O caminho", "2. A flor", "3. O mar"]):
            with self.subTest(itens=itens):
                self.assertEqual(versos, _nao_vazios(["Sumário"] + itens + versos)[-3:])

    def test_sumario_nao_leva_frase_que_introduz_fala(self):
        paragrafos = ["Sumário", "Capítulo 1", "Capítulo 2", "Ana entrou, olhou para os lados e disse:", "Para Ana"]
        self.assertEqual(["Ana entrou, olhou para os lados e disse:", "Para Ana"], _nao_vazios(paragrafos))

    def test_indice_sem_itens_fica(self):
        paragrafos = ["Índice", "Era uma vez um rei que vivia só.", "Um dia ele saiu."]
        self.assertEqual(["Era uma vez um rei que vivia só.", "Um dia ele saiu."], _nao_vazios(paragrafos))

    def test_fala_repetida_em_pdf_curto_fica(self):
        paragrafos = ["Parágrafo %d com texto narrativo distinto." % n for n in range(40)]
        paragrafos += ["— Sim."] * 3
        self.assertEqual(43, len(_nao_vazios(paragrafos, "pdf")))

    def test_migracao_da_v1_para_a_v2(self):
        # Na v1, "Para minha surpresa" sumia e o parágrafo seguinte ficava no índice 1 do texto antigo.
        paragrafos = ["A.", "Para minha surpresa, choveu.", "B."]
        itens = [
            {"id": "m1", "indice": 1, "inicio": 0, "fim": 0},
            {"id": "d1", "indice": 1, "inicio": 0, "fim": 2},
        ]
        resultado = migracao_limpeza.migrar(paragrafos, "epub", "pt", [], 1, itens)
        self.assertEqual(["A.", "B."], resultado["antigos"])
        self.assertEqual(["A.", "Para minha surpresa, choveu.", "B."], resultado["novos"])
        marcador, destaque = resultado["itens"]
        self.assertEqual((2, "B."), (marcador["indice"], destaque["trecho"]))
        self.assertEqual((2, 0, 2), (destaque["indice"], destaque["inicio"], destaque["fim"]))


if __name__ == "__main__":
    unittest.main()
