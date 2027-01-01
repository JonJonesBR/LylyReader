# Licenças de terceiros

O código do LylyReader é GPL-3.0-or-later (ver `LICENSE`); este arquivo lista os componentes de terceiros do app.

Este arquivo lista assets/bibliotecas de terceiros embutidos no app que exigem
atribuição de licença, além do que já consta em `LICENSE` (licença do próprio projeto).

## Fonte Literata (`app/src/main/res/font/literata_regular.ttf`)

Copyright 2017 The Literata Project Authors (https://github.com/googlefonts/literata)

Licenciada sob a SIL Open Font License, Versão 1.1 (OFL-1.1). Texto completo da
licença: https://scripts.sil.org/OFL

Uso neste app: fonte serifada opcional para a tela de leitura (Configurações de
Aparência → Tipografia), como alternativa à fonte sans-serif padrão do sistema.

## Fonte OpenDyslexic (`app/src/main/res/font/opendyslexic_regular.otf`)

Copyright (c) 2019-07-29, Abbie Gonzalez (https://abbiecod.es), with Reserved Font Name OpenDyslexic. Copyright (c) 12/2012 - 2019

Licenciada sob a SIL Open Font License, Versão 1.1 (OFL-1.1). Texto completo da
licença: https://scripts.sil.org/OFL (cópia em `app/src/main/assets/licencas/OpenDyslexic-OFL.txt`).
Fonte do projeto: https://github.com/antijingoist/opendyslexic

Uso neste app: fonte opcional para leitores com dislexia, na tela de leitura
(Aparência → Tipografia). O arquivo é usado sem alterações, como a OFL exige para o
nome reservado.

## Pocket TTS 3.3 e runtime ONNX

Os pesos públicos do Pocket TTS sem clonagem, os tokenizers específicos por idioma
(também empacotados como ativos pequenos para corrigir pacotes antigos) e os presets
fixos distribuídos com os pacotes de idioma são licenciados sob CC BY 4.0. Os pacotes
do LylyReader contêm modelos ONNX quantizados, tokenizer e estados KV precomputados;
não incluem encoder de voz nem permitem clonagem. Atribuição e fontes: Kyutai Labs, Pocket TTS 3.3,
https://github.com/kyutai-labs/pocket-tts e
https://huggingface.co/kyutai/pocket-tts-without-voice-cloning.

O runtime C++ PocketTTS.cpp (VolgaGerm) é licenciado sob MIT:
https://github.com/VolgaGerm/PocketTTS.cpp. O LylyReader mantém alterações para
carregar estados KV públicos fixos sem encoder/clonagem. SentencePiece 0.2.1 é
licenciado sob Apache-2.0 (https://github.com/google/sentencepiece); dr_libs é
distribuído sob Unlicense (https://github.com/mackron/dr_libs). O processo Pocket
reutiliza a biblioteca ONNX Runtime já incluída para o Supertonic, licenciada sob
MIT (https://github.com/microsoft/onnxruntime).

Os pesos do modelo e os arquivos de voz são artefatos distintos do código do runtime;
cada pacote offline deve manter sua atribuição CC BY 4.0 junto dos metadados.

## Clonagem de voz (codificador Mimi)

A clonagem usa o codificador de voz (Mimi encoder) do Pocket TTS 3.3. O LylyReader **não distribui
os pesos** desse codificador: o app traz só a estrutura do modelo, sem pesos
(`app/src/main/assets/pocket/mimi_encoder_planta.onnx`, exportada do código do Pocket TTS,
https://github.com/kyutai-labs/pocket-tts), e o mapa de onde cada peso fica no arquivo oficial
(`mimi_encoder_mapa.json`). Os pesos vêm do arquivo oficial que a própria pessoa baixa de
https://huggingface.co/kyutai/pocket-tts com a conta dela, depois de aceitar as condições da Kyutai
(CC BY 4.0, com proibição de clonar voz sem consentimento explícito e legal). O app confere o hash do
arquivo, monta o codificador no aparelho e não usa login, senha nem token. Atribuição: Kyutai Labs,
Pocket TTS 3.3, CC BY 4.0.

## Supertonic (Supertone Inc.)

O diretório `rust/` deriva do código de exemplo do projeto Supertonic
(https://github.com/supertone-inc/supertonic), distribuído sob licença MIT. Os **pesos dos modelos**
(baixados em tempo de execução, não versionados aqui) e os **estilos de voz** em
`app/src/main/assets/supertonic/` vêm dos repositórios do modelo (`https://huggingface.co/Supertone/supertonic`,
`https://huggingface.co/Supertone/supertonic-2` e `https://huggingface.co/Supertone/supertonic-3`),
e seguem a licença própria deles (OpenRAIL-M), não a MIT do código.

## Prévias de voz (`app/src/main/assets/previas/`)

Os MP3 de prévia são frases curtas geradas pelas próprias vozes (`scripts/gerar_previas_offline.py`).
Cada prévia segue a licença da voz que a gerou, **não a GPL do app**:

- `kokoro-preview-pf-dora`, `kokoro-preview-pm-alex`, `kokoro-preview-en-af-heart`,
  `kokoro-preview-en-bf-isabella`, `kokoro-preview-en-am-puck`, `kokoro-preview-en-bm-fable` e
  `kokoro-preview-em-alex`: geradas pelo Paradee-8M (Apache-2.0, ver seção abaixo).
- `supertonic-preview-*`: Supertonic, OpenRAIL-M (ver seção acima).
- `piper-preview-piper-ptbr-cadu`, `-faber`, `-jeff`: Piper, dataset CC0.
- `piper-preview-piper-ptbr-edresson`: Piper, corpus CC BY 4.0.
- `piper-preview-piper-ptbr-razo`: Razo (Forjal, ajuste fino da Faber), MIT —
  https://huggingface.co/Lucasllfs/Razo-piper-voice.
- `piper-preview-piper-ptbr-helena`: Helena, MIT —
  https://huggingface.co/brunodbarros/piper-tts-pt_BR-helena-medium.
- `piper-preview-piper-enus-ljspeech-medium`, `-norman-medium`: Piper, datasets em domínio público.
- `piper-preview-piper-esmx-claude-high`: Piper, dataset Apache-2.0.
- `piper-preview-piper-ptbr-dii`, `-miro`: CC BY-NC-SA 4.0 (**uso não comercial**).
- `mms-preview-main-pt`: MMS-TTS (Meta), CC BY-NC 4.0 (**uso não comercial**).
- `zonos-preview-*`: ZONOS3-Mini (pesos Apache-2.0); as vozes criadas a partir do CML-TTS seguem a CC BY 4.0
  (ver a seção do ZONOS3-Mini).
- `pokka-preview-*`: Pokka (pesos Apache-2.0); as vozes seguem as licenças de suas fontes (ver a seção do Pokka).

Quem redistribuir o app ou estes arquivos para fins comerciais deve remover as prévias de uso não
comercial. As fontes e atribuições de cada voz estão em `PiperVitsModelManager.kt` e na seção abaixo.

## sherpa-onnx, ONNX Runtime e bibliotecas nativas

- `app/libs/sherpa-onnx-static-link-onnxruntime-*.aar`: sherpa-onnx (k2-fsa), Apache-2.0 —
  https://github.com/k2-fsa/sherpa-onnx.
- ONNX Runtime (Microsoft), MIT — https://github.com/microsoft/onnxruntime. A biblioteca nativa do
  Supertonic é baixada do Maven Central por `scripts/fetch-onnxruntime.*` e não é versionada.
- Chaquopy (Python no Android), MIT — https://chaquo.com/chaquopy/.

## Paradee e espeak-ng (vozes pt-BR, EN e ES)

- **espeak-ng 1.52.0**, GPL-3.0-or-later — https://github.com/espeak-ng/espeak-ng. Converte o texto em fonemas para o
  Paradee. O código-fonte é baixado pelo CMake no build (tag 1.52.0, SHA-256 fixo em `app/src/main/cpp/CMakeLists.txt`)
  e compilado sem alterações, junto com o `ucd-tools` que vem nele (GPL-3.0-or-later). Os dados de português, inglês e
  espanhol usados (`phontab`, `phonindex`, `phondata`, `intonations`, `pt_dict`, `en_dict`, `es_dict`, `lang/roa/pt-BR`,
  `lang/roa/es`, `lang/roa/es-419`, `lang/gmw/en`, `lang/gmw/en-US`, `lang/gmw/en-GB-x-rp`) estão em
  `app/src/main/assets/espeak-ng-paradee/`, copiados sem alteração da versão 1.52.0.
- Tabela de equivalência de fonemas do **misaki** (hexgrad), Apache-2.0 — https://github.com/hexgrad/misaki, reproduzida em
  `ParadeeTokens.kt`.
- O processo Paradee reutiliza a biblioteca ONNX Runtime já incluída para o Supertonic (MIT).

## dizione-ptbr (SemFence, Gustavo Toledo) — Apache-2.0

- Fonemizador pt-BR (regras e normalização de números, moedas, horas e datas), portado para Kotlin em
  `DizioneG2p.kt`, `DizioneNormalizacao.kt` e `DizionePtbr.kt`. Copyright 2026 SemFence (Gustavo Toledo),
  Apache-2.0 — https://github.com/SemFence/dizione-ptbr.
- Léxico `app/src/main/assets/dizione-ptbr/lexicon.tsv` e tabela `open_table.json`, derivados do dicionário MFA
  pt-BR v2.0.0a (Michael McAuliffe e Morgan Sonderegger, Montreal Forced Aligner), **CC BY 4.0**, com alterações.
  A licença do dicionário está em `app/src/main/assets/dizione-ptbr/LICENSE.mfa-dictionary.md`.
- O desenho segue o dizione de Muhammed Nazeem — https://github.com/n4ze3m/dizione.

## Modelos de voz baixados em tempo de execução (não incluídos no repositório)

Cada pacote mantém sua própria licença; confira antes de redistribuir:
- Paradee-8M pt-BR (Dora e Alex, destilado do Kokoro-82M) — Apache-2.0, de
  https://huggingface.co/eraldohug/Paradee-8M-PtBr; os dois ONNX int8 são espelhados sem modificação em
  https://huggingface.co/JonJonesBR/lylyreader-tts-models (pasta `paradee/ptbr`).
- Paradee-8M v1.3 (vozes em inglês Heart, Isabella, Puck e Fable, e em espanhol Alex; destilado do
  Kokoro-82M) — Apache-2.0, Copyright (c) Sahil Mahendrakar,
  https://huggingface.co/sahilmahendrakar/Paradee-8M-v1.3 (arquivo `onnx/paradee_int8.onnx` baixado no
  commit `b569f5efb789af5ba643a44af348427242ceb784`).
- Tiny-Voca PT-BR, voz **Haple** (feminina e masculina; modelo leve e rápido) — Apache-2.0, fonemas pelo
  espeak-ng; origem https://huggingface.co/Haple/tiny-voca-ptbr-kokoro (LICENSE e NOTICE copiados junto);
  ONNX espelhado sem modificação em https://huggingface.co/JonJonesBR/lylyreader-tts-models
  (pasta `tiny-voca/haple`).
- Tiny-Voca PT-BR, voz **SemFence** (feminina e masculina; modelo leve e rápido) — **CC BY 4.0**, crédito:
  SemFence, Gustavo Toledo; fonemas pelo dizione-ptbr (seção acima); ONNX espelhado em
  https://huggingface.co/JonJonesBR/lylyreader-tts-models (pasta `tiny-voca/semfence`).
- **KittenTTS 2 (Pico e Nano)** — Apache-2.0, KittenML, fonemas pelo `espeak-ng`; modelos e pacotes
  de vozes (`pt-BR`, `en-US`, `es-ES`) baixados diretamente de https://huggingface.co/KittenML/kitten-tts-2-pico
  e https://huggingface.co/KittenML/kitten-tts-2-nano.
- Piper (vozes de rhasspy/piper e comunidade) — a licença varia **por voz**; veja o cartão de cada voz. A Razo
  (MIT) e a Helena (MIT) foram convertidas para o formato sherpa-onnx pelo projeto e são baixadas de
  https://huggingface.co/JonJonesBR/lylyreader-tts-models.
- MMS-TTS (Meta) — CC BY-NC 4.0 (**uso não comercial**).
- Supertonic e Pocket TTS — ver seções acima.

## Dependências Python (empacotadas via Chaquopy)

- `edge-tts` 7.4.2 — LGPL-3.0
- `aiohttp` — Apache-2.0 AND MIT
- `httpx` 0.28.1 — BSD-3-Clause
- `mutagen` 1.48.1 — GPL-2.0-or-later
- `Pillow` — MIT-CMU
- `pypdf` 6.21.2 — BSD-3-Clause
- `python-docx` 1.2.0 — MIT
- `ebooklib` 0.20 — AGPL-3.0-or-later
- `beautifulsoup4` 4.15.0 — MIT
- `numpy` — BSD-3-Clause (e outras permissivas)
- `olefile` 0.47 — BSD
- `mobi` 0.4.1 — GPL-3.0-only

Por incluir componentes GPL-3.0 (`mobi`), GPL-2.0-or-later (`mutagen`) e AGPL-3.0-or-later (`ebooklib`), combinados conforme a seção 13 da GPL-3.0, o APK é distribuído sob a GPL-3.0 (ver `LICENSE`).

## Serviços online opcionais

Edge TTS usa um endpoint **não oficial** da Microsoft, sem garantia de continuidade e sujeito aos
termos do serviço. Gemini e ElevenLabs exigem chave de API do próprio usuário. O LylyReader não
oferece nem distribui obras protegidas por direitos autorais; o usuário é responsável pelo conteúdo
que importa.

## MOSS-TTS-Nano PT-BR

- [OpenMOSS](https://github.com/OpenMOSS/MOSS-TTS-Nano), Apache-2.0. O APK contém
  grafos ONNX adaptados para quantização dinâmica e os códigos das referências
  Ava e Adam do [modelo base](https://huggingface.co/OpenMOSS-Team/MOSS-TTS-Nano-100M-ONNX).
  A licença acompanha os arquivos em `assets/moss/LICENSE`.
- O aparelho baixa o [ajuste brasileiro de marcosremar2](https://huggingface.co/marcosremar2/moss-nano-ptbr-4voices)
  e o [codec da OpenMOSS](https://huggingface.co/OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX),
  ambos Apache-2.0. O app converte os pesos lineares de BF16 para INT8 localmente.
  O script `scripts/preparar_moss.py` reproduz os grafos e o mapa de pesos do APK.

## ZONOS3-Mini (Zyphra)

- Código: [ZONOS3-Mini](https://github.com/Zyphra/ZONOS3-Mini), MIT, commit
  `9d9dfaae33f8b8303f22966e7b047fb976f261b2`. O APK contém uma cópia parcial de `servers/ggml`
  (modelo de linguagem, tokenizador e guarda LACI) em `app/src/main/cpp/third_party/zonos3/`, com a licença em `LICENSE`.
- Pesos: Apache-2.0, revisão `8843977b1f3340c2bd8d7082692809ad5189e33c`, de
  [Zyphra/ZONOS3-Mini](https://huggingface.co/Zyphra/ZONOS3-Mini). O aparelho baixa os dois arquivos GGUF e os
  converte localmente; eles não vão no APK.
- ggml (MIT) e nlohmann/json (MIT), baixados pelo CMake com SHA-256 fixo; pocketfft (BSD de 3 cláusulas), incluído no código.
- Vozes: as originais do projeto (`pt-leonor`, `pt-thiago`, as `en-*` e as `es-*`) e oito criadas a partir do
  [CML-TTS](https://huggingface.co/datasets/ylacombe/cml-tts) (CC BY 4.0, leituras do LibriVox): Cecília, Elisa,
  Lívia, Teresa, Heitor, Augusto, Joaquim e Murilo. Detalhes em `app/src/main/cpp/third_party/zonos3/LEIAME.md`.

## Pokka

- Código: `pokka-core` v1.2.0, Apache-2.0, commit `2a3e42b859165804536a8299b20c634f89fbf79a`, de
  [bgub/pokka](https://github.com/bgub/pokka), compilado dentro da ponte em Rust (`rust/pokka`).
- Pesos: Apache-2.0, revisão `1d01f1defb43f71f35869675f0dd00be3a366ed1`, do repositório `bgub/pokka` no Hugging Face.
  O aparelho baixa os pacotes Mini e 421M; eles não vão no APK.
- Dicionários de inglês do pacote (`en_us`, `en_gb` e `en_pos`), Apache-2.0 e MIT, baixados junto com os pesos.
- Ponte em `rust/pokka`: GPL-3.0 ou posterior, do próprio app.
- Vozes: Alice, Bruna, Iara, Olívia, Valentina, Bento, Caetano, Raul e Vicente, criadas a partir de trechos do
  [CML-TTS](https://huggingface.co/datasets/ylacombe/cml-tts) (CC BY 4.0, leituras do LibriVox); Audrey, Ingrid,
  Casper e Felix, do projeto Pokka (CC0); Tomás, Paloma e Matías, do projeto Pokka a partir do FLEURS-R (CC BY 4.0);
  Paige, Calvin, Nolan, Phoebe, Alistair, Barnaby e Lachlan, do projeto Pokka a partir de VCTK, LibriSpeech/Kyutai e
  Hi-Fi TTS (CC BY 4.0).

## NeuTTS Mini 1 (Neuphonic) — NeuTTS Open License 1.1

- Runtime nativo (`libneutts.so`, compilado de https://github.com/neuphonic/neutts no commit
  `dfd1c3c88297c190f69ca6b7f7b3431373a211fa` com telemetria desativada em tempo de compilação:
  `NEUTTS_TELEMETRY_DEFAULT=-1` e `NEUTTS_TELEMETRY_URL=""`), dados de normalização (`neutts-data/`)
  e vozes de referência `.mtv` (https://github.com/neuphonic/neutts) são licenciados sob a
  **NeuTTS Open License 1.1** (cópia completa em `app/src/main/assets/licencas/NEUTTS-LICENSE.txt`,
  avisos de terceiros do runtime em `app/src/main/assets/licencas/NEUTTS-THIRD-PARTY-NOTICES.md`).
- O LylyReader concede uma permissão adicional sob a seção 7 da GPL-3.0 (`COPYING.EXCEPTION`,
  espelhada em `app/src/main/assets/licencas/NEUTTS-EXCECAO-GPL.txt`) permitindo ligar e distribuir
  o app junto com `libneutts.so`, `neutts-data/` e os perfis de voz `.mtv` em `neutts-voices/`.
- Os 6 perfis de voz PT-BR embutidos em `app/src/main/assets/neutts-voices/` (`camila.mtv`,
  `lara.mtv`, `bianca.mtv`, `bruno.mtv`, `lucas.mtv` e `mateus.mtv`) foram codificados com o
  `neutts-voice-encoder-q8_0.gguf` (commit `0d00c58515ae2063ef41a9781a64005a0bab6ed0`, NeuTTS Open
  License 1.1) a partir de gravações em português brasileiro licenciadas sob **CC BY 4.0**:
  - `camila.mtv`: dataset `freds0/BRSpeech` (https://huggingface.co/datasets/freds0/BRSpeech,
    CC BY 4.0, Frederico Oliveira; falante `2961`, gravação `2961_14431_000201-0002.wav`).
  - `lara.mtv`, `bianca.mtv`, `bruno.mtv`, `lucas.mtv` e `mateus.mtv`: dataset `ylacombe/cml-tts` /
    CML-TTS-Dataset (https://huggingface.co/datasets/ylacombe/cml-tts, CC BY 4.0, Oliveira et al.,
    2023; falantes `3050`, `11995`, `5417`, `12710` e `4405`, gravações
    `3050_2941_000026-0005.wav`, `11995_10229_000052-0004.wav`, `5417_3702_000045-0004.wav`,
    `12710_10229_000007-0001.wav` e `4405_3648_000044-0002.wav`).
- Os pesos do modelo **NeuTTS Mini 1** (`neutts-backbone-q8_0.gguf`, `neutts-decoder-q8_0.gguf` e o
  codificador opcional `neutts-voice-encoder-q8_0.gguf`) **não** são incluídos no repositório nem no
  APK: cada usuário aceita os termos em https://huggingface.co/neuphonic/neutts-mini-1 e baixa os
  arquivos com seu próprio token do Hugging Face ou os importa localmente.
- A NeuTTS Open License 1.1 permite uso pessoal, de pesquisa e comercial gratuito para entidades com
  receita/financiamento anual abaixo de US$ 1.000.000; acima desse limite, exige licença comercial da
  Neuphonic. Quem redistribuir o app sem a integração NeuTTS pode remover a permissão adicional de
  `COPYING.EXCEPTION`.

## Phonon 40M (Gradium): modelos e vozes

Os modelos Phonon 40M são licenciados sob CC BY-NC 4.0, só uso não comercial. São dois pacotes, baixados do
repositório do LylyReader no Hugging Face: o multilíngue (origem https://huggingface.co/gradium/phonon-40m-multilingual)
e o só em português (origem https://huggingface.co/gradium/phonon-40m-pt). As vozes são da Gradium, sob
Apache-2.0 (https://huggingface.co/gradium/phonon-voices). Copyright (c) Gradium.
