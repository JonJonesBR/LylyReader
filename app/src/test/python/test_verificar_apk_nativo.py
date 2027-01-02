"""Testes unitários de scripts/ci/verificar-apk-nativo.py com ZIPs sintéticos."""

from __future__ import annotations

import importlib.util
from pathlib import Path
import sys
import zipfile

import pytest

RAIZ = Path(__file__).resolve().parents[4]
SCRIPT = RAIZ / "scripts" / "ci" / "verificar-apk-nativo.py"

SPEC = importlib.util.spec_from_file_location("verificar_apk_nativo", SCRIPT)
assert SPEC is not None and SPEC.loader is not None
MOD = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = MOD
SPEC.loader.exec_module(MOD)

READELF_16K = """
Program Headers:
  Type           Offset   VirtAddr           PhysAddr           FileSiz  MemSiz   Flg Align
  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x001000 0x001000 R   0x4000
  LOAD           0x004000 0x0000000000004000 0x0000000000004000 0x001000 0x001000 R E 0x4000
"""

READELF_4K = """
Program Headers:
  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x001000 0x001000 R   0x1000
"""

READELF_64K = """
Program Headers:
  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x001000 0x001000 R   0x10000
"""


def _criar_apk(
    destino: Path,
    perfil: str = "ui",
    abis: tuple[str, ...] = MOD.ABIS_ESPERADAS,
    extras: list[tuple[str, bytes]] | None = None,
    omitir: set[str] | None = None,
    vazia: str | None = None,
) -> Path:
    omitir = omitir or set()
    with zipfile.ZipFile(destino, "w") as zf:
        for abi in abis:
            for nome in sorted(MOD.BIBLIOTECAS_POR_PERFIL[perfil]):
                chave = f"{abi}/{nome}"
                if chave in omitir:
                    continue
                dados = b"" if chave == vazia else b"\x7fELF-fake-" + nome.encode()
                zf.writestr(f"lib/{abi}/{nome}", dados)
        for caminho, dados in extras or []:
            zf.writestr(caminho, dados)
    return destino


def test_perfil_ui_passa_sem_phonon(tmp_path: Path) -> None:
    apk = _criar_apk(tmp_path / "ui.apk", perfil="ui")
    entradas, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: READELF_16K)
    assert erros == []
    assert len(entradas) == len(MOD.BIBLIOTECAS_COMUNS) * 2
    assert all(e.nome not in ("libptts_ffi.so", "libneutts.so", "libpokka_ffi.so") for e in entradas)


def test_perfis_exigem_moss_e_zonos_nas_duas_abis(tmp_path: Path) -> None:
    for perfil in ("ui", "completo"):
        apk = _criar_apk(
            tmp_path / f"sem-moss-zonos-{perfil}.apk",
            perfil=perfil,
            omitir={
                "arm64-v8a/libmoss_jni.so",
                "x86_64/libmoss_jni.so",
                "arm64-v8a/libzonos_jni.so",
                "x86_64/libzonos_jni.so",
            },
        )
        _, erros = MOD.verificar_apk_nativo(apk, perfil, executor_readelf=lambda _: READELF_16K)
        assert any("arm64-v8a/libmoss_jni.so" in e for e in erros)
        assert any("x86_64/libmoss_jni.so" in e for e in erros)
        assert any("arm64-v8a/libzonos_jni.so" in e for e in erros)
        assert any("x86_64/libzonos_jni.so" in e for e in erros)


def test_perfil_completo_exige_phonon_neutts_e_pokka_nas_duas_abis(tmp_path: Path) -> None:
    apk_ok = _criar_apk(tmp_path / "completo.apk", perfil="completo")
    _, erros_ok = MOD.verificar_apk_nativo(apk_ok, "completo", executor_readelf=lambda _: READELF_64K)
    assert erros_ok == []

    apk_sem_extras = _criar_apk(tmp_path / "sem-extras.apk", perfil="ui")
    _, erros = MOD.verificar_apk_nativo(
        apk_sem_extras, "completo", executor_readelf=lambda _: READELF_16K
    )
    assert any("arm64-v8a/libptts_ffi.so" in e for e in erros)
    assert any("x86_64/libptts_ffi.so" in e for e in erros)
    assert any("arm64-v8a/libneutts.so" in e for e in erros)
    assert any("x86_64/libneutts.so" in e for e in erros)
    assert any("arm64-v8a/libpokka_ffi.so" in e for e in erros)
    assert any("x86_64/libpokka_ffi.so" in e for e in erros)


def test_recusa_falta_de_abi(tmp_path: Path) -> None:
    apk = _criar_apk(tmp_path / "so-arm64.apk", abis=("arm64-v8a",))
    _, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: READELF_16K)
    assert any("ABI ausente no APK: x86_64" in e for e in erros)


def test_recusa_abi_divergente(tmp_path: Path) -> None:
    apk = _criar_apk(
        tmp_path / "abi-extra.apk",
        extras=[("lib/armeabi-v7a/libsupertonic_tts.so", b"\x7fELF")],
    )
    _, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: READELF_16K)
    assert any("armeabi-v7a" in e for e in erros)


