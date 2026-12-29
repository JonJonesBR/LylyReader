#!/usr/bin/env bash
# Compila a libneutts.so (motor NeuTTS Mini 1, neuphonic/neutts) para arm64-v8a e x86_64 com
# telemetria desligada em tempo de compilação e copia a .so e os dados de normalização para o app.
# Usado pelos workflows antes do Gradle; os artefatos compilados não são versionados.
#
# Precisa de NDK r28+ (ANDROID_NDK / ANDROID_NDK_LATEST_HOME / ANDROID_NDK_HOME), ANDROID_HOME com
# uma plataforma instalada, javac, cmake, make, curl, unzip, zip e python3.
# Diretório de trabalho: variável NEUTTS_WORKDIR (padrão ${RUNNER_TEMP:-/tmp}/neutts).
set -euo pipefail

REPO_URL="https://github.com/neuphonic/neutts.git"
# Commit exato do repositório oficial neuphonic/neutts: o build só segue se o HEAD conferir.
COMMIT="dfd1c3c88297c190f69ca6b7f7b3431373a211fa"
ABIS=(arm64-v8a x86_64)

RAIZ="$(cd "$(dirname "$0")/../.." && pwd)"
TRABALHO="${NEUTTS_WORKDIR:-${RUNNER_TEMP:-/tmp}/neutts}"
SAIDA="$TRABALHO/dist-android"

NDK="${ANDROID_NDK:-${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}}"
if [ -z "$NDK" ] || [ ! -f "$NDK/source.properties" ]; then
  echo "Erro: NDK não encontrado (defina ANDROID_NDK ou ANDROID_NDK_LATEST_HOME com NDK r28+)." >&2
  exit 1
fi

NDK_MAJOR="$(sed -n 's/^Pkg.Revision *= *\([0-9]*\).*/\1/p' "$NDK/source.properties")"
if [ -z "$NDK_MAJOR" ] || [ "$NDK_MAJOR" -lt 28 ]; then
  echo "Erro: NDK r${NDK_MAJOR:-?} encontrado; NeuTTS exige NDK r28+ para alinhamento de 16 KB." >&2
  exit 1
fi

# Clone limpo a cada execução, fixado no commit auditado.
if [ -n "$TRABALHO" ] && [ "$TRABALHO" != "/" ]; then
  rm -rf "$TRABALHO"
fi
mkdir -p "$TRABALHO"
git -C "$TRABALHO" init -q
git -C "$TRABALHO" remote add origin "$REPO_URL"
git -C "$TRABALHO" fetch --depth 1 origin "$COMMIT"
git -C "$TRABALHO" checkout -q FETCH_HEAD

HEAD_ATUAL="$(git -C "$TRABALHO" rev-parse HEAD)"
if [ "$HEAD_ATUAL" != "$COMMIT" ]; then
  echo "Erro: HEAD obtido é $HEAD_ATUAL, esperado $COMMIT." >&2
  exit 1
fi

# Telemetria desligada em tempo de compilação e KleidiAI desligado para economizar ~47 MB de RAM.
export ANDROID_NDK="$NDK"
export NEUTTS_KLEIDIAI=OFF
export NEUTTS_OFFICIAL_BUILD=OFF
export NEUTTS_TELEMETRY_DEFAULT=-1
export NEUTTS_TELEMETRY_URL=""

bash "$TRABALHO/runtime/scripts/build_android.sh" --abi arm64-v8a,x86_64 --out "$SAIDA"

# Copia só libneutts.so (nunca libneutts_telemetry.so nem neutts.aar).
for abi in "${ABIS[@]}"; do
  origem="$SAIDA/libs/$abi/libneutts.so"
  destino="$RAIZ/app/src/main/jniLibs/$abi"
  if [ ! -f "$origem" ]; then
    echo "Erro: $origem não foi gerada." >&2
    exit 1
  fi
  mkdir -p "$destino"
  cp "$origem" "$destino/libneutts.so"
  echo "libneutts.so copiada para $abi."
done

# Copia os dados do front-end de texto (normalização em pt/en/es), removendo dicionários não usados (zh/ja).
dados_origem="$SAIDA/neutts-data"
dados_destino="$RAIZ/app/src/main/assets/neutts-data"
if [ ! -d "$dados_origem" ]; then
  echo "Erro: $dados_origem não foi gerada." >&2
  exit 1
fi
rm -rf "$dados_destino"
mkdir -p "$dados_destino"
cp -R "$dados_origem"/. "$dados_destino/"
rm -rf "$dados_destino/chinese" "$dados_destino/japanese"
echo "neutts-data copiada para app/src/main/assets/neutts-data."
