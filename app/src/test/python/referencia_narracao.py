"""Gera materiais originais da referência de narração, sem arquivos pessoais.

Uso: python app/src/test/python/referencia_narracao.py DIRETORIO [REPETICOES]
As repetições recebem índices distintos e servem às medições sem reutilizar o texto em cache.
"""
import csv
import html
import sys
from pathlib import Path

CASOS = Path(__file__).parents[1] / "resources" / "narracao" / "casos.tsv"


def carregar_casos():
    with CASOS.open(encoding="utf-8", newline="") as arquivo:
        return list(csv.DictReader(arquivo, delimiter="\t"))


def gerar(destino, repeticoes=1):
    # Reutiliza o montador de EPUB dos testes existentes.
    from test_extracao_formatos_exoticos import _epub, _xhtml

    if repeticoes < 1:
        raise ValueError("repetições deve ser positivo")
    destino = Path(destino)
    destino.mkdir(parents=True, exist_ok=True)
    casos = carregar_casos()
    capitulos = [[] for _ in range(4)]
    for rodada in range(1, repeticoes + 1):
        for caso in sorted(casos, key=lambda item: not item["id"].startswith("H")):
            capitulo = int(caso["id"][1]) - 1 if caso["id"].startswith("H") else 3
            prefixo = f"Rodada {rodada} caso {caso['id']}. " if repeticoes > 1 else ""
            capitulos[capitulo].append(prefixo + caso["texto"])
    texto = []
    arquivos = []
    for indice, paragrafos in enumerate(capitulos, 1):
        titulo = f"Capítulo {indice}"
        texto.extend([titulo, *paragrafos])
        corpo = f"<h1>{titulo}</h1>" + "".join(f"<p>{html.escape(p)}</p>" for p in paragrafos)
        arquivos.append((f"OEBPS/c{indice}.xhtml", _xhtml(corpo)))
    txt = destino / "referencia-narracao.txt"
    txt.write_text("\n\n".join(texto) + "\n", encoding="utf-8")
    epub = _epub(destino / "referencia-narracao.epub", arquivos)
    return txt, epub


if __name__ == "__main__":
    if len(sys.argv) not in (2, 3):
        raise SystemExit(__doc__)
    for caminho in gerar(sys.argv[1], int(sys.argv[2]) if len(sys.argv) == 3 else 1):
        print(caminho)
