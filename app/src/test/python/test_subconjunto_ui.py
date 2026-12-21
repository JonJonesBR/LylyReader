"""Testes unitários de scripts/ci/conferir-subconjunto-ui.py."""

from __future__ import annotations

import importlib.util
from pathlib import Path
import sys

RAIZ = Path(__file__).resolve().parents[4]
SCRIPT = RAIZ / "scripts" / "ci" / "conferir-subconjunto-ui.py"

SPEC = importlib.util.spec_from_file_location("conferir_subconjunto_ui", SCRIPT)
assert SPEC is not None and SPEC.loader is not None
MOD = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = MOD
SPEC.loader.exec_module(MOD)


def _gravar_xml(pasta: Path, nome: str, casos: list[tuple[str, str, str | None]]) -> None:
    pasta.mkdir(parents=True, exist_ok=True)
    linhas = ['<?xml version="1.0" encoding="utf-8"?>', '<testsuite name="ui">']
    for classe, metodo, tag_extra in casos:
        if tag_extra:
            linhas.append(f'  <testcase classname="{classe}" name="{metodo}"><{tag_extra}/></testcase>')
        else:
            linhas.append(f'  <testcase classname="{classe}" name="{metodo}"/>')
    linhas.append("</testsuite>")
    (pasta / nome).write_text("\n".join(linhas), encoding="utf-8")


def test_subconjunto_exato_passa(tmp_path: Path) -> None:
    casos = [(c, m, None) for c, m in MOD.SUBCONJUNTO_API26_PADRAO]
    _gravar_xml(tmp_path, "TEST-api26.xml", casos)
    total, erros = MOD.conferir_subconjunto(tmp_path, MOD.SUBCONJUNTO_API26_PADRAO)
    assert total == 3
    assert erros == []


def test_recusa_xml_faltante(tmp_path: Path) -> None:
    total, erros = MOD.conferir_subconjunto(tmp_path, MOD.SUBCONJUNTO_API26_PADRAO)
    assert total == 0
    assert any("Nenhum relatório TEST-*.xml" in e for e in erros)


def test_recusa_teste_ausente(tmp_path: Path) -> None:
    casos = [(c, m, None) for c, m in MOD.SUBCONJUNTO_API26_PADRAO[:-1]]
    _gravar_xml(tmp_path, "TEST-parcial.xml", casos)
    _, erros = MOD.conferir_subconjunto(tmp_path, MOD.SUBCONJUNTO_API26_PADRAO)
    assert any("ausente" in e and "SupertonicNativoTest" in e for e in erros)


def test_recusa_teste_extra_e_repetido(tmp_path: Path) -> None:
    primeiro = MOD.SUBCONJUNTO_API26_PADRAO[0]
    casos = [(c, m, None) for c, m in MOD.SUBCONJUNTO_API26_PADRAO]
    casos.append((primeiro[0], primeiro[1], None))
    casos.append(("com.exemplo.OutroTest", "extra", None))
    _gravar_xml(tmp_path, "TEST-extra.xml", casos)
    _, erros = MOD.conferir_subconjunto(tmp_path, MOD.SUBCONJUNTO_API26_PADRAO)
    assert any("repetido (2x)" in e for e in erros)
    assert any("fora do subconjunto" in e and "OutroTest.extra" in e for e in erros)


def test_recusa_skipped_failure_e_error(tmp_path: Path) -> None:
    c1, c2, c3 = MOD.SUBCONJUNTO_API26_PADRAO
    _gravar_xml(
        tmp_path,
        "TEST-falha.xml",
        [
            (c1[0], c1[1], "skipped"),
            (c2[0], c2[1], "failure"),
            (c3[0], c3[1], "error"),
        ],
    )
    _, erros = MOD.conferir_subconjunto(tmp_path, MOD.SUBCONJUNTO_API26_PADRAO)
    assert len([e for e in erros if "ignorado ou com falha" in e]) == 3


def test_parse_par_valido_e_invalido() -> None:
    assert MOD.parse_par("a.B#c") == ("a.B", "c")
    for invalido in ("sem-hash", "#metodo", "classe#"):
        try:
            MOD.parse_par(invalido)
        except ValueError:
            pass
        else:
            raise AssertionError(f"Esperava ValueError para {invalido!r}")
