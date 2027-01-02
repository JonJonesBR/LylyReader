"""Confere consistência das versões e hashes nativos nos workflows, script e Gradle."""
import re
from pathlib import Path

import pytest

RAIZ = Path(__file__).resolve().parents[4]

CHAVES = (
    "ORT_SUPERTONIC_VERSION",
    "ORT_SUPERTONIC_SHA256",
    "SHERPA_ONNX_VERSION",
    "SHERPA_ONNX_SHA256",
)

WORKFLOWS = (
    ".github/workflows/checks.yml",
    ".github/workflows/ui-tests.yml",
    ".github/workflows/compat-api26.yml",
    ".github/workflows/android-ci.yml",
    ".github/workflows/release.yml",
    ".github/workflows/nightly.yml",
)

CHAVES_FFI = (
    "PHONON_XN_PTTS_COMMIT",
    "NEUTTS_COMMIT",
)

WORKFLOWS_FFI = (
    ".github/workflows/android-ci.yml",
    ".github/workflows/release.yml",
    ".github/workflows/nightly.yml",
)

SCRIPT_ORT = "scripts/fetch-onnxruntime.sh"
SCRIPT_PHONON = "scripts/ci/build-phonon-ffi.sh"
SCRIPT_NEUTTS = "scripts/ci/build-neutts.sh"
GRADLE_APP = "app/build.gradle.kts"


def _limpar_valor(bruto: str) -> str:
    valor = bruto.strip()
    if not valor:
        return ""
    if valor[0] in ('"', "'"):
        aspas = valor[0]
        if len(valor) < 2 or not valor.endswith(aspas):
            raise ValueError(f"Aspas desbalanceadas: {bruto!r}")
        return valor[1:-1].strip()
    return valor.split("#", 1)[0].strip()


def ler_env_superior(caminho: Path, chaves: tuple[str, ...] = CHAVES) -> dict[str, str]:
    """Lê as chaves pedidas do bloco env: de topo do workflow."""
    dentro_env = False
    viu_env = False
    valores: dict[str, str] = {}

    for linha in caminho.read_text(encoding="utf-8").splitlines():
        strip = linha.strip()
        if not strip or strip.startswith("#"):
            continue
        if not linha.startswith((" ", "\t")):
            if re.match(r"^env:\s*(#.*)?$", linha):
                if viu_env:
                    raise ValueError(f"{caminho.name}: bloco env: duplicado")
                dentro_env = True
                viu_env = True
            else:
                dentro_env = False
            continue
        if not dentro_env:
            continue
        correspondencia = re.match(r"^\s+([A-Z0-9_]+):(.*)$", linha)
        if not correspondencia:
            continue
        chave, bruto = correspondencia.group(1), correspondencia.group(2)
        if chave not in chaves:
            continue
        if chave in valores:
            raise ValueError(f"{caminho.name}: chave duplicada {chave}")
        valor = _limpar_valor(bruto)
        if not valor:
            raise ValueError(f"{caminho.name}: valor vazio para {chave}")
        valores[chave] = valor

    faltando = [c for c in chaves if c not in valores]
    if faltando:
        raise ValueError(f"{caminho.name}: chave(s) ausente(s): {', '.join(faltando)}")
    return valores


def ler_commit_script(caminho: Path) -> str:
    texto = caminho.read_text(encoding="utf-8")
    achados = re.findall(r'^COMMIT="([0-9a-f]{40})"$', texto, flags=re.M)
    if len(achados) != 1:
        raise ValueError(f"{caminho.name}: COMMIT ausente ou duplicado")
    return achados[0]


def ler_script_ort(caminho: Path) -> dict[str, str]:
    texto = caminho.read_text(encoding="utf-8")
    padroes = {
        "ORT_SUPERTONIC_VERSION": r'VERSION="\$\{ORT_SUPERTONIC_VERSION:-([^}]+)\}"',
        "ORT_SUPERTONIC_SHA256": r'SHA256="\$\{ORT_SUPERTONIC_SHA256:-([^}]+)\}"',
    }
    valores: dict[str, str] = {}
    for chave, padrao in padroes.items():
        achados = re.findall(padrao, texto)
        if len(achados) != 1 or not achados[0].strip():
            raise ValueError(f"{caminho.name}: referência ausente ou duplicada para {chave}")
        valores[chave] = achados[0].strip()
    return valores


