#!/usr/bin/env python3
"""Confere que os XMLs do emulador contêm exatamente o subconjunto esperado de testes."""

from __future__ import annotations

import argparse
from collections import Counter
import os
from pathlib import Path
import sys
from xml.etree import ElementTree

PASTA_PADRAO = Path("app/build/outputs/androidTest-results/connected")

SUBCONJUNTO_API26_PADRAO: tuple[tuple[str, str], ...] = (
    ("com.jonjonesbr.audiobookgen.ui.LeitorNoAparelhoTest", "c01_abreNoSoLer"),
    ("com.jonjonesbr.audiobookgen.ui.GuiadaNoAparelhoTest", "guiadaTocaEPausa"),
    (
        "com.jonjonesbr.audiobookgen.ui.SupertonicNativoTest",
        "carregaBibliotecasEChamaRustSemBaixarModelo",
    ),
)


def parse_par(valor: str) -> tuple[str, str]:
    """Converte 'classe#metodo' em (classe, metodo)."""
    if "#" not in valor:
        raise ValueError(f"Formato inválido (use classe#metodo): {valor!r}")
    classe, metodo = valor.split("#", 1)
    if not classe.strip() or not metodo.strip():
        raise ValueError(f"Classe ou método vazio em: {valor!r}")
    return classe.strip(), metodo.strip()


def conferir_subconjunto(
    pasta: Path,
    esperados: tuple[tuple[str, str], ...],
) -> tuple[int, list[str]]:
    """Valida que exatamente os pares esperados foram executados sem skip, falha ou duplicata."""
    erros: list[str] = []
    if not esperados:
        return 0, ["Lista de testes esperados está vazia."]

    arquivos = sorted(pasta.rglob("TEST-*.xml")) if pasta.is_dir() else []
    if not arquivos:
        return 0, [f"Nenhum relatório TEST-*.xml encontrado em {pasta}."]

    casos = []
    for arquivo in arquivos:
        try:
            arvore = ElementTree.parse(arquivo)
        except ElementTree.ParseError as exc:
            erros.append(f"XML inválido ({arquivo.name}): {exc}")
            continue
        casos.extend(arvore.iter("testcase"))

    if not casos:
        erros.append("O emulador não produziu resultados de testes nos XMLs.")
        return 0, erros

    for caso in casos:
        classe = caso.get("classname") or ""
        metodo = caso.get("name") or ""
        if any(caso.find(tag) is not None for tag in ("skipped", "failure", "error")):
            erros.append(f"Teste ignorado ou com falha: {classe}.{metodo}")

    executados = Counter((c.get("classname") or "", c.get("name") or "") for c in casos)
    esperados_set = set(esperados)

    for classe, metodo in esperados:
        if (classe, metodo) not in executados:
            erros.append(f"Teste esperado ausente: {classe}.{metodo}")

    for (classe, metodo), quantidade in sorted(executados.items()):
        if quantidade != 1:
            erros.append(f"Teste repetido ({quantidade}x): {classe}.{metodo}")
        if (classe, metodo) not in esperados_set:
            erros.append(f"Teste fora do subconjunto esperado: {classe}.{metodo}")

    return len(casos), erros


def _parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Valida um subconjunto exato de testes instrumentados nos XMLs."
    )
    parser.add_argument(
        "--pasta",
        default=str(PASTA_PADRAO),
        help="Diretório com os relatórios TEST-*.xml.",
    )
    parser.add_argument(
        "--teste",
        action="append",
        dest="testes",
        default=None,
        help="Par esperado no formato classe#metodo (pode repetir).",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = _parse_args(argv)
    if args.testes:
        try:
            esperados = tuple(parse_par(item) for item in args.testes)
        except ValueError as exc:
            print(f"::error::{exc}", file=sys.stderr)
            return 2
    else:
        esperados = SUBCONJUNTO_API26_PADRAO

    total, erros = conferir_subconjunto(Path(args.pasta), esperados)
    if erros:
        for erro in erros:
            print(f"::error::{erro}", file=sys.stderr)
        return 1

    resumo = f"Subconjunto validado — {total} testes aprovados exatamente como previsto."
    print(resumo)
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as saida:
            print(resumo, file=saida)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
