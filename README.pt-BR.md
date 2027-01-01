<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" width="96" alt="LylyReader">
</p>

<h1 align="center">LylyReader</h1>

<p align="center">
  Transforme livros, documentos e artigos da web em audiobooks, ou ouça enquanto lê — direto no Android, mesmo offline.
</p>

<p align="center">
  <a href="https://github.com/JonJonesBR/LylyReader/releases/latest">
    <img src="https://img.shields.io/github/v/release/JonJonesBR/LylyReader?label=vers%C3%A3o%20atual&style=flat-square" alt="Versão atual">
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.2">
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/Licen%C3%A7a-GPL--3.0--or--later-blue?style=flat-square" alt="Licença: GPL-3.0-or-later">
  </a>
</p>

<p align="center">
  <a href="README.md">English</a> · <strong>Português (BR)</strong> · <a href="README.es.md">Español</a>
</p>

---

https://github.com/user-attachments/assets/2261676a-d6da-43f6-a32f-4e644a4c16f0

## Destaques

- **10 formatos de livro + artigos da web** — Abra `EPUB`, `PDF`, `TXT`, `MD`, `DOC`, `DOCX`, `MOBI`, `AZW3`, `FB2` e `HTML`, cole ou compartilhe links de artigos da web, ou busque livros gratuitos de domínio público direto no app.
- **Vozes neurais offline** — Ampla variedade de motores locais baixados sob demanda: **Phonon 40M** (multilíngue e dedicado ao PT-BR), **Pokka** (Mini e 421M), **MOSS Nano PT-BR**, **ZONOS3-Mini**, **NeuTTS Mini 1**, **Supertonic 2 e 3**, **Pocket TTS 3.3**, **Paradee-8M**, **Tiny-Voca PT-BR**, **KittenTTS 2**, **Piper** e **Android TTS** do aparelho.
- **Clonagem de voz no aparelho** — Clone uma voz localmente a partir de uma gravação curta com **Pocket TTS 3.3** (com assistente guiado para o Hugging Face), **MOSS Nano PT-BR** ou **NeuTTS Mini 1**, ou importe estilos personalizados do **Supertonic 3** (JSON).
- **Vozes online opcionais** — **Edge TTS** gratuito sem chave, além de **Gemini TTS**, **ElevenLabs**, **Azure Speech** (com contador mensal local de cota) e servidores **compatíveis com OpenAI** (OpenAI, Kokoro-FastAPI, Speaches ou qualquer servidor local/LAN `/v1/audio/speech`) com sua própria chave ou endereço.
- **Leitura guiada e leitor completo** — Acompanhe a leitura com destaque por frase ou palavra, alterne entre modo paginado e rolagem contínua, personalize fontes (incluindo **OpenDyslexic**) e cores (HEX + opacidade + aviso de contraste), antecipe a síntese dos próximos capítulos e alterne entre leitura guiada e audiobook mantendo a posição.
- **Pronúncia, frases ignoradas e elenco de personagens** — Ensine a pronúncia de palavras (por livro ou globalmente) com sugestões por IA, ignore cabeçalhos e frases repetidas, e dê uma voz diferente a cada personagem com IA — funcionando na leitura guiada e na geração de audiobooks.
- **Conversão completa e player de audiobooks** — Ouça uma prévia do 1º capítulo antes de converter, escolha intervalo de capítulos, salve perfis de voz e áudio, converta vários livros em fila em segundo plano, exporte em **MP3**, **TXT** ou **vídeo MP4** e ouça com equalizador, velocidade, tom, temporizador de sono, controles no Bluetooth/Android Auto e widget na tela inicial.
- **Código aberto, privado e sem anúncios** — Sem conta, sem anúncios, sem rastreamento e com interface em português, inglês e espanhol.

---

## Funcionalidades

### Biblioteca, importação e catálogos
- **10 formatos**: `EPUB`, `PDF`, `TXT`, `MD`, `DOC`, `DOCX`, `MOBI`, `AZW3`, `FB2` e `HTML`.
- **Importação de qualquer lugar**: Selecione um ou vários arquivos de uma vez (com resumo de eventuais arquivos não importados), compartilhe arquivos, textos ou **links de artigos da web** de outros apps, ou cole o link direto na Biblioteca.
- **Catálogos gratuitos embutidos**: Busque e baixe obras de domínio público no **Project Gutenberg**, **Internet Archive**, **Wikisource** e **Open Library** (inclusive vários livros em lote).
- **Abas e coleções**: Filtre por **Todos**, **Lendo**, **Com áudio**, **Lidos**, **Favoritos** e **Histórico**, ou crie **Coleções** personalizadas que aparecem como abas próprias.
- **Capas tipográficas e metadados**: Capas geradas automaticamente quando o livro não tem imagem, edição de metadados, barra de progresso, busca e ordenação.

