#!/usr/bin/env python3
"""Confere o contrato nativo (ABIs, bibliotecas e alinhamento LOAD) de um APK."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from typing import Callable, Mapping
import zipfile

# APK de teste (debug) e demais variantes: arm64-v8a e x86_64 (o emulador do CI é x86_64).
ABIS_ESPERADAS: tuple[str, ...] = ("arm64-v8a", "x86_64")
# APK publicado (id .debug, ver app/build.gradle.kts): só arm64-v8a, e sem asset Python x86_64.
ABIS_PUBLICADA: tuple[str, ...] = ("arm64-v8a",)
ID_PUBLICADA = "com.jonjonesbr.audiobookgen.debug"
ALINHAMENTO_MINIMO = 0x4000

BIBLIOTECAS_COMUNS: frozenset[str] = frozenset(
    {
        "libsupertonic_tts.so",
        "libonnxruntime_supertonic.so",
        "libsherpa-onnx-jni.so",
        "libpockettts_jni.so",
        "libparadee_jni.so",
        "libtinyvoca_jni.so",
        "libkitten_jni.so",
        "libmoss_jni.so",
        "libzonos_jni.so",
    }
)

BIBLIOTECAS_POR_PERFIL: Mapping[str, frozenset[str]] = {
    "ui": BIBLIOTECAS_COMUNS,
    "completo": BIBLIOTECAS_COMUNS | {"libptts_ffi.so", "libneutts.so", "libpokka_ffi.so"},
}

ExecutorReadelf = Callable[[Path], str]


@dataclass(frozen=True)
class EntradaNativa:
    abi: str
    nome: str
    tamanho: int


def localizar_readelf(caminho_explicito: str | None = None) -> str:
    """Encontra llvm-readelf do NDK (ou readelf no PATH) sem exigir shell."""
    if caminho_explicito:
        return caminho_explicito

    import os

    ndk = os.environ.get("ANDROID_NDK_HOME")
    if ndk:
        base = Path(ndk) / "toolchains" / "llvm" / "prebuilt"
        if base.is_dir():
            candidatos = sorted(base.glob("*/bin/llvm-readelf"))
            for candidato in candidatos:
                if candidato.is_file() and os.access(candidato, os.X_OK):
                    return str(candidato)

    for nome in ("llvm-readelf", "readelf"):
        encontrado = shutil.which(nome)
        if encontrado:
            return encontrado

    raise FileNotFoundError("llvm-readelf/readelf não encontrado.")


def e_publicada(manifesto: bytes) -> bool:
    """Diz se o AndroidManifest.xml binário traz o id da publicada (UTF-16LE ou UTF-8).

    O id precisa terminar ali: "...debugger" ou "...debug.Algo" não conta.
    """
    padroes = (
        re.escape(ID_PUBLICADA.encode("utf-16-le")) + rb"(?![A-Za-z0-9_.]\x00)",
        re.escape(ID_PUBLICADA.encode("utf-8")) + rb"(?![A-Za-z0-9_.])",
    )
    return any(re.search(padrao, manifesto) for padrao in padroes)


def verificar_alinhamento_load(saida_readelf: str, referencia: str) -> list[str]:
    """Valida que há ao menos um segmento LOAD e que todos alinham em múltiplos de 16 KB."""
    erros: list[str] = []
    segmentos = 0

    for linha in saida_readelf.splitlines():
        partes = linha.split()
        if not partes or partes[0] != "LOAD":
            continue
        segmentos += 1
        token = partes[-1]
        try:
            alinhamento = int(token, 16) if token.startswith(("0x", "0X")) else int(token, 10)
        except ValueError:
            erros.append(f"{referencia}: alinhamento LOAD inválido ({token}).")
            continue
        if alinhamento < ALINHAMENTO_MINIMO or alinhamento % ALINHAMENTO_MINIMO != 0:
            erros.append(
                f"{referencia}: alinhamento LOAD 0x{alinhamento:x} abaixo ou fora de múltiplo de 0x{ALINHAMENTO_MINIMO:x}."
            )

    if segmentos == 0:
        erros.append(f"{referencia}: nenhum segmento LOAD encontrado.")
    return erros


def _executar_readelf(readelf_bin: str, arquivo: Path) -> str:
    resultado = subprocess.run(
        [readelf_bin, "-Wl", str(arquivo)],
        capture_output=True,
        text=True,
        check=False,
    )
    if resultado.returncode != 0:
        raise RuntimeError(
            f"readelf falhou ({resultado.returncode}): {resultado.stderr.strip()}"
        )
    return resultado.stdout


def _validar_caminho_lib(nome_zip: str) -> tuple[str, str] | None:
    """Aceita apenas lib/<abi>/<arquivo>.so seguro; retorna None para fora de lib/."""
    if not nome_zip.startswith("lib/"):
        return None
    if "\\" in nome_zip or nome_zip.endswith("/"):
        raise ValueError(f"Entrada nativa inválida no ZIP: {nome_zip!r}")
    partes = nome_zip.split("/")
    if len(partes) != 3 or any(p in ("", ".", "..") for p in partes):
        raise ValueError(f"Caminho nativo inseguro ou inesperado no ZIP: {nome_zip!r}")
    _, abi, arquivo = partes
    if not arquivo.endswith(".so"):
        raise ValueError(f"Arquivo inesperado sob lib/: {nome_zip!r}")
    return abi, arquivo


def verificar_apk_nativo(
    apk: Path,
    perfil: str,
    executor_readelf: ExecutorReadelf | None = None,
    readelf_bin: str | None = None,
) -> tuple[list[EntradaNativa], list[str]]:
    """Inspeciona o APK sem extrair caminhos arbitrários e retorna (entradas, erros)."""
    if perfil not in BIBLIOTECAS_POR_PERFIL:
        raise ValueError(f"Perfil inválido: {perfil!r}. Use: {', '.join(BIBLIOTECAS_POR_PERFIL)}.")

    esperadas = BIBLIOTECAS_POR_PERFIL[perfil]
    erros: list[str] = []
    por_abi: dict[str, dict[str, zipfile.ZipInfo]] = {}
    entradas: list[EntradaNativa] = []

    if not apk.is_file():
        return [], [f"APK não encontrado: {apk}"]

    if executor_readelf is None:
        try:
            binario = localizar_readelf(readelf_bin)
        except FileNotFoundError as exc:
            return [], [str(exc)]
        executor_readelf = lambda p: _executar_readelf(binario, p)

    try:
        zf = zipfile.ZipFile(apk, "r")
    except zipfile.BadZipFile as exc:
        return [], [f"APK inválido: {exc}"]

    with zf:
        manifesto = zf.read("AndroidManifest.xml") if "AndroidManifest.xml" in zf.namelist() else None
        publicada = manifesto is not None and e_publicada(manifesto)
        abis = ABIS_PUBLICADA if publicada else ABIS_ESPERADAS
        vistos: set[str] = set()
        for info in zf.infolist():
            # Tanto os pacotes (requirements-x86_64.imy) quanto a pasta bootstrap-native/x86_64/.
            if publicada and info.filename.startswith("assets/chaquopy/") and "x86_64" in info.filename:
                erros.append(f"APK publicado não pode conter asset Python x86_64: {info.filename}.")
                continue
            try:
                parsed = _validar_caminho_lib(info.filename)
            except ValueError as exc:
                erros.append(str(exc))
                continue
            if parsed is None:
                continue

            abi, nome = parsed
            chave = f"{abi}/{nome}"
            if chave in vistos:
                erros.append(f"Biblioteca duplicada no APK: {chave}.")
                continue
            vistos.add(chave)

            if publicada and abi not in ABIS_PUBLICADA:
                erros.append(f"APK publicado só pode ter {', '.join(ABIS_PUBLICADA)}; encontrado {chave}.")
                continue

            if abi not in ABIS_ESPERADAS:
                erros.append(f"ABI divergente/inesperada no APK: {abi} ({nome}).")
                continue

            if info.file_size <= 0:
                erros.append(f"Biblioteca vazia no APK: {chave}.")
                continue

            por_abi.setdefault(abi, {})[nome] = info
            entradas.append(EntradaNativa(abi=abi, nome=nome, tamanho=info.file_size))

        for abi in abis:
            presentes = por_abi.get(abi, {})
            if not presentes:
                erros.append(f"ABI ausente no APK: {abi}.")
                continue
            faltando = sorted(esperadas - presentes.keys())
            for nome in faltando:
                erros.append(f"Biblioteca obrigatória ausente no perfil {perfil}: {abi}/{nome}.")

            for nome in sorted(esperadas & presentes.keys()):
                info = presentes[nome]
                with tempfile.NamedTemporaryFile(suffix=".so") as tmp:
                    with zf.open(info, "r") as src:
                        shutil.copyfileobj(src, tmp)
                    tmp.flush()
                    try:
                        saida = executor_readelf(Path(tmp.name))
                    except RuntimeError as exc:
                        erros.append(f"{abi}/{nome}: {exc}")
                        continue
                erros.extend(verificar_alinhamento_load(saida, f"{abi}/{nome}"))

    entradas.sort(key=lambda e: (e.abi, e.nome))
    return entradas, erros


def _parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Verifica o contrato nativo de um APK.")
    parser.add_argument("--apk", required=True, help="Caminho do APK a verificar.")
    parser.add_argument(
        "--perfil",
        required=True,
        choices=tuple(BIBLIOTECAS_POR_PERFIL.keys()),
        help="Perfil esperado: 'ui' (sem Phonon) ou 'completo' (com Phonon).",
    )
    parser.add_argument("--readelf", default=None, help="Caminho explícito do llvm-readelf/readelf.")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = _parse_args(argv)
    entradas, erros = verificar_apk_nativo(
        apk=Path(args.apk),
        perfil=args.perfil,
        readelf_bin=args.readelf,
    )
    for entrada in entradas:
        print(f"{entrada.abi} {entrada.nome} {entrada.tamanho}")
    if erros:
        for erro in erros:
            print(f"ERRO: {erro}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
