# LylyReader

**Transforme qualquer livro em audiolivro, direto no seu celular Android.** O LylyReader importa arquivos EPUB, PDF, TXT, DOCX, MOBI e Markdown, lê em voz alta com vozes neurais (inclusive vozes totalmente offline) e guarda seus audiolivros e seu progresso de leitura numa só biblioteca.

Leia este README em [English](README.md) ou [Español](README.es.md).

<div align="center">

[![Baixar APK](https://img.shields.io/github/v/release/JonJonesBR/LylyReader?label=Baixar%20APK&style=for-the-badge&color=4F46E5)](https://github.com/JonJonesBR/LylyReader/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/JonJonesBR/LylyReader/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](app/src/main/java/com/jonjonesbr/audiobookgen)
[![Licença](https://img.shields.io/badge/Licen%C3%A7a-GPL--3.0--or--later-blue?style=for-the-badge)](LICENSE)

</div>

## Vídeos

Vídeos promocionais curtos, um em cada idioma:

<div align="center">

https://github.com/user-attachments/assets/f04b1f61-9b0e-4409-a057-1c1c3fb67679

</div>

## Destaques

- **Audiolivro de qualquer livro:** importe um arquivo ou busque livros gratuitos de domínio público (Projeto Gutenberg, Wikisource, Internet Archive) sem sair do app.
- **Vozes neurais, online e offline:** Edge, Gemini, ElevenLabs, Azure Speech e servidores compatíveis com OpenAI online/LAN; Supertonic (V2/V3), MOSS Nano PT-BR, Pocket TTS, Phonon, Pokka, ZONOS3-Mini, Paradee, Piper, Tiny-Voca, KittenTTS 2 e vozes do sistema Android offline, no próprio aparelho.
- **Leitura guiada:** o texto acompanha a narração frase a frase, continua tocando em segundo plano e retoma de onde você parou.
- **Fila de conversões:** converta vários livros seguidos; a fila continua mesmo com o app fechado.
- **Voz por livro e presets de elenco:** cada livro guarda a sua voz, velocidade e tom, você pode dar vozes e ajustes de timbre aos personagens e exportar/importar presets leves do elenco em JSON.
- **Grátis e privado:** sem conta, sem anúncios e sem rastreamento. Seus livros e chaves de API ficam no seu aparelho.

## Funcionalidades

### Importação e livros
- Importe EPUB, PDF, TXT, DOC, DOCX, MOBI e Markdown pelo compartilhamento ou pelo seletor de arquivos.
- Importe um artigo da web ou um livro por link (por exemplo uma notícia, Google Drive, Dropbox ou link direto de arquivo).
- Baixe em segundo plano todos os resultados de uma busca.
- Biblioteca com abas (Todos, Lendo, Com áudio, Baixados), busca, capas, atalhos "Continuar" e ordenação.
- Backup e restauração de marcadores, destaques, progresso, estatísticas e configurações em um único ZIP, com uma mesclagem que nunca apaga dados locais.

### Leitura
- Leitura guiada com controle de velocidade ao vivo, normalização do texto para uma pronúncia natural (abreviações, datas, moedas, unidades, siglas) e dicionário de pronúncia, que vale para todos os livros ou só para o livro que você está lendo.
- Narração em segundo plano, com indicador e uma notificação que leva de volta ao parágrafo exato.
- **Ler sem áudio:** abra qualquer livro como um e-book comum, sem voz nem player, mantendo capítulos, marcadores, destaques, busca e a posição de leitura.
- Sumário, marcadores, destaques com notas, consulta de palavras, busca no texto e progresso de leitura por capítulo.
- Temas: Claro, Escuro, Papel e preto puro, com fonte serifada opcional (Literata) e controle de margem.

### Audiolivros e conversão
- Converta um livro inteiro, um capítulo ou um trecho selecionado, com capa e marcas de capítulo.
- A tela **Conversões** mostra o que está sendo gerado, a fila e o resultado. Dá para pausar uma conversão e continuar depois, e as muito longas pausam sozinhas antes que o Android as interrompa.
- Se uma conversão falhar, o próximo livro da fila começa a ser convertido automaticamente.
- Livros com vozes de personagens usam essas vozes também nas conversões da fila e da biblioteca, não só na leitura guiada, e você pode exportar ou importar presets leves de elenco em JSON (referências de voz e ajustes de tom/agudos/velocidade, sem pesos de modelos).
- **Conferir como o texto será falado:** antes de converter, veja o que muda (números, abreviações, siglas e as suas pronúncias) para a voz escolhida.
- Cada livro mantém sua voz, velocidade e tom; dá para ouvir uma prévia da voz antes de uma conversão longa.
- As prévias de voz vêm dentro do app: amostras curtas das vozes Supertonic, Paradee e Piper tocam sem baixar o pacote da voz.
- Exporte o audiolivro em MP3, os capítulos em .txt ou o audiolivro como vídeo MP4 (dividido em partes para o YouTube). Quando o EPUB tem capa, o app a inclui no MP3.
- Reprodução com continuação de onde parou, temporizador com fade-out, retrocesso automático, reprodução em segundo plano e controles na notificação.
- Troca de capítulo pela notificação, controles Bluetooth, relógios e **Android Auto**.

### Vozes e configurações
- Seletor de vozes com filtros por idioma e categoria, download em segundo plano (com pausa e retomada) e rótulo curto de ritmo real medido (*tempo real*, *ritmo moderado*, *lento neste aparelho*) para motores locais após uso no aparelho.
- Interface e conteúdo em **português, inglês e espanhol**.
- Tema Claro, Escuro ou do sistema; velocidade da fala, pausas, bitrate e pasta de saída configuráveis.
- Visualizador de registros para diagnóstico.
- Clonagem de voz (Pocket TTS e MOSS Nano PT-BR): grave ou importe um trecho curto da sua própria voz no próprio aparelho. No Pocket TTS, um guia passo a passo ajuda a baixar o arquivo oficial gratuito da Kyutai com a sua conta do Hugging Face.

## Vozes

**Incluídas no app (offline, sem download):** 10 vozes Supertonic (F1–F5, M1–M5), que funcionam em vários idiomas, inclusive português.

**Online (precisam de internet):**

| Idioma | Vozes |
|---|---|
| Português (Brasil) | Thalita, Antonio, Francisca |
| Português (Portugal) | Raquel |
| Inglês (EUA, Austrália) | Ava, Andrew, Emma, Brian, William |
| Francês | Vivienne, Remy |
| Alemão | Seraphina, Florian |
| Italiano | Giuseppe |
| Coreano | Hyunsu |

As vozes online gratuitas vêm do Microsoft Edge TTS. Você também pode configurar sua própria chave de API (BYOK) ou servidor local:
- **Google Gemini** e **ElevenLabs** (BYOK).
- **Azure Speech** (BYOK): chave e região configuráveis, com vozes Neural selecionadas em PT-BR, PT-PT, EN e ES.
- **Compatível com OpenAI (`/v1/audio/speech`)**: funciona com a OpenAI (`gpt-4o-mini-tts`, com instruções de estilo opcionais) ou servidores auto-hospedados na rede local (como Kokoro-FastAPI ou Speaches) via HTTP/HTTPS na LAN.

**Pacotes offline para baixar e vozes do aparelho:**

| Motor | Idioma(s) | Observações |
|---|---|---|
| Supertonic (V2 / V3) | Multilíngue (V2: EN, PT, ES, FR, KO; V3: 31 idiomas) | Motor offline padrão; o V3 aceita importação de estilos JSON personalizados |
| MOSS Nano PT-BR | Português do Brasil | Motor nativo C++/NEON com 4 vozes nativas, pacote Iasmin e clonagem de voz local |
| Pocket TTS 3.3 | Português do Brasil, inglês, espanhol | Presets públicos fixos e clonagem de voz opcional no aparelho |
| Phonon | Português do Brasil, inglês, espanhol | Vozes neurais offline leves |
| Pokka | Português do Brasil, inglês, espanhol | 23 vozes naturais em dois tamanhos: Mini (157 MB) e 421M (492 MB) |
| ZONOS3-Mini | Português do Brasil, inglês, espanhol | 22 vozes de alta fidelidade (44,1 kHz); pede celular potente (ARMv8.2 e 6 GB de RAM) |
| Paradee-8M / Piper (Sherpa-ONNX) | Português do Brasil, inglês (EUA/Reino Unido), espanhol | Pacotes compactos Paradee-8M (~9–17 MB) e Sherpa-ONNX/Piper |
| Tiny-Voca e KittenTTS 2 | Português do Brasil (Tiny-Voca), inglês (KittenTTS 2 Pico/Nano) | Modelos ultraleves para síntese rápida em CPU |
| Piper | Português (Helena, Cadu, Edresson, Faber, Jeff, Dii, Miro), inglês (Norman, LJSpeech), espanhol (Claude) | A licença varia por voz; Dii e Miro são CC BY-NC-SA |
| Vozes do sistema Android | Conforme o motor instalado | Zero MB extras; usa motores já instalados no aparelho (Google TTS, Vocalizer etc.) |

Cada pacote offline mantém a sua própria licença. Confira o [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) antes de redistribuir um modelo.

## Segurança e privacidade

- Sem conta e sem análises de uso. Livros, progresso e estatísticas ficam no aparelho.
- As vozes offline leem tudo no próprio aparelho. Com uma voz online (Edge, Gemini, ElevenLabs, Azure Speech, compatível com OpenAI) ou um recurso de IA (Gemini, OpenRouter), o texto lido é enviado ao serviço ou servidor escolhido, sob a política de privacidade dele. HTTP sem TLS no motor compatível com OpenAI é restrito a endereços privados da rede local/localhost.
- Uma vez por dia, o app consulta a página de versões do projeto no GitHub para avisar quando há versão nova. Isso pode ser desligado em Ajustes › Sobre o LylyReader.
- Antes de instalar uma atualização, o app confere o tamanho e o SHA-256 do APK com os valores publicados no GitHub. Se o SHA-256 estiver ausente ou for diferente, a instalação é bloqueada.
- A clonagem de voz não pede login no app: você entra na sua conta só pelo navegador, e a amostra da sua voz fica no aparelho.
- As chaves de API (Gemini, ElevenLabs, Azure Speech, compatível com OpenAI, OpenRouter) ficam no armazenamento criptografado do aparelho e nunca são enviadas a este projeto.
- Chaves reais de API não são versionadas no repositório.
- O repositório tem um workflow de higiene no GitHub Actions que bloqueia padrões comuns de segredos vazados.
- Áudios gerados, livros importados, arquivos de cache, chaves de release e de assinatura local são ignorados pelo Git.

## Arquitetura

O app combina uma interface nativa em Kotlin com um motor em Python embutido:

- O Kotlin cuida da interface Android, do ciclo de vida, dos intents de arquivo, da reprodução, das notificações, da fila e das configurações.
- O Python roda dentro do APK via Chaquopy e cuida da leitura de arquivos, da normalização do texto, da orquestração de TTS, do cache de áudio e dos metadados.
- As vozes offline rodam em ONNX Runtime, Sherpa-ONNX, Piper e runtimes nativos em Rust/C++ (NEON) para Supertonic, Pocket TTS e MOSS Nano; o Pokka roda em um runtime nativo em Rust; o ZONOS3-Mini roda em um runtime nativo em C++ (ggml).

Pastas principais:

```text
app/src/main/java/com/jonjonesbr/audiobookgen/
  ui/       telas, diálogos e adaptadores
  domain/   casos de uso e regras de negócio
  service/  conversão, reprodução e downloads em segundo plano
  tts/      motores de voz offline e gerenciadores de modelos
  data/     armazenamento local e repositórios
app/src/main/python/   leitura, normalização e pipeline de TTS
```

## Stack técnica

- Kotlin, Android Views, ViewBinding e Material Components
- WorkManager, serviços em primeiro plano e controles de mídia na notificação
- Chaquopy com Python 3.11 (`edge-tts`, `aiohttp`, `mutagen`, `pypdf`, `python-docx`, `ebooklib`, `beautifulsoup4`, `Pillow`, `numpy`)
- ONNX Runtime e Sherpa-ONNX para as vozes offline
- Gradle Kotlin DSL

## Requisitos

- Android Studio com JDK 17
- Android SDK 36
- Android 8.0 ou mais novo no aparelho
- Internet para os motores de voz online
- Opcional: uma chave de API do Google AI Studio para o Gemini TTS

## Execução local

```bash
git clone https://github.com/JonJonesBR/LylyReader.git
cd LylyReader
./scripts/fetch-onnxruntime.sh
./gradlew :app:assembleDebug
```

No Windows, rode `powershell -File scripts/fetch-onnxruntime.ps1` no lugar do primeiro script.

Para instalar o APK de depuração num aparelho conectado:

```bash
./gradlew :app:installDebug
```

## Download

O APK mais recente está na [página de Releases](https://github.com/JonJonesBR/LylyReader/releases/latest). A partir da 1.8.63 é uma **compilação de produção** (otimizada, sem depuração) que mantém o id `com.jonjonesbr.audiobookgen.debug` e a mesma chave das versões anteriores, então instala por cima delas; não é assinada com chave de loja. A partir da 1.8.30, todo APK é assinado com a mesma chave, então uma versão nova instala por cima da anterior e mantém seus dados. Da 1.8.29 ou anterior para a 1.8.30 é a última vez que precisa desinstalar antes (faça um backup antes, pois desinstalar apaga os dados do app).

## Roadmap

- Testes automatizados para a extração de documentos e casos de arquivos compartilhados.
- Testes instrumentados para as telas principais de importação e conversão.
- Exportação de vídeo de audiolivros longos mais rápida em aparelhos simples.
- Mais idiomas na interface.

Ideias e relatos de bugs são bem-vindos nas [Issues](../../issues).

## Contribuindo

Veja o [CONTRIBUTING.md](CONTRIBUTING.md). Relatos de segurança passam pelo [SECURITY.md](SECURITY.md).

## Créditos

O LylyReader se apoia no trabalho de muitos projetos e comunidades de código aberto:

- **Supertone – Supertonic** (vozes neurais offline): https://github.com/supertone-inc/supertonic
- **Kyutai Labs – Pocket TTS** (vozes offline, CC BY 4.0) e o runtime **PocketTTS.cpp** de VolgaGerm (MIT): https://github.com/kyutai-labs/pocket-tts · https://github.com/VolgaGerm/PocketTTS.cpp
- **Kokoro** e **sherpa-onnx** da k2-fsa (Apache-2.0): https://github.com/k2-fsa/sherpa-onnx
- **ONNX Runtime** da Microsoft (MIT): https://github.com/microsoft/onnxruntime
- **Vozes Piper** dos projetos rhasspy e da comunidade (cada voz tem sua própria licença): https://github.com/rhasspy/piper
- **Chaquopy** – Python no Android (MIT): https://chaquo.com/chaquopy/
- **Vozes online da Microsoft Edge** (via o cliente não oficial `edge-tts`, LGPL-3.0): https://github.com/rany2/edge-tts
- **Fonte Literata** do The Literata Project (SIL OFL 1.1): https://github.com/googlefonts/literata
- **Fonte OpenDyslexic** de Abbie Gonzalez (SIL OFL 1.1): https://github.com/antijingoist/opendyslexic
- **Projeto Gutenberg**, **Wikisource** e **Internet Archive**, as fontes de domínio público da busca de livros.
- Pacotes Python: `aiohttp`, `mutagen`, `Pillow`, `pypdf`, `python-docx`, `ebooklib`, `beautifulsoup4`, `numpy`, `olefile`, `mobi`, `httpx`.
- Bibliotecas Android do Google e do AndroidX (Apache-2.0), e a linguagem Kotlin da JetBrains (Apache-2.0).

Os detalhes completos de atribuição dos recursos e modelos incluídos estão em [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

## Licença

```
LylyReader — Copyright (C) 2026 JonJonesBR

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.
```

O LylyReader é software livre sob a [GNU GPL v3 ou posterior](LICENSE) com uma [permissão adicional (§7)](COPYING.EXCEPTION) para ligação com o runtime nativo do NeuTTS (`libneutts.so`, NeuTTS Open License 1.1): qualquer pessoa pode usá-lo, estudá-lo, modificá-lo e compartilhá-lo. Quem distribuir o app ou uma versão modificada precisa manter a mesma licença e publicar o código. As versões publicadas antes desta mudança continuam disponíveis sob MIT. Os modelos de voz e as bibliotecas de terceiros mantêm as próprias licenças (veja [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)).

### Nome e logo

A GPL cobre o código, não a identidade do app. O nome "LylyReader", o logo e o ícone do app pertencem ao projeto e não estão licenciados para versões modificadas. Se você publicar um fork ou uma versão modificada, use outro nome e outro ícone, e não a apresente como o LylyReader oficial. Dizer que ela é "baseada no LylyReader", com um link para este repositório, é bem-vindo. As versões oficiais são só as da [página de Releases](https://github.com/JonJonesBR/LylyReader/releases) deste repositório.
