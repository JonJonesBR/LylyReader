import sys
import unittest
from pathlib import Path


PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

from utils import dividir_em_sentencas


class DividirEmSentencasTest(unittest.TestCase):
    def test_frases_ate_o_limite_saem_iguais(self):
        # Frases que cabem no limite continuam agrupadas como antes: o hash do job depende disso.
        texto = "Primeira frase. Segunda frase curta! Terceira?"
        self.assertEqual(
            ["Primeira frase.", "Segunda frase curta!", "Terceira?"],
            dividir_em_sentencas(texto, limite=25),
        )

    def test_corta_no_ultimo_espaco_antes_do_limite(self):
        self.assertEqual(
            ["aaaa bbbb", "cccc dddd"],
            dividir_em_sentencas("aaaa bbbb cccc dddd", limite=10),
        )

    def test_frase_enorme_corta_em_espaco(self):
        # Frase sem pontuação com mais de 3x o limite: nenhuma palavra pode ser partida.
        frase = " ".join(f"termo{i:03d}" for i in range(30))
        self.assertGreater(len(frase), 3 * 80)
        blocos = dividir_em_sentencas(frase, limite=80)
        self.assertGreater(len(blocos), 1)
        self.assertTrue(all(len(b) <= 80 for b in blocos))
        self.assertEqual(frase.split(), " ".join(blocos).split())
        self.assertEqual(frase.replace(" ", ""), "".join(blocos).replace(" ", ""))

    def test_quebra_de_linha_tambem_separa(self):
        # Lista sem pontuação, uma palavra por linha
        self.assertEqual(["alpha", "bravo", "charlie"], dividir_em_sentencas("alpha\nbravo\ncharlie", limite=8))

    def test_palavra_maior_que_o_limite(self):
        # Sem espaço para cortar, corta à força no limite e termina (sem laço infinito).
        blocos = dividir_em_sentencas("x" * 120, limite=50)
        self.assertEqual([50, 50, 20], [len(b) for b in blocos])
        self.assertEqual("x" * 120, "".join(blocos))

    def test_palavra_longa_no_meio_de_frase_longa(self):
        texto = "inicio " + "y" * 120 + " fim."
        blocos = dividir_em_sentencas(texto, limite=50)
        self.assertTrue(all(len(b) <= 50 for b in blocos))
        self.assertEqual(texto.replace(" ", ""), "".join(blocos).replace(" ", ""))


if __name__ == "__main__":
    unittest.main()
