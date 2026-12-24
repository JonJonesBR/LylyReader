import os
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path


PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import audiobook_android  # noqa: E402
import core_processor_android as cpa  # noqa: E402
from core_processor_android import _montar_capitulos_info  # noqa: E402
from utils import dividir_em_sentencas  # noqa: E402


def _corpo_do_capitulo(n_paragrafos, numero):
    """Parágrafos de um capítulo, cada um com a frase inicial que o identifica no texto."""
    return [f"Parágrafo {j} do capítulo {numero}. " + ("Texto corrido para encher o parágrafo. " * 6)
            for j in range(n_paragrafos)]


def _gravar_docx(caminho, paragrafos_xml):
    """DOCX mínimo: só word/document.xml, com os parágrafos dados (XML pronto)."""
    namespace = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    documento = f'<w:document xmlns:w="{namespace}"><w:body>{"".join(paragrafos_xml)}</w:body></w:document>'
    with zipfile.ZipFile(caminho, "w") as zf:
        zf.writestr("[Content_Types].xml", "<Types/>")
        zf.writestr("word/document.xml", documento)


def _p_titulo(texto):
    return f'<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>{texto}</w:t></w:r></w:p>'


def _p_corpo(texto):
    return f'<w:p><w:r><w:t>{texto}</w:t></w:r></w:p>'


def _texto_com_capitulos(*titulos, corpo="Texto longo o bastante para passar no filtro de 100 chars. " * 4):
    """Monta um texto com os títulos dados seguidos de um corpo repetido."""
    return "\n\n".join(t + "\n" + corpo for t in titulos)


class MontarCapitulosInfoTest(unittest.TestCase):
    def test_txt_com_capitulos_gera_info_com_titulos_e_intervalos(self):
        texto = _texto_com_capitulos("Capítulo 1", "Capítulo 2", "Capítulo 3")
        montado = _montar_capitulos_info(texto, chunk_limite=5000)
        self.assertIsNotNone(montado)
        capitulos_info, limites_chunks, total_chunks, total_caps = montado
        self.assertEqual(3, total_caps)
        self.assertEqual(["Capítulo 1", "Capítulo 2", "Capítulo 3"],
                         [c["titulo"] for c in capitulos_info])
        # Intervalos de chunks contíguos e monotônicos
        self.assertEqual(0, capitulos_info[0]["inicio_chunk"])
        for prev, cur in zip(capitulos_info, capitulos_info[1:]):
            self.assertEqual(prev["fim_chunk"], cur["inicio_chunk"])
        self.assertEqual(total_chunks, capitulos_info[-1]["fim_chunk"])
        self.assertEqual(len(limites_chunks), total_caps)

    def test_txt_sem_titulos_de_capitulo_retorna_none(self):
        texto = "Texto corrido sem nenhum marcador de capítulo. " * 30
        self.assertIsNone(_montar_capitulos_info(texto, chunk_limite=5000))

    def test_txt_com_um_unico_capitulo_retorna_none(self):
        texto = "Capítulo 1\n" + "Conteúdo. " * 300
        self.assertIsNone(_montar_capitulos_info(texto, chunk_limite=5000))

    def test_md_com_headings_detecta_capitulos(self):
        texto = _texto_com_capitulos("# Introdução", "## Capítulo 2", "## Conclusão")
        montado = _montar_capitulos_info(texto, chunk_limite=5000)
        self.assertIsNotNone(montado)
        capitulos_info, _, _, total_caps = montado
        self.assertEqual(3, total_caps)
        self.assertEqual("# Introdução", capitulos_info[0]["titulo"])

    def test_titulo_longo_e_truncado(self):
        titulo_longo = "Capítulo 1 " + "x" * 90
        texto = _texto_com_capitulos(titulo_longo, "Capítulo 2")
        montado = _montar_capitulos_info(texto, chunk_limite=5000)
        self.assertIsNotNone(montado)
        capitulos_info, _, _, _ = montado
        titulo = capitulos_info[0]["titulo"]
        self.assertLessEqual(len(titulo), 80)
        self.assertTrue(titulo.endswith("…"))

    def test_partes_em_romano_sao_detectadas(self):
        texto = _texto_com_capitulos("Parte I", "Parte II")
        montado = _montar_capitulos_info(texto, chunk_limite=5000)
        self.assertIsNotNone(montado)
        capitulos_info, _, _, total_caps = montado
        self.assertEqual(2, total_caps)
        self.assertEqual("Parte I", capitulos_info[0]["titulo"])

    def test_chunk_limite_reduz_estima_de_chunks(self):
        texto = _texto_com_capitulos("Capítulo 1", "Capítulo 2")
        _, _, total_chunks_pequeno, _ = _montar_capitulos_info(texto, chunk_limite=5000)
        _, _, total_chunks_grande, _ = _montar_capitulos_info(texto, chunk_limite=50000)
        self.assertLessEqual(total_chunks_pequeno, total_chunks_grande)