def ler_gradle_sherpa(caminho: Path) -> str:
    texto = caminho.read_text(encoding="utf-8")
    achados = re.findall(r'libs/sherpa-onnx-static-link-onnxruntime-([^"/]+)\.aar', texto)
    if len(achados) != 1 or not achados[0].strip():
        raise ValueError(f"{caminho.name}: referência ausente ou duplicada para SHERPA_ONNX_VERSION")
    return achados[0].strip()


def conferir_versoes_nativas(raiz: Path) -> None:
    referencia_nome = WORKFLOWS[0]
    referencia = ler_env_superior(raiz / referencia_nome)
    divergencias: list[str] = []

    for rel in WORKFLOWS[1:]:
        atual = ler_env_superior(raiz / rel)
        for chave in CHAVES:
            if atual[chave] != referencia[chave]:
                divergencias.append(f"{rel}: {chave}={atual[chave]} != {referencia_nome}:{referencia[chave]}")

    script = ler_script_ort(raiz / SCRIPT_ORT)
    for chave, valor in script.items():
        if valor != referencia[chave]:
            divergencias.append(f"{SCRIPT_ORT}: {chave}={valor} != {referencia_nome}:{referencia[chave]}")

    gradle_sherpa = ler_gradle_sherpa(raiz / GRADLE_APP)
    if gradle_sherpa != referencia["SHERPA_ONNX_VERSION"]:
        divergencias.append(
            f"{GRADLE_APP}: SHERPA_ONNX_VERSION={gradle_sherpa} != "
            f"{referencia_nome}:{referencia['SHERPA_ONNX_VERSION']}"
        )

    ref_ffi_nome = WORKFLOWS_FFI[0]
    ref_ffi = ler_env_superior(raiz / ref_ffi_nome, CHAVES_FFI)
    for rel in WORKFLOWS_FFI[1:]:
        atual = ler_env_superior(raiz / rel, CHAVES_FFI)
        for chave in CHAVES_FFI:
            if atual[chave] != ref_ffi[chave]:
                divergencias.append(f"{rel}: {chave}={atual[chave]} != {ref_ffi_nome}:{ref_ffi[chave]}")

    commit_phonon = ler_commit_script(raiz / SCRIPT_PHONON)
    if commit_phonon != ref_ffi["PHONON_XN_PTTS_COMMIT"]:
        divergencias.append(
            f"{SCRIPT_PHONON}: COMMIT={commit_phonon} != {ref_ffi_nome}:{ref_ffi['PHONON_XN_PTTS_COMMIT']}"
        )
    commit_neutts = ler_commit_script(raiz / SCRIPT_NEUTTS)
    if commit_neutts != ref_ffi["NEUTTS_COMMIT"]:
        divergencias.append(
            f"{SCRIPT_NEUTTS}: COMMIT={commit_neutts} != {ref_ffi_nome}:{ref_ffi['NEUTTS_COMMIT']}"
        )

    if divergencias:
        raise AssertionError("Divergência nas versões nativas:\n" + "\n".join(divergencias))


def _copiar_fixture(destino: Path) -> None:
    for rel in (*WORKFLOWS, SCRIPT_ORT, SCRIPT_PHONON, SCRIPT_NEUTTS, GRADLE_APP):
        alvo = destino / rel
        alvo.parent.mkdir(parents=True, exist_ok=True)
        alvo.write_text((RAIZ / rel).read_text(encoding="utf-8"), encoding="utf-8")


def test_versoes_nativas_do_repositorio_coincidem() -> None:
    conferir_versoes_nativas(RAIZ)


