import json
import sys
import unittest
from pathlib import Path


PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

from text_normalizer import normalizar  # noqa: E402

# Mesmo arquivo que o teste JUnit NormalizacaoReferenciaTest lê: as duas pontas confrontam a mesma saída.
REFERENCIA = Path(__file__).parents[1] / "resources" / "normalizacao_referencia.json"


class NormalizacaoReferenciaTest(unittest.TestCase):
    """Garante que o normalizador Python continua produzindo a saída gravada no JSON compartilhado com o Kotlin."""

    def test_json_de_referencia_tem_casos_em_pt_e_en(self):
        casos = json.loads(REFERENCIA.read_text(encoding="utf-8"))
        self.assertGreaterEqual(len(casos), 40)
        idiomas = {caso["idioma"] for caso in casos}
        self.assertIn("pt", idiomas)
        self.assertTrue(any(i.startswith("en") for i in idiomas))

    def test_python_produz_a_saida_gravada_para_cada_caso(self):
        casos = json.loads(REFERENCIA.read_text(encoding="utf-8"))
        for caso in casos:
            with self.subTest(entrada=caso["entrada"], idioma=caso["idioma"]):
                obtido = normalizar(
                    caso["entrada"],
                    caso["idioma"],
                    numeros_soltos=False,
                    sem_travessoes=caso["opcoes"]["semTravessoes"],
                )
                self.assertEqual(caso["saida"], obtido)


if __name__ == "__main__":
    unittest.main()
