#!/usr/bin/env bash
# Executa o subconjunto de compatibilidade API 26 no emulador iniciado pelo android-emulator-runner.
set -u

TEMPO_ADB_CURTO=30
TEMPO_LOGCAT=60

PADROES_INFRA=(
  "waiting for device"
  "device offline"
  "DeviceException"
  "ShellCommandUnresponsiveException"
  "Failed to install"
  "device not found"
  "Test run failed to complete"
)

falha_de_infra() {
  local padrao
  for padrao in "${PADROES_INFRA[@]}"; do
    if grep -qF "$padrao" compat-gradle.txt; then
      return 0
    fi
  done
  return 1
}

timeout "$TEMPO_ADB_CURTO" adb logcat -c || true

CLASSES="$(echo "${TESTES_COMPAT:?TESTES_COMPAT não definido}" | tr -d ' ')"
echo "Executando subconjunto API 26: ${CLASSES}"

./gradlew :app:connectedDebugAndroidTest --stacktrace \
  --init-script scripts/ci/reusar-apks.gradle \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  "-Pandroid.testInstrumentationRunnerArguments.class=${CLASSES}" 2>&1 | tee compat-gradle.txt
STATUS=${PIPESTATUS[0]}

timeout "$TEMPO_LOGCAT" adb logcat -d > logcat-compat.txt || true

if [ "$STATUS" -ne 0 ]; then
  if [ "${COMPAT_SEM_RETRY:-0}" != "1" ] \
    && [ "$(timeout "$TEMPO_ADB_CURTO" adb get-state 2>/dev/null || true)" != "device" ] \
    && falha_de_infra; then
    echo "Falha de infraestrutura do emulador API 26."
    exit 1
  fi
  echo falhou > compat-resultado.txt
fi
exit 0