### Leitor e leitura guiada
- **Toque para ouvir**: Toque em qualquer parágrafo para iniciar a leitura guiada com destaque ao vivo; pressione e segure **Parágrafo anterior** para repetir a frase atual.
- **Modos de leitura e foco**: Alterne entre **modo paginado** e **rolagem vertical contínua**, oculte as barras em tela cheia com uma barra compacta de leitura guiada ou abra o modo **"Só ler"** sem vozes.
- **Antecipação de capítulos e troca sem perder o ponto**: Prepare capítulos seguintes antes de chegar neles e alterne entre leitura guiada e audiobook mantendo sua posição exata.
- **Aparência e acessibilidade**: Temas Claro, Escuro, Papel e **OLED** (preto puro), cores personalizadas de leitura (HEX + opacidade por camada com verificação de contraste), ajuste de tamanho, espaçamento, margens, alinhamento e fontes **Padrão**, **Literata** ou **OpenDyslexic**.
- **Marcadores, destaques e ferramentas**: Salve marcadores e destaques coloridos, exporte suas anotações, **compartilhe trechos como cartão**, consulte palavras no dicionário, busque no livro com lista de trechos e use o **temporizador de sono**, que guarda onde foi ativado para você voltar ao ponto em que dormiu.

### Pronúncia, frases ignoradas e personagens
- **Dicionário de pronúncia**: Selecione uma palavra (ou abra a lista de palavras do parágrafo) para ensinar como lê-la — valendo **só neste livro** ou em **todos os livros** — com opção de **sugerir nomes e termos com IA**.
- **Frases ignoradas (lista negra)**: Pule cabeçalhos, rodapés ou marcações repetidas automaticamente durante a leitura e a conversão.
- **Vozes dos personagens**: Identifique quem fala cada diálogo com IA, escolha voz (além de velocidade, tom e agudos por personagem), ouça uma prévia de até 3 falas, alterne entre narrador único e elenco sem apagar a configuração e exporte/importe o elenco em JSON. Funciona na leitura guiada e na conversão para audiobook.
- **Narração natural**: Três ritmos de pausa (*Calma*, *Natural*, *Fluida*), níveis de qualidade (*Rápida*, *Equilibrada*, *Alta*) e ajustes finos (tom, suavização de agudos, expressividade, velocidade).

### Audiobooks, fila e exportação
- **Prévia e controle antes de converter**: Gere uma **prévia do 1º capítulo** (e retome a conversão a partir dela), selecione um **intervalo de capítulos**, confira como as trocas de pronúncia vão soar no texto e salve **perfis de voz e áudio** reutilizáveis.
- **Fila de conversão em segundo plano**: Adicione vários livros à fila persistente (Room + WorkManager), arraste para reordenar, converta um por um com notificação de progresso ou toque em **Ler todos** para ouvir a fila em leitura guiada.
- **Player completo de audiobooks**: Controles de velocidade e tom, **equalizador**, retrocesso automático após pausas, temporizador de sono com redução gradual, navegação por capítulos, controles na tela de bloqueio / Bluetooth / relógios / **Android Auto**, ordenação e importação de arquivos de áudio externos.
- **Exportação flexível**: Exporte audiobooks em **MP3**, o texto do livro em **TXT** ou um **vídeo MP4** por capítulo pronto para publicação.

### Vozes, clonagem e personalização
- **Seletor de vozes organizado**: Separado em *Favoritas*, *Suas vozes*, *Recomendadas*, *Neste aparelho*, *Mais motores* e *Online*, com prévias de áudio, **etiquetas de ritmo medidas no aparelho** e o **Comparador de vozes** para ouvir várias vozes lendo o mesmo trecho do seu livro na mesma velocidade.
- **Voz por livro e troca ao vivo**: Defina uma voz diferente para cada livro e troque de voz durante a leitura guiada sem interromper a reprodução.
- **Central de downloads**: Baixe, filtre por idioma, verifique e remova pacotes de voz offline em um só lugar.
- **Paletas de cores do app**: Personalize as cores da própria interface do app, além dos temas Claro, Escuro e Papel.

### Estatísticas, atalhos e backup
- **Estatísticas de leitura e escuta**: Acompanhe minutos lidos e ouvidos, livros concluídos, sequência de dias e gráfico dos últimos 7 dias; defina uma **meta diária**; compartilhe em texto ou cartão de imagem; ou pause o registro quando quiser.
- **Widget na tela inicial e atalhos no ícone**: Controle a reprodução direto da tela inicial e pressione e segure o ícone do app para ir direto a *Continuar leitura*, *Audiobooks* ou *Buscar*.
- **Backup e restauração**: Exporte biblioteca, progresso, destaques, pronúncias, elenco e ajustes em um arquivo ZIP e restaure mesclando os dados.
- **Aprendizado prático**: Tela **Aprender o app** com lições interativas usando um livro de exemplo, além de um tutorial completo por tópicos acessível em cada tela.

