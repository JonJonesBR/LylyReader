#!/usr/bin/env bash
# Baixa a biblioteca nativa do ONNX Runtime usada pelo Supertonic e a copia para jniLibs.
# O CI faz o mesmo (.github/workflows/release.yml); rode isto uma vez antes do primeiro build local.
set -euo pipefail
VERSION="${ORT_SUPERTONIC_VERSION:-1.26.0}"
# SHA-256 do AAR 1.26.0, o mesmo que os workflows conferem (ORT_SUPERTONIC_SHA256).
SHA256="${ORT_SUPERTONIC_SHA256:-09c0780ae8d734ef2774bdf498b624729a855e6f9a8e488a0e7398a4e7396032}"
cd "$(dirname "$0")/.."
mkdir -p .ortdl
aar="com/microsoft/onnxruntime/onnxruntime-android/${VERSION}/onnxruntime-android-${VERSION}.aar"
baixar() {
  curl -fsSL --connect-timeout 15 --max-time 180 --retry "$2" --retry-max-time 300 \
    -o .ortdl/ort.aar "$1/$aar"
}
# O Maven Central às vezes limita o IP dos runners compartilhados (HTTP 429).
if ! baixar https://repo1.maven.org/maven2 1; then
  echo "Falha no Maven Central. Tentando o espelho do Google." >&2
  baixar https://maven-central.storage-download.googleapis.com/maven2 4
  # Os downloads seguintes do Gradle podem sofrer o mesmo limite de IP.
  if [[ -n "${GITHUB_ENV:-}" ]]; then
    echo "LYLY_ESPELHO_MAVEN=true" >> "$GITHUB_ENV"
  fi
fi
if command -v sha256sum >/dev/null 2>&1; then
  echo "${SHA256}  .ortdl/ort.aar" | sha256sum -c - >/dev/null
else
  [ "$(shasum -a 256 .ortdl/ort.aar | cut -d' ' -f1)" = "$SHA256" ]
fi || { echo "Erro: o AAR baixado não confere com o SHA-256 esperado." >&2; exit 1; }
(cd .ortdl && rm -rf x && unzip -q ort.aar -d x)
for abi in arm64-v8a x86_64; do
  mkdir -p "app/src/main/jniLibs/$abi"
  cp ".ortdl/x/jni/$abi/libonnxruntime.so" "app/src/main/jniLibs/$abi/libonnxruntime_supertonic.so"
done
echo "libonnxruntime_supertonic.so copiada (arm64-v8a, x86_64)."
