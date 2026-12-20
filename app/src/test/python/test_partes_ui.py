"""Testes de particionamento e conferência dos resultados de UI (scripts/ci)."""
import os
import re
import subprocess
import sys
from pathlib import Path
from xml.etree import ElementTree as ET

import pytest

RAIZ = Path(__file__).resolve().parents[4]
SCRIPTS_CI = RAIZ / "scripts" / "ci"
SCRIPT_CONFERIR = SCRIPTS_CI / "conferir-resultados-ui.py"

sys.path.insert(0, str(SCRIPTS_CI))
import partes_ui  # noqa: E402


def _criar_classe_kt(base: Path, pacote: str, nome: str, metodos: list[str]) -> str:
    pasta = base / "app" / "src" / "androidTest" / "java" / Path(*pacote.split("."))
    pasta.mkdir(parents=True, exist_ok=True)
    corpo = "\n".join(f"    @Test fun {m}() {{}}" for m in metodos)
    arquivo = pasta / f"{nome}.kt"
    arquivo.write_text(f"package {pacote}\n\nclass {nome} {{\n{corpo}\n}}\n", encoding="utf-8")
    return f"{pacote}.{nome}"


def _criar_fixture_classes(base: Path) -> dict[str, list[str]]:
    espec = {
        "AlphaTest": ["a1", "a2"],
        "BetaTest": ["b1"],
        "GammaTest": ["g1", "g2", "g3"],
        "DeltaTest": ["d1"],
        "EpsilonTest": ["e1", "e2"],
    }
    return {
        _criar_classe_kt(base, "com.exemplo.ui", nome, metodos): metodos
        for nome, metodos in espec.items()
    }


def _escrever_xml(base: Path, casos: list[tuple[str, str, str | None]], arquivo: str = "TEST-ui.xml") -> None:
    pasta = base / "app" / "build" / "outputs" / "androidTest-results" / "connected" / "debug"
    pasta.mkdir(parents=True, exist_ok=True)
    suite = ET.Element("testsuite", name="ui")
    for classe, metodo, problema in casos:
        caso = ET.SubElement(suite, "testcase", classname=classe, name=metodo)
        if problema is not None:
            ET.SubElement(caso, problema, message=f"problema-{problema}")
    ET.ElementTree(suite).write(pasta / arquivo, encoding="utf-8", xml_declaration=True)


def _rodar_conferir(cwd: Path, total: int, parte: int) -> tuple[subprocess.CompletedProcess[str], Path]:
    resumo = cwd / "step-summary.md"
    env = os.environ.copy()
    env["UI_PARTES"] = str(total)
    env["UI_PARTE_NUMERO"] = str(parte)
    env["GITHUB_STEP_SUMMARY"] = str(resumo)
    env["PYTHONPATH"] = str(SCRIPTS_CI)
    proc = subprocess.run(
        [sys.executable, str(SCRIPT_CONFERIR)],
        cwd=cwd,
        env=env,
        capture_output=True,
        text=True,
        check=False,
    )
    return proc, resumo