---

## Vozes

### Online (precisam de internet)
- **Edge TTS** (gratuito, sem chave):
  - **pt-BR**: Francisca, Antonio
  - **pt-PT**: Raquel
  - **en-US / en-AU**: Ava, Andrew, Emma, Brian, William
  - **fr-FR**: Yvette, Yves
  - **de-DE**: Tanja, Christoph
  - **it-IT**: Diego
  - **ko-KR**: Hyunsu
- **Gemini TTS** (sua chave do Google AI Studio): 29 vozes, multilíngue.
- **ElevenLabs** (sua chave de API): 10 vozes multilíngues prontas.
- **Azure Speech** (sua chave e região): 20 vozes Neurais em português (BR/PT), inglês e espanhol, com contador mensal local para acompanhar a cota gratuita de 500 mil caracteres.
- **Compatível com OpenAI** (sua URL e chave opcional): Predefinições para **OpenAI**, **Kokoro-FastAPI** e **Speaches**, ou qualquer servidor `/v1/audio/speech` (inclusive na rede local/LAN), com teste de conexão, descoberta automática de vozes e instruções de estilo opcionais.

### Offline (baixadas sob demanda, sem internet depois do download)

| Motor | Pacotes e vozes | Idiomas | Download aprox. | Licença |
|---|---|---|---|---|
| **Phonon 40M** (Gradium) | Multilíngue (37 vozes) · PT-BR dedicado (12 vozes) | PT-BR, EN, ES | ~84 MB · ~78 MB | CC BY-NC 4.0 (modelos) / Apache-2.0 (vozes) |
| **Pokka** | Mini (23 vozes) · 421M (23 vozes) | PT-BR, EN, ES | ~157 MB · ~492 MB | Apache-2.0 |
| **MOSS Nano PT-BR** | 4 vozes (com clonagem de voz) · Iasmin | PT-BR | ~375 MB · ~330 MB | Apache-2.0 |
| **ZONOS3-Mini** (Zyphra) | 22 vozes (aparelhos compatíveis) | PT-BR, EN, ES | ~1,1 GB | Apache-2.0 |
| **NeuTTS Mini 1** (Neuphonic) | 12 vozes (8 PT-BR, 2 EN, 2 ES) + clonagem opcional | PT-BR, EN, ES | ~82 MB (+ ~49 MB codificador)* | NeuTTS Open License 1.1 |
| **Supertonic 2 e 3** (ONNX) | V2 (12 vozes) · V3 (12 vozes, 44,1 kHz, estilos JSON) · V1 EN | V2: 5 idiomas · V3: 31 idiomas | ~300 MB · ~400 MB · ~255 MB | MIT |
| **Pocket TTS 3.3** (Kyutai) | 1 preset por idioma + clonagem no aparelho | PT-BR, EN, ES | ~132 MB / idioma | CC BY 4.0 |
| **Paradee-8M** | PT-BR (Dora, Alex) · EN/ES (Heart, Isabella, Puck, Fable, Alex) | PT-BR, EN, ES | ~17 MB · ~9 MB | Apache-2.0 |
| **Tiny-Voca PT-BR** | Haple (Lívia, Henrique) · SemFence (Camila, Bruno) | PT-BR | ~21 MB cada | Apache-2.0 / CC BY 4.0 |
| **KittenTTS 2** | Pico (4 vozes/idioma) · Nano (4–10 vozes/idioma) | PT-BR, EN-US, ES-ES | ~10 MB · ~19–23 MB | Apache-2.0 |
| **Piper** (Sherpa-ONNX) | PT-BR (Cadu, Dii, Edresson, Faber, Jeff, Miro, Razo, Helena), EN-US (Laura, Norman), ES-MX (Claude) | PT-BR, EN-US, ES-MX | ~67–90 MB / voz | MIT / CC BY-NC-SA 4.0 |
| **Android TTS** | Qualquer voz instalada no aparelho (Google, Samsung, MultiTTS etc.) | Idiomas do aparelho | Gerenciado pelo Android | Termos do provedor |

*\*O NeuTTS Mini 1 baixa o modelo usando seu próprio token do Hugging Face (após aceitar a licença no Hugging Face) ou por importação local.*

---

## Segurança e privacidade

