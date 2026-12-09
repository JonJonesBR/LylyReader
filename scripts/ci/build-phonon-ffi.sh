#!/usr/bin/env bash
# Compila a libptts_ffi.so do motor Phonon (xn-ptts, tag v0.8.2) para arm64-v8a e x86_64 e
# copia para app/src/main/jniLibs/<abi>/. Usado pelos workflows antes do Gradle; a .so não é versionada.
#
# Precisa de cargo-ndk no PATH e de ANDROID_NDK_HOME apontando para um NDK.
# Diretório de trabalho: variável PHONON_WORKDIR (padrão ${RUNNER_TEMP:-/tmp}/xn-ptts).
set -euo pipefail

REPO_URL="https://github.com/gradium-ai/xn-ptts.git"
TAG="v0.8.2"
# Commit exato da tag v0.8.2: o clone só segue se o HEAD for este.
COMMIT="523370051ad9e199ea59f18f94172dde1200f080"
ABIS=(arm64-v8a x86_64)

RAIZ="$(cd "$(dirname "$0")/../.." && pwd)"
TRABALHO="${PHONON_WORKDIR:-${RUNNER_TEMP:-/tmp}/xn-ptts}"

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "Erro: cargo-ndk não encontrado (instale com: cargo install cargo-ndk --locked)." >&2
  exit 1
fi
if [ -z "${ANDROID_NDK_HOME:-}" ] || [ ! -d "$ANDROID_NDK_HOME" ]; then
  echo "Erro: ANDROID_NDK_HOME não aponta para um NDK." >&2
  exit 1
fi

# Clone limpo a cada execução, para não reaproveitar build de outra versão.
if [ -n "$TRABALHO" ] && [ "$TRABALHO" != "/" ]; then
  rm -rf "$TRABALHO"
fi
git clone --depth 1 --branch "$TAG" "$REPO_URL" "$TRABALHO"

HEAD_ATUAL="$(git -C "$TRABALHO" rev-parse HEAD)"
if [ "$HEAD_ATUAL" != "$COMMIT" ]; then
  echo "Erro: a tag $TAG aponta para $HEAD_ATUAL, esperado $COMMIT." >&2
  exit 1
fi

bash "$TRABALHO/android/build.sh"

for abi in "${ABIS[@]}"; do
  origem="$TRABALHO/android/jniLibs/$abi/libptts_ffi.so"
  destino="$RAIZ/app/src/main/jniLibs/$abi"
  if [ ! -f "$origem" ]; then
    echo "Erro: $origem não foi gerada." >&2
    exit 1
  fi
  mkdir -p "$destino"
  cp "$origem" "$destino/libptts_ffi.so"
  echo "libptts_ffi.so copiada para $abi."
done