@pytest.mark.parametrize("workflow", WORKFLOWS)
def test_detecta_um_digito_alterado_em_cada_workflow(tmp_path: Path, workflow: str) -> None:
    _copiar_fixture(tmp_path)
    alvo = tmp_path / workflow
    original = alvo.read_text(encoding="utf-8")
    alterado = original.replace(
        "09c0780ae8d734ef2774bdf498b624729a855e6f9a8e488a0e7398a4e7396032",
        "19c0780ae8d734ef2774bdf498b624729a855e6f9a8e488a0e7398a4e7396032",
        1,
    )
    assert alterado != original
    alvo.write_text(alterado, encoding="utf-8")

    with pytest.raises(AssertionError, match="ORT_SUPERTONIC_SHA256"):
        conferir_versoes_nativas(tmp_path)


def test_detecta_chave_removida_vazia_e_duplicada(tmp_path: Path) -> None:
    _copiar_fixture(tmp_path)
    alvo = tmp_path / WORKFLOWS[1]
    base = alvo.read_text(encoding="utf-8")

    # Removida
    alvo.write_text(re.sub(r'^\s+SHERPA_ONNX_VERSION:.*\n', "", base, flags=re.M), encoding="utf-8")
    with pytest.raises(ValueError, match="ui-tests.yml.*SHERPA_ONNX_VERSION"):
        conferir_versoes_nativas(tmp_path)

    # Vazia
    alvo.write_text(
        re.sub(r'(^\s+SHERPA_ONNX_VERSION:).*$', r'\1 ""', base, flags=re.M),
        encoding="utf-8",
    )
    with pytest.raises(ValueError, match="ui-tests.yml.*SHERPA_ONNX_VERSION"):
        conferir_versoes_nativas(tmp_path)

    # Duplicada
    alvo.write_text(
        base.replace(
            '  SHERPA_ONNX_VERSION: "1.13.7"\n',
            '  SHERPA_ONNX_VERSION: "1.13.7"\n  SHERPA_ONNX_VERSION: "1.13.7"\n',
            1,
        ),
        encoding="utf-8",
    )
    with pytest.raises(ValueError, match="ui-tests.yml.*duplicada.*SHERPA_ONNX_VERSION"):
        conferir_versoes_nativas(tmp_path)


def test_detecta_divergencia_em_script_e_gradle(tmp_path: Path) -> None:
    _copiar_fixture(tmp_path)
    script = tmp_path / SCRIPT_ORT
    script.write_text(script.read_text(encoding="utf-8").replace("1.26.0", "1.26.1", 1), encoding="utf-8")
    with pytest.raises(AssertionError, match="fetch-onnxruntime.sh.*ORT_SUPERTONIC_VERSION"):
        conferir_versoes_nativas(tmp_path)

    _copiar_fixture(tmp_path)
    gradle = tmp_path / GRADLE_APP
    gradle.write_text(
        gradle.read_text(encoding="utf-8").replace(
            "libs/sherpa-onnx-static-link-onnxruntime-1.13.7.aar",
            "libs/sherpa-onnx-static-link-onnxruntime-1.13.8.aar",
            1,
        ),
        encoding="utf-8",
    )
    with pytest.raises(AssertionError, match="build.gradle.kts.*SHERPA_ONNX_VERSION"):
        conferir_versoes_nativas(tmp_path)


def test_detecta_divergencia_de_commit_ffi(tmp_path: Path) -> None:
    _copiar_fixture(tmp_path)
    script_phonon = tmp_path / SCRIPT_PHONON
    script_phonon.write_text(
        script_phonon.read_text(encoding="utf-8").replace(
            "523370051ad9e199ea59f18f94172dde1200f080",
            "623370051ad9e199ea59f18f94172dde1200f080",
            1,
        ),
        encoding="utf-8",
    )
    with pytest.raises(AssertionError, match="build-phonon-ffi.sh"):
        conferir_versoes_nativas(tmp_path)

    _copiar_fixture(tmp_path)
    wf = tmp_path / ".github/workflows/release.yml"
    wf.write_text(
        wf.read_text(encoding="utf-8").replace(
            "dfd1c3c88297c190f69ca6b7f7b3431373a211fa",
            "efd1c3c88297c190f69ca6b7f7b3431373a211fa",
            1,
        ),
        encoding="utf-8",
    )
    with pytest.raises(AssertionError, match="release.yml.*NEUTTS_COMMIT"):
        conferir_versoes_nativas(tmp_path)
