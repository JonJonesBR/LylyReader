#!/usr/bin/env bash
# Compila a libpokka_ffi.so (rust/pokka, a ponte em C do motor Pokka) para arm64-v8a e x86_64 e copia para
# app/src/main/jniLibs/<abi>/. Usado pelos workflows antes do Gradle; a .so não é versionada.
#
# Precisa de Rust (rustup), de cargo-ndk no PATH e de ANDROID_NDK_HOME apontando para um NDK. A revisão do Pokka e as
# dependências ficam fixas em rust/pokka/Cargo.toml e Cargo.lock.
# Diretório de trabalho: variável POKKA_WORKDIR (padrão ${RUNNER_TEMP:-/tmp}/pokka-ffi).
set -euo pipefail

RAIZ="$(cd "$(dirname "$0")/../.." && pwd)"
TRABALHO="${POKKA_WORKDIR:-${RUNNER_TEMP:-/tmp}/pokka-ffi}"
ABIS=(arm64-v8a x86_64)

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "Erro: cargo-ndk não encontrado (instale com: cargo install cargo-ndk --locked)." >&2
  exit 1
fi
if [ -z "${ANDROID_NDK_HOME:-}" ] || [ ! -d "$ANDROID_NDK_HOME" ]; then
  echo "Erro: ANDROID_NDK_HOME não aponta para um NDK." >&2
  exit 1
fi

# O Pokka descobre dotprod e i8mm no aparelho: a compilação fica no ARMv8 básico. Páginas de 16 KB: exigência do
# Android 15, que os NDK anteriores ao r28 não atendem sozinhos.
unset RUSTFLAGS CARGO_ENCODED_RUSTFLAGS
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
export CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS="$CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS"
export CARGO_TARGET_DIR="$TRABALHO/target"

# Saída limpa: o cargo-ndk não copia por cima de um arquivo mais novo.
rm -rf "$TRABALHO/jniLibs"
# Compila numa cópia fora do repositório: dentro de rust/, o Cargo obedeceria ao rust/.cargo/config.toml do Supertonic,
# que troca o crates.io pela pasta rust/vendor.
rm -rf "$TRABALHO/fonte"
mkdir -p "$TRABALHO/fonte"
cp -R "$RAIZ/rust/pokka/Cargo.toml" "$RAIZ/rust/pokka/Cargo.lock" "$RAIZ/rust/pokka/src" "$TRABALHO/fonte/"
rustup target add aarch64-linux-android x86_64-linux-android
cd "$TRABALHO/fonte"
cargo ndk -t arm64-v8a -t x86_64 -o "$TRABALHO/jniLibs" build --release --locked

for abi in "${ABIS[@]}"; do
  origem="$TRABALHO/jniLibs/$abi/libpokka_ffi.so"
  destino="$RAIZ/app/src/main/jniLibs/$abi"
  if [ ! -f "$origem" ]; then
    echo "Erro: $origem não foi gerada." >&2
    exit 1
  fi
  mkdir -p "$destino"
  cp "$origem" "$destino/libpokka_ffi.so"
  echo "libpokka_ffi.so copiada para $abi."
done
