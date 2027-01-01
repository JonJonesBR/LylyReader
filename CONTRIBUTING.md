# Contribuindo com o LylyReader

Obrigado pelo interesse! Este projeto é mantido pela comunidade; correções, melhorias, traduções e relatos de bugs são bem-vindos.

## Antes de começar
- Procure nas [issues](../../issues) se o assunto já existe. Para mudanças grandes, abra uma issue antes para alinharmos a ideia.
- **Nunca** inclua chaves de API, senhas, keystores ou dados pessoais em commits, issues ou capturas de tela.
- **Conteúdo:** o app só deve oferecer fontes legais de livros (domínio público ou licenças livres). Não serão aceitas fontes que distribuam obras protegidas sem autorização, nem formas de contornar proteções.

## Preparando o ambiente
Requisitos: Android Studio (ou apenas JDK 17), Android SDK 36 e Python 3.11 (usado pelo Chaquopy no build).
O AAR do sherpa-onnx não fica no repositório: baixe `sherpa-onnx-static-link-onnxruntime-1.13.7.aar` da [release v1.13.7](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.13.7) e coloque em `app/libs/` (os workflows do CI fazem isso sozinhos, conferindo o SHA-256).

Três bibliotecas nativas também ficam fora do Git e vão para `app/src/main/jniLibs/<abi>/`:
- `libonnxruntime_supertonic.so`, o ONNX Runtime 1.26 do motor Supertonic. O `scripts/fetch-onnxruntime.sh` (ou `.ps1` no Windows) baixa o AAR `onnxruntime-android` 1.26.0 do Maven Central, confere o SHA-256 e copia a biblioteca.
- `libptts_ffi.so`, do motor Phonon. O `scripts/ci/build-phonon-ffi.sh` compila o [xn-ptts](https://github.com/gradium-ai/xn-ptts) na tag v0.8.2 (commit `523370051ad9`) e precisa de Rust, `cargo-ndk` e `ANDROID_NDK_HOME`. Sem ela o app compila, mas as vozes Phonon não funcionam.
- `libpokka_ffi.so`, do motor Pokka. O `scripts/ci/build-pokka-ffi.sh` compila a pasta `rust/pokka`, com os mesmos requisitos da anterior. Sem ela o app compila, mas as vozes Pokka não funcionam.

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
6. O lint também roda no CI e barra erros (avisos não barram). Rode `./gradlew :app:lintDebug` antes de abrir o PR; um campo ou atributo de API mais nova que o mínimo (Android 8) precisa de checagem de versão.
7. Descreva no PR o que mudou e como você testou. Se mexeu na interface, anexe capturas.

## O que o CI confere por você
Os testes abaixo rodam no **Checks** (todo PR e todo push na `main`) e no **UI Tests** (emulador, todo PR que mexe no app; a suíte roda dividida em 4 emuladores em paralelo). Eles cobrem o roteiro de teste manual; se a sua mudança tocar nestas partes, rode e ajuste o teste junto.

- Download do Supertonic com rede simulada (tamanho e SHA-256, arquivo corrompido, retomada): `tts/SupertonicDownloadTest`.
- IA: resposta válida, chave recusada e cancelar no meio da espera: `domain/AiClientRedeTest`.
- Edge TTS com respostas simuladas: `app/src/test/python/test_edge_*.py`.
- Importar livro (txt e epub) e o `.zip` de backup: `data/BibliotecaImportacaoTest` e `domain/BackupZipIdaEVoltaTest`.
- Lista de vozes sem o bundle Kokoro antigo: `VozesSemKokoroLegadoTest`.
- Voz Helena (Piper offline) com a lista de sons que o motor aceita: `tts/TokensVitsTest` e `test_piper_tar_extractor.py`.
- Ajustes gravados no disco: `data/AjustesSalvosTest`.
- Leitura guiada tocando, pausando e retomando, e a notificação: `GuiadaNoAparelhoTest` (emulador).

Continuam no aparelho: som real de cada voz, tocar com a tela desligada e os controles da notificação na tela de bloqueio.

## Áreas sensíveis
Mudanças em `app/build.gradle.kts` (empacotamento, Chaquopy), no schema do banco (`app/schemas`) e nos processos nativos de TTS exigem cuidado extra; explique bem o motivo no PR.

## Licença
Ao contribuir, você concorda que sua contribuição será licenciada sob a [GPL-3.0 ou posterior](LICENSE).