- Chaves de API e tokens (Gemini, ElevenLabs, Azure Speech, OpenRouter, Compatível com OpenAI, Hugging Face) ficam em **EncryptedSharedPreferences** com respaldo do Android Keystore — nunca incluídos em backups ou logs.
- Serviços online só são acessados quando você escolhe explicitamente uma voz online, sugestão com IA, busca em catálogos ou download de modelos. As vozes offline rodam 100% no aparelho.
- Pacotes de voz baixados têm integridade verificada por SHA-256.
- Servidores compatíveis com OpenAI em rede local/LAN são aceitos para uso auto-hospedado; todas as conexões em nuvem usam HTTPS.
- Livros, destaques, pronúncias, elenco e estatísticas ficam apenas no seu aparelho. Sem telemetria, sem rastreamento, sem anúncios.

---

## Arquitetura

- **MVVM + camadas limpas**: `domain/` (regras de negócio e casos de uso puros), `data/` (repositórios, banco Room, preferências criptografadas, backup ZIP), `tts/` (roteador unificado de TTS e processos isolados para motores locais), `parser/` (10 leitores de formato + extrator de artigos da web), `player/` (serviço de reprodução MediaSession, equalizador, widget), `service/` (fila de conversão WorkManager) e `ui/` (Activities, ViewModels, diálogos e controladores).
- **Isolamento de processos para motores neurais**: Motores offline pesados rodam em processos Android dedicados para liberar memória de forma limpa ao trocar de motor ou encerrar a leitura.

### Tecnologias
- **Kotlin 2.2** · **Android SDK** (minSdk 26 / targetSdk 35) · **Material 3** · **Coroutines** · **ViewModel / LiveData** · **Room** · **WorkManager** · **Media3 / MediaSession**
- **Motores locais de TTS**: **ONNX Runtime**, **Sherpa-ONNX**, **llama.cpp / ggml**, **espeak-ng** + **dizione-ptbr**, runtimes nativos Rust/C (Pokka, ZONOS3-Mini, NeuTTS) e Android `TextToSpeech`
- **Áudio e exportação**: **Android MediaCodec / MediaMuxer** (exportação AAC/M4A e vídeo MP4), **LAME MP3**
- **Leitura de documentos**: **PDFBox-Android**, **Jsoup**, **Apache POI / OOXML** e parsers próprios de EPUB/MOBI/AZW3/FB2/MD

---

## Instalação e versões

- Baixe o APK mais recente em [GitHub Releases](https://github.com/JonJonesBR/LylyReader/releases/latest).
- Requer **Android 8.0 (API 26) ou superior**.
- O verificador embutido avisa quando há uma nova versão estável disponível.

---

## Créditos

O LylyReader se apoia em projetos, modelos e conjuntos de dados abertos da comunidade (textos completos das licenças e avisos em [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)):

- **Phonon 40M** — Gradium (`gradium/phonon-voices` e modelos Phonon)
- **Pokka** — Modelos Pokka TTS e runtime nativo
- **MOSS-TTS-Nano e MOSS-Audio-Tokenizer-Nano** — OpenMOSS-Team, além dos ajustes finos em PT-BR (`marcosremar2`)
- **ZONOS3-Mini** — Zyphra
- **NeuTTS Mini 1** — Neuphonic (com estilos de voz curados em PT-BR)
- **Supertonic 2 e 3** — Supertone Inc.
- **Pocket TTS 3.3** — Kyutai Labs
- **Paradee-8M** — Modelos Paradee TTS
- **Tiny-Voca PT-BR** — Modelos de voz Haple e SemFence em PT-BR
- **KittenTTS 2** — KittenML
- **Piper e Sherpa-ONNX** — Rhasspy / Piper Voices, k2-fsa / Sherpa-ONNX e autores comunitários de vozes PT-BR (Cadu, Dii, Edresson, Faber, Jeff, Miro, Razo, Helena)
- **espeak-ng e dizione-ptbr** — Fonemização G2P e português
- **ONNX Runtime**, **llama.cpp / ggml**, **PDFBox-Android**, **Jsoup**, **OpenDyslexic**, **Literata**, **Project Gutenberg**, **Internet Archive**, **Wikisource** e **Open Library**

---

## Licença

Licenciado sob a **GNU General Public License v3.0 ou posterior** — veja [LICENSE](LICENSE), [COPYING.EXCEPTION](COPYING.EXCEPTION) (exceção de vinculação para o runtime NeuTTS Mini 1) e [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

### Nome e logotipo

O nome **LylyReader** e o logotipo/ícone do aplicativo (`ic_launcher*`) não são licenciados para reutilização em distribuições de terceiros ou versões modificadas. Se você fizer fork ou redistribuir este projeto sob a GPL, use outro nome e outro ícone.
