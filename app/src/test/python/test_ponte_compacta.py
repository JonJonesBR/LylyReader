"""A ponte compacta deve transportar o mesmo texto, capítulos e alterações da limpeza."""

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parents[2] / "main" / "python"))

from audiobook_android import extrair_texto_estruturado_json
from smart_cleaner import smart_clean_paragraphs_json


class PonteCompactaTest(unittest.TestCase):
    def test_extracao(self):
        with tempfile.TemporaryDirectory() as pasta:
            livro = Path(pasta) / "teste.txt"
            livro.write_text('# Início do livro\n\n“Olá!” — ouvi uma voz no jardim.\n\nUma nova página se abriu.\n', encoding="utf-8")
            antigo = json.loads(extrair_texto_estruturado_json(str(livro)))
            novo = json.loads(extrair_texto_estruturado_json(str(livro), True))
        self.assertTrue(antigo["ok"], antigo)
        self.assertEqual(3, len(novo["p"]))  # título e dois parágrafos
        self.assertEqual(antigo["total_chars"], novo["t"])
        def _compactar(p):
            row = [p["texto"], p["char_offset"], p["capitulo_idx"]]
            tipo = p.get("tipo") or "p"
            estilos = p.get("estilos") or []
            if estilos:
                row.extend([tipo, estilos])
            elif tipo != "p":
                row.append(tipo)
            return row

        self.assertEqual([_compactar(p) for p in antigo["paragrafos"]], novo["p"])
        self.assertEqual([[c["titulo"], c["inicio"], c["fim"]] for c in antigo["capitulos"]], novo["c"])

    def test_limpeza(self):
        linhas = ["Uma frase sem mudanças.", "https://example.org", "Pág. 23", "Mais uma frase em português."]
        args = (json.dumps(linhas), "txt", "pt", [])
        antigo = json.loads(smart_clean_paragraphs_json(*args))
        novo = json.loads(smart_clean_paragraphs_json(*args, True))
        self.assertIn(None, novo["d"])
        self.assertEqual(len(linhas), len(novo["d"]))
        reconstruido = [linha if d is None else d for linha, d in zip(linhas, novo["d"])]
        self.assertEqual(antigo["paragrafos"], reconstruido)
        self.assertEqual(antigo["removidas"], novo["r"])