def test_recusa_biblioteca_ausente_vazia_e_duplicada(tmp_path: Path) -> None:
    apk = _criar_apk(
        tmp_path / "problemas.apk",
        omitir={"arm64-v8a/libsupertonic_tts.so"},
        vazia="x86_64/libonnxruntime_supertonic.so",
        extras=[("lib/x86_64/libkitten_jni.so", b"\x7fELF-dup")],
    )
    _, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: READELF_16K)
    assert any("arm64-v8a/libsupertonic_tts.so" in e for e in erros)
    assert any("Biblioteca vazia no APK: x86_64/libonnxruntime_supertonic.so" in e for e in erros)
    assert any("Biblioteca duplicada no APK: x86_64/libkitten_jni.so" in e for e in erros)


def test_recusa_caminho_traversal_sem_extrair(tmp_path: Path) -> None:
    apk = _criar_apk(
        tmp_path / "traversal.apk",
        extras=[("lib/../evil.so", b"\x7fELF")],
    )
    _, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: READELF_16K)
    assert any("inseguro" in e for e in erros)
    assert not (tmp_path / "evil.so").exists()


def _manifesto(id_app: str, codificacao: str = "utf-16-le") -> bytes:
    """Manifesto binário mínimo: o id aparece como string do AXML, em UTF-16LE ou UTF-8."""
    return b"\x03\x00\x08\x00" + id_app.encode(codificacao) + b"\x00\x00"


def _extras_publicada() -> list[tuple[str, bytes]]:
    return [("AndroidManifest.xml", _manifesto(MOD.ID_PUBLICADA))]


def test_publicada_so_arm64_passa(tmp_path: Path) -> None:
    apk = _criar_apk(
        tmp_path / "publicada.apk", abis=("arm64-v8a",), extras=_extras_publicada()
    )
    entradas, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: READELF_16K)
    assert erros == []
    assert {e.abi for e in entradas} == {"arm64-v8a"}


def test_publicada_recusa_x86_64_em_lib(tmp_path: Path) -> None:
    apk = _criar_apk(tmp_path / "publicada-x86.apk", extras=_extras_publicada())
    _, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: READELF_16K)
    assert any("APK publicado só pode ter arm64-v8a" in e and "x86_64/" in e for e in erros)


@pytest.mark.parametrize(
    "asset",
    ["assets/chaquopy/stdlib-x86_64.imy", "assets/chaquopy/bootstrap-native/x86_64/zlib.cpython-311.so"],
)
def test_publicada_recusa_asset_chaquopy_x86_64(tmp_path: Path, asset: str) -> None:
    apk = _criar_apk(
        tmp_path / "publicada-asset.apk",
        abis=("arm64-v8a",),
        extras=_extras_publicada() + [(asset, b"x")],
    )
    _, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: READELF_16K)
    assert any("asset Python x86_64" in e for e in erros)


def test_debug_so_arm64_continua_falhando(tmp_path: Path) -> None:
    apk = _criar_apk(
        tmp_path / "debug-arm.apk",
        abis=("arm64-v8a",),
        extras=[("AndroidManifest.xml", _manifesto("com.jonjonesbr.audiobookgen.dev"))],
    )
    _, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: READELF_16K)
    assert any("ABI ausente no APK: x86_64" in e for e in erros)


def test_publicada_reconhece_id_em_utf8() -> None:
    assert MOD.e_publicada(_manifesto(MOD.ID_PUBLICADA, "utf-8"))


@pytest.mark.parametrize(
    "id_app",
    ["com.jonjonesbr.audiobookgen.debugger", "com.jonjonesbr.audiobookgen.debug.extra", "com.jonjonesbr.audiobookgen.dev"],
)
def test_id_com_sufixo_nao_e_publicada(id_app: str) -> None:
    assert not MOD.e_publicada(_manifesto(id_app))


@pytest.mark.parametrize(
    "saida, trecho",
    [
        (READELF_4K, "0x1000"),
        ("Program Headers:\n  GNU_STACK 0x0 0x0 0x0 0x0 0x0 RW 0\n", "nenhum segmento LOAD"),
        ("  LOAD 0x0 0x0 0x0 0x1 0x1 R ???\n", "inválido"),
    ],
)
def test_recusa_alinhamento_invalido(tmp_path: Path, saida: str, trecho: str) -> None:
    apk = _criar_apk(tmp_path / "alinhamento.apk")
    _, erros = MOD.verificar_apk_nativo(apk, "ui", executor_readelf=lambda _: saida)
    assert any(trecho in e for e in erros)


def test_readelf_real_nas_libs_supertonic_versionadas() -> None:
    readelf_bin = MOD.localizar_readelf()
    for abi in MOD.ABIS_ESPERADAS:
        so = RAIZ / "app" / "src" / "main" / "jniLibs" / abi / "libsupertonic_tts.so"
        saida = MOD._executar_readelf(readelf_bin, so)
        assert MOD.verificar_alinhamento_load(saida, f"{abi}/libsupertonic_tts.so") == []