class CapitulosDeArquivoEstruturadoTest(unittest.TestCase):
    """Marcas de PDF, DOCX, DOC e MOBI: os capítulos que o Leitor usa, sem mudar o texto narrado."""

    def test_pdf_com_sumario_gera_marcas(self):
        paragrafos = [{"texto": t, "pagina": k} for k in (0, 1, 2) for t in _corpo_do_capitulo(3, k + 1)]
        sumario = [("Capítulo 1", 0), ("Capítulo 2", 1), ("Capítulo 3", 2)]
        estrutura = audiobook_android._capitulos_pdf(paragrafos, sumario)
        texto = "\n\n".join(p["texto"] for p in paragrafos)

        marcas = cpa._marcas_do_arquivo(cpa._capitulos_de_estrutura(estrutura), texto, chunk_limite=500)

        self.assertIsNotNone(marcas)
        capitulos_info, _, _, total_caps = marcas
        self.assertEqual(3, total_caps)
        self.assertEqual(["Capítulo 1", "Capítulo 2", "Capítulo 3"], [c["titulo"] for c in capitulos_info])
        blocos = dividir_em_sentencas(texto, limite=500)
        # A marca cai no bloco mais perto do começo do capítulo: o começo pode estar no bloco anterior.
        inicio = capitulos_info[1]["inicio_chunk"]
        self.assertIn("Parágrafo 0 do capítulo 2.", blocos[inicio - 1] + " " + blocos[inicio])
        self.assertEqual(len(blocos), capitulos_info[-1]["fim_chunk"])

    def test_docx_com_titulos_gera_marcas(self):
        with tempfile.TemporaryDirectory() as tmp:
            caminho = os.path.join(tmp, "livro.docx")
            xml = []
            for k in (1, 2, 3):
                xml.append(_p_titulo(f"Capitulo {k}"))
                xml += [_p_corpo(t) for t in _corpo_do_capitulo(3, k)]
            _gravar_docx(caminho, xml)
            texto = cpa.extrair_texto_limpo(caminho, ".docx")
            capitulos = cpa._capitulos_do_leitor(caminho)

            marcas = cpa._marcas_do_arquivo(capitulos, texto, chunk_limite=500)

        self.assertIsNotNone(marcas)
        capitulos_info, _, _, total_caps = marcas
        self.assertEqual(3, total_caps)
        self.assertEqual(["Capitulo 1", "Capitulo 2", "Capitulo 3"], [c["titulo"] for c in capitulos_info])

    def test_pdf_por_pagina_nao_gera(self):
        paragrafos = [{"texto": t, "pagina": k} for k in (0, 1, 2) for t in _corpo_do_capitulo(2, k + 1)]
        texto = "\n\n".join(p["texto"] for p in paragrafos)
        capitulos = cpa._capitulos_de_estrutura(audiobook_android._capitulos_por_pagina(paragrafos))

        self.assertIsNone(cpa._marcas_do_arquivo(capitulos, texto, chunk_limite=500))

    def test_um_capitulo_so_nao_gera(self):
        texto = "\n\n".join(_corpo_do_capitulo(4, 1))
        capitulos = [("Capitulo 1", _corpo_do_capitulo(4, 1))]

        self.assertIsNone(cpa._marcas_do_arquivo(capitulos, texto, chunk_limite=500))

    def test_capitulo_nao_achado_fica_junto_do_anterior(self):
        texto = "\n\n".join(_corpo_do_capitulo(3, 1) + _corpo_do_capitulo(3, 3))
        capitulos = [
            ("Capítulo 1", _corpo_do_capitulo(3, 1)),
            ("Capítulo 2", ["Trecho que não existe no texto de jeito nenhum, nem perto."]),
            ("Capítulo 3", _corpo_do_capitulo(3, 3)),
        ]

        marcas = cpa._marcas_pelos_capitulos(texto, capitulos, chunk_limite=500)

        self.assertEqual(["Capítulo 1", "Capítulo 3"], [c["titulo"] for c in marcas[0]])

    def test_marca_vai_para_o_bloco_mais_perto_do_capitulo(self):
        # Com limite 150, cada bloco leva 3 frases (24 palavras). O capítulo 2 começa na frase 2, perto do fim
        # do bloco 0: a marca vai para o bloco 1. O capítulo 3 começa exatamente no bloco 2.
        texto = " ".join(f"Frase {n} do livro com algumas palavras aqui." for n in range(12))
        capitulos = [
            ("Capitulo 1", ["Frase 0 do livro com algumas palavras aqui."]),
            ("Capitulo 2", ["Frase 2 do livro com algumas palavras aqui."]),
            ("Capitulo 3", ["Frase 6 do livro com algumas palavras aqui."]),
        ]

        capitulos_info, _, _, _ = cpa._marcas_pelos_capitulos(texto, capitulos, chunk_limite=150)

        self.assertEqual([0, 1, 2], [c["inicio_chunk"] for c in capitulos_info])

    def test_frase_maior_que_o_bloco_nao_tira_as_marcas(self):
        # dividir_em_sentencas corta a frase longa no meio de uma palavra
        longa = "palavra comprida " * 40 + "fim."
        corpos = [_corpo_do_capitulo(3, 1) + [longa], _corpo_do_capitulo(3, 2)]
        texto = "\n\n".join(corpos[0] + corpos[1])

        marcas = cpa._marcas_pelos_capitulos(texto, [("Um", corpos[0]), ("Dois", corpos[1])], chunk_limite=400)

        self.assertEqual(["Um", "Dois"], [c["titulo"] for c in marcas[0]])

    def test_subtitulo_que_o_leitor_descarta_nao_tira_a_marca(self):
        capitulos = [(f"Capítulo {k}", [f"Capítulo {k}"] + _corpo_do_capitulo(3, k)) for k in (1, 2, 3)]
        texto = "\n\n".join(
            "\n".join([titulo, "O começo", *trechos[1:]]) for titulo, trechos in capitulos
        )

        marcas = cpa._marcas_pelos_capitulos(texto, capitulos, chunk_limite=500)

        self.assertEqual(["Capítulo 1", "Capítulo 2", "Capítulo 3"], [c["titulo"] for c in marcas[0]])
        letras = cpa._sem_espacos(texto)
        pos = cpa._posicao_do_capitulo(letras, "Capítulo 2", capitulos[1][1], 1)
        self.assertTrue(letras[pos:].startswith("Capítulo2Ocomeço"))

    def test_blacklist_ou_estilo_fora_do_padrao_nao_marca(self):
        self.assertTrue(cpa._texto_muda_na_narracao('["palavra"]', "padrao"))
        self.assertTrue(cpa._texto_muda_na_narracao("[]", "lendo"))
        self.assertFalse(cpa._texto_muda_na_narracao("[]", "padrao"))
        self.assertFalse(cpa._texto_muda_na_narracao(None, "padrao"))