def test_distribuir_uma_e_quatro_partes_deterministico(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    esperadas = _criar_fixture_classes(tmp_path)
    monkeypatch.chdir(tmp_path)

    uma_parte = partes_ui.distribuir(1)
    assert len(uma_parte) == 1
    assert uma_parte[0] == esperadas

    quatro_a = partes_ui.distribuir(4)
    quatro_b = partes_ui.distribuir(4)
    assert quatro_a == quatro_b
    assert len(quatro_a) == 4

    vistas = [classe for parte in quatro_a for classe in parte]
    assert sorted(vistas) == sorted(esperadas)
    assert len(vistas) == len(set(vistas))


def test_distribuir_e_argumento_rejeitam_entradas_invalidas(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _criar_fixture_classes(tmp_path)
    monkeypatch.chdir(tmp_path)

    with pytest.raises(ValueError):
        partes_ui.distribuir(0)
    with pytest.raises(ValueError):
        partes_ui.distribuir(-1)
    with pytest.raises(ValueError):
        partes_ui.distribuir(6)

    partes = partes_ui.distribuir(4)
    with pytest.raises(ValueError):
        partes_ui.argumento(partes, 0)
    with pytest.raises(ValueError):
        partes_ui.argumento(partes, 5)


def test_argumento_not_class_exclui_uniao_das_anteriores(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _criar_fixture_classes(tmp_path)
    monkeypatch.chdir(tmp_path)

    partes = partes_ui.distribuir(4)
    anteriores = {classe for parte in partes[:-1] for classe in parte}

    for numero in range(1, 4):
        arg = partes_ui.argumento(partes, numero)
        assert arg.startswith("class=")
        assert set(arg.removeprefix("class=").split(",")) == set(partes[numero - 1])

    ultimo = partes_ui.argumento(partes, 4)
    assert ultimo.startswith("notClass=")
    excluidas = set(ultimo.removeprefix("notClass=").split(","))
    assert excluidas == anteriores
    assert excluidas.isdisjoint(partes[-1].keys())


def test_conferir_aceita_parte_valida_e_extra_na_ultima(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _criar_fixture_classes(tmp_path)
    monkeypatch.chdir(tmp_path)
    partes = partes_ui.distribuir(4)

    casos_p1 = [(c, m, None) for c, ms in partes[0].items() for m in ms]
    _escrever_xml(tmp_path, casos_p1)
    proc1, resumo1 = _rodar_conferir(tmp_path, 4, 1)
    assert proc1.returncode == 0, proc1.stderr + proc1.stdout
    assert "Parte 1 de 4" in resumo1.read_text(encoding="utf-8")

    casos_p4 = [(c, m, None) for c, ms in partes[3].items() for m in ms]
    casos_p4.append(("com.exemplo.ui.ForaDoPadraoJavaTest", "testeExtra", None))
    _escrever_xml(tmp_path, casos_p4)
    proc4, resumo4 = _rodar_conferir(tmp_path, 4, 4)
    assert proc4.returncode == 0, proc4.stderr + proc4.stdout
    assert "Parte 4 de 4" in resumo4.read_text(encoding="utf-8")


def test_conferir_rejeita_vazio(tmp_path: Path) -> None:
    _criar_fixture_classes(tmp_path)
    pasta = tmp_path / "app" / "build" / "outputs" / "androidTest-results" / "connected"
    pasta.mkdir(parents=True, exist_ok=True)
    proc, _ = _rodar_conferir(tmp_path, 4, 1)
    assert proc.returncode != 0
    assert "não produziu resultados" in proc.stderr


def test_conferir_rejeita_ausente_repetido_e_outra_parte(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    _criar_fixture_classes(tmp_path)
    monkeypatch.chdir(tmp_path)
    partes = partes_ui.distribuir(4)
    casos_p1 = [(c, m, None) for c, ms in partes[0].items() for m in ms]
    casos_p2 = [(c, m, None) for c, ms in partes[1].items() for m in ms]

    # Ausente
    _escrever_xml(tmp_path, casos_p1[:-1])
    proc_ausente, _ = _rodar_conferir(tmp_path, 4, 1)
    assert proc_ausente.returncode != 0
    assert "Teste ausente" in proc_ausente.stderr

    # Repetido
    _escrever_xml(tmp_path, casos_p1 + [casos_p1[0]])
    proc_rep, _ = _rodar_conferir(tmp_path, 4, 1)
    assert proc_rep.returncode != 0
    assert "repetido ou na parte errada" in proc_rep.stderr

    # Classe da outra parte
    _escrever_xml(tmp_path, casos_p1 + [casos_p2[0]])
    proc_outra, _ = _rodar_conferir(tmp_path, 4, 1)
    assert proc_outra.returncode != 0
    assert "repetido ou na parte errada" in proc_outra.stderr

    # Extra na parte não-final
    _escrever_xml(tmp_path, casos_p1 + [("com.exemplo.ui.ExtraTest", "extra", None)])
    proc_extra, _ = _rodar_conferir(tmp_path, 4, 1)
    assert proc_extra.returncode != 0
    assert "repetido ou na parte errada" in proc_extra.stderr


@pytest.mark.parametrize("tag", ["skipped", "error", "failure"])
def test_conferir_rejeita_status_invalido(tmp_path: Path, monkeypatch: pytest.MonkeyPatch, tag: str) -> None:
    _criar_fixture_classes(tmp_path)
    monkeypatch.chdir(tmp_path)
    partes = partes_ui.distribuir(4)
    casos = [(c, m, None) for c, ms in partes[0].items() for m in ms]
    classe, metodo, _ = casos[0]
    casos[0] = (classe, metodo, tag)

    _escrever_xml(tmp_path, casos)
    proc, _ = _rodar_conferir(tmp_path, 4, 1)
    assert proc.returncode != 0
    assert "ignorado ou com falha" in proc.stderr


def test_arquivos_kotlin_reais_de_ui_seguem_convencao(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.chdir(RAIZ)
    partes = partes_ui.distribuir(4)
    reconhecidas = {classe for parte in partes for classe in parte}
    fora_da_analise = []

    for arquivo in sorted((RAIZ / "app" / "src" / "androidTest").rglob("*.kt")):
        fonte = arquivo.read_text(encoding="utf-8")
        if "@Test" not in fonte:
            continue
        pacote = re.search(r"^package ([\w.]+)", fonte, re.M)
        nome = f"{pacote[1]}.{arquivo.stem}" if pacote else str(arquivo)
        if nome not in reconhecidas:
            fora_da_analise.append(str(arquivo.relative_to(RAIZ)))

    assert fora_da_analise == [], f"Arquivos Kotlin com @Test fora de partes_ui.py: {fora_da_analise}"
    assert len(reconhecidas) >= 4
