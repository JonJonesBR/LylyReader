import importlib.util
import pathlib
import unittest

ROOT = pathlib.Path(__file__).parents[2] / "main" / "python" / "formatacao_texto.py"
SPEC = importlib.util.spec_from_file_location("formatacao_texto", ROOT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class _FakeTag:
    def __init__(self, name, children, attrs=None):
        self.name = name
        self.children = children
        self.attrs = attrs or {}


class FormatacaoTextoTest(unittest.TestCase):
    def test_classifica_tipos_de_bloco(self):
        self.assertEqual("hr", MODULE.inferir_tipo_bloco("* * *"))
        self.assertEqual("h1", MODULE.inferir_tipo_bloco("Capítulo 1", eh_titulo=True))
        self.assertEqual("h2", MODULE.inferir_tipo_bloco("Parte A", tag_nome="h3"))
        self.assertEqual("q", MODULE.inferir_tipo_bloco("Carta ao leitor", tag_nome="blockquote"))
        self.assertEqual("li", MODULE.inferir_tipo_bloco("• Item importante"))
        self.assertEqual("p", MODULE.inferir_tipo_bloco("— Olá, tudo bem?"))

    def test_extrai_texto_e_estilos_inline_com_offsets_exatos(self):
        p = _FakeTag(
            "p",
            [
                "Ele ",
                _FakeTag("em", ["pensou"]),
                " em ",
                _FakeTag("strong", ["sair"]),
                _FakeTag("sup", ["1"]),
                ".",
            ],
        )
        texto, estilos = MODULE.extrair_texto_e_estilos_html(p)
        self.assertEqual("Ele pensou em sair1.", texto)
        por_cod = {cod: texto[ini:fim] for ini, fim, cod in estilos}
        self.assertEqual("pensou", por_cod["i"])
        self.assertEqual("sair", por_cod["b"])
        self.assertEqual("1", por_cod["n"])

    def test_remove_cabecalhos_rodapes_repetitivos_e_numeros_de_pagina_em_pdf(self):
        paginas = [
            ["DOM CASMURRO", "Primeiro parágrafo do livro.", "1"],
            ["DOM CASMURRO", "Segundo parágrafo do livro.", "2"],
            ["DOM CASMURRO", "Terceiro parágrafo do livro.", "3"],
            ["DOM CASMURRO", "Quarto parágrafo do livro.", "Página 4"],
        ]
        limpas = MODULE.limpar_cabecalhos_rodapes_pdf(paginas)
        self.assertEqual(
            [
                ["Primeiro parágrafo do livro."],
                ["Segundo parágrafo do livro."],
                ["Terceiro parágrafo do livro."],
                ["Quarto parágrafo do livro."],
            ],
            limpas,
        )

    def test_remove_notas_para_fala_preservando_unidades(self):
        self.assertEqual(
            "A casa tem 80 m² e foi tombada, diz o autor.",
            MODULE.remover_marcadores_nota_para_fala("A casa tem 80 m² e foi tombada[2], diz o autor³."),
        )

    def test_extrair_texto_e_estilos_fallback_sem_children(self):
        class LinhaSimples:
            def get_text(self):
                return "  Linha   solta   no body.  "

        texto, estilos = MODULE.extrair_texto_e_estilos_html(LinhaSimples())
        self.assertEqual("Linha solta no body.", texto)
        self.assertEqual([], estilos)

    def test_limpar_separadores_e_ajustar_pausas_editoriais(self):
        texto = "Capítulo 1\n\n* * *\n\nA narrativa continua."
        limpo = MODULE.limpar_linhas_separadoras_para_fala(texto)
        self.assertNotIn("* * *", limpo)
        self.assertIn("Capítulo 1", limpo)
        self.assertIn("A narrativa continua.", limpo)

        pausas = MODULE.ajustar_pausas_editoriais(
            ["Capítulo 1", "Uma frase normal."],
            [600, 600],
            600,
        )
        self.assertGreaterEqual(pausas[0], 950)
        self.assertEqual(600, pausas[1])


if __name__ == "__main__":
    unittest.main()
