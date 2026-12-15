# Contribuindo com o LylyReader

Obrigado pelo interesse! Este projeto é mantido pela comunidade; correções, melhorias, traduções e relatos de bugs são bem-vindos.

## Antes de começar
- Procure nas [issues](../../issues) se o assunto já existe. Para mudanças grandes, abra uma issue antes para alinharmos a ideia.
- **Nunca** inclua chaves de API, senhas, keystores ou dados pessoais em commits, issues ou capturas de tela.
- **Conteúdo:** o app só deve oferecer fontes legais de livros (domínio público ou licenças livres). Não serão aceitas fontes que distribuam obras protegidas sem autorização, nem formas de contornar proteções.

## Preparando o ambiente
Requisitos: Android Studio (ou apenas JDK 17), Android SDK 36 e Python 3.11 (usado pelo Chaquopy no build).
O AAR do sherpa-onnx não fica no repositório: baixe `sherpa-onnx-static-link-onnxruntime-1.13.7.aar` da [release v1.13.7](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.13.7) e coloque em `app/libs/` (os workflows do CI fazem isso sozinhos, conferindo o SHA-256).

Duas bibliotecas nativas também ficam fora do Git e vão para `app/src/main/jniLibs/<abi>/`:
- `libonnxruntime_supertonic.so`, o ONNX Runtime 1.26 do motor Supertonic. O `scripts/fetch-onnxruntime.sh` (ou `.ps1` no Windows) baixa o AAR `onnxruntime-android` 1.26.0 do Maven Central, confere o SHA-256 e copia a biblioteca.
- `libptts_ffi.so`, do motor Phonon. O `scripts/ci/build-phonon-ffi.sh` compila o [xn-ptts](https://github.com/gradium-ai/xn-ptts) na tag v0.8.2 (commit `523370051ad9`) e precisa de Rust, `cargo-ndk` e `ANDROID_NDK_HOME`. Sem ela o app compila, mas as vozes Phonon não funcionam.

```bash
git clone https://github.com/JonJonesBR/LylyReader.git
cd LylyReader
./scripts/fetch-onnxruntime.sh        # Windows: .\scripts\fetch-onnxruntime.ps1
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Dica: não rode o Gradle dentro de uma pasta sincronizada (Google Drive, OneDrive etc.); o build gera milhares de arquivos pequenos e fica lento.

## Enviando uma mudança
1. Faça um fork e crie um branch a partir de `main`.
2. Mantenha o PR pequeno e focado em um assunto.
3. Garanta que `./gradlew :app:testDebugUnitTest` passa. Inclua testes para regras de negócio novas (há muitos exemplos em `app/src/test`).
4. Textos visíveis ao usuário vão em `res/values*/strings.xml` **nos três idiomas** (inglês, português e espanhol).
5. Respeite o estilo do código ao redor; `detekt` roda no CI e barra achados novos (rode `./gradlew :app:detekt`; não regenere o `detekt-baseline.xml`).
6. Descreva no PR o que mudou e como você testou. Se mexeu na interface, anexe capturas.

## Áreas sensíveis
Mudanças em `app/build.gradle.kts` (empacotamento, Chaquopy), no schema do banco (`app/schemas`) e nos processos nativos de TTS exigem cuidado extra; explique bem o motivo no PR.

## Licença
Ao contribuir, você concorda que sua contribuição será licenciada sob a [GPL-3.0 ou posterior](LICENSE).
