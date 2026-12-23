import sys
import unittest
from pathlib import Path


PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

from text_normalizer import _expandir_numeros_pt, normalizar  # noqa: E402


class RomanosDeSecaoTest(unittest.TestCase):
    """Romano maiúsculo e válido depois de seção vira número; palavra comum em minúsculas não."""

    def test_inciso_e_anexo_com_romano_viram_extenso(self):
        self.assertEqual(normalizar("inciso IV", "pt"), "inciso quatro")
        self.assertEqual(normalizar("inciso XIV", "pt"), "inciso quatorze")
        self.assertEqual(normalizar("anexo II", "pt"), "anexo dois")

    def test_primeiro_romano_curto_de_inciso_e_plurais(self):
        self.assertEqual(normalizar("inciso I", "pt"), "inciso um")
        self.assertEqual(normalizar("inciso V", "pt"), "inciso cinco")
        self.assertEqual(normalizar("inciso X", "pt"), "inciso dez")
        self.assertEqual(normalizar("incisos I", "pt"), "incisos um")
        self.assertEqual(normalizar("anexos II", "pt"), "anexos dois")

    def test_romano_depois_de_inciso_em_caixa_alta_fica_numero(self):
        self.assertEqual(normalizar("inciso VI", "pt"), "inciso seis")
        self.assertEqual(normalizar("INCISO VI", "pt"), "Inciso seis")

    def test_romano_depois_de_secao_seguido_de_texto_em_caixa_alta(self):
        self.assertEqual(normalizar("CAPÍTULO VI O FIM", "pt"), "Capítulo seis o fim")

    def test_secoes_que_ja_funcionavam_continuam(self):
        self.assertEqual(normalizar("Capítulo IV", "pt"), "Capítulo quatro")
        self.assertEqual(normalizar("CAPÍTULO VI", "pt"), "Capítulo seis")
        self.assertEqual(normalizar("Capítulo VI", "pt"), "Capítulo seis")
        self.assertEqual(normalizar("O Título IX", "pt"), "O Título nove")
        self.assertEqual(normalizar("século XXI", "pt"), "século vinte e um")
        self.assertEqual(normalizar("PARTE II: O FIM", "pt"), "Parte dois: o fim")
        self.assertEqual(normalizar("Parte I", "pt"), "Parte um")

    def test_nome_com_romano_maiusculo_continua(self):
        self.assertEqual(normalizar("Luís XIV", "pt"), "Luís quatorze")

    def test_letra_depois_de_secao_nao_vira_romano(self):
        self.assertEqual(normalizar("alínea c", "pt"), "alínea c")

    def test_palavras_comuns_em_minusculas_nao_viram_romano(self):
        self.assertEqual(normalizar("título civil", "pt"), "título civil")
        self.assertEqual(normalizar("volume mil", "pt"), "volume mil")
        self.assertEqual(normalizar("canto di", "pt"), "canto di")
        self.assertEqual(normalizar("artigo vi ontem", "pt"), "artigo vi ontem")

    def test_romano_invalido_em_maiusculas_depois_de_secao_fica(self):
        self.assertEqual(_expandir_numeros_pt("volume IIII"), "volume IIII")
        self.assertEqual(_expandir_numeros_pt("volume MIL"), "volume MIL")
        self.assertEqual(_expandir_numeros_pt("título CIVIL"), "título CIVIL")


if __name__ == "__main__":
    unittest.main()


def test_incisos_de_quarenta_em_diante():
    assert normalizar("inciso XL", "pt") == "inciso quarenta"
    assert normalizar("inciso XLII", "pt") == "inciso quarenta e dois"
    assert normalizar("INCISO LXXVIII", "pt").lower() == "inciso setenta e oito"
    assert normalizar("anexo C", "pt") == "anexo C"
