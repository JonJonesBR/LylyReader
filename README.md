<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" width="96" alt="LylyReader">
</p>

<h1 align="center">LylyReader</h1>

<p align="center">
  Turn books, documents and web articles into audiobooks, or listen while you read — right on Android, even offline.
</p>

<p align="center">
  <a href="https://github.com/JonJonesBR/LylyReader/releases/latest">
    <img src="https://img.shields.io/github/v/release/JonJonesBR/LylyReader?label=latest%20release&style=flat-square" alt="Latest release">
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.2">
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-GPL--3.0--or--later-blue?style=flat-square" alt="License: GPL-3.0-or-later">
  </a>
</p>

<p align="center">
  <strong>English</strong> · <a href="README.pt-BR.md">Português (BR)</a> · <a href="README.es.md">Español</a>
</p>

---

https://github.com/user-attachments/assets/f6626a5a-036a-4361-99e6-914189d3995f

## Highlights

- **10 book formats + web articles** — Open `EPUB`, `PDF`, `TXT`, `MD`, `DOC`, `DOCX`, `MOBI`, `AZW3`, `FB2`, and `HTML`, paste or share web article links, or search free public-domain catalogs right inside the app.
- **Offline neural voices** — Wide selection of local engines downloaded on demand: **Phonon 40M** (multilingual & PT-BR), **Pokka** (Mini & 421M), **MOSS Nano PT-BR**, **ZONOS3-Mini**, **NeuTTS Mini 1**, **Supertonic 2 & 3**, **Pocket TTS 3.3**, **Paradee-8M**, **Tiny-Voca PT-BR**, **KittenTTS 2**, **Piper**, and **Android System TTS**.
- **On-device voice cloning** — Clone a voice locally from a short recording using **Pocket TTS 3.3** (with a guided Hugging Face setup assistant), **MOSS Nano PT-BR**, or **NeuTTS Mini 1**, or import custom **Supertonic 3** style files (JSON).
- **Optional online voices** — Free **Edge TTS** out of the box, plus **Gemini TTS**, **ElevenLabs**, **Azure Speech** (with a local monthly quota tracker), and **OpenAI-Compatible** servers (OpenAI, Kokoro-FastAPI, Speaches, or any local/LAN `/v1/audio/speech` server) with your own key or endpoint.
- **Guided reading & rich reader** — Follow along as each sentence or word is highlighted, switch between paginated and continuous scroll, customize fonts (including **OpenDyslexic**) and colors (HEX + opacity + contrast check), pre-render upcoming chapters, or jump seamlessly between reading and your generated audiobook.
- **Pronunciation, blacklist & character cast** — Fix individual pronunciations (per book or globally) with optional AI suggestions, ignore repeated headers/phrases, and let AI assign distinct voices to book characters — usable in both guided reading and audiobook conversion.
- **Full audiobook conversion & player** — Preview the first chapter before converting, pick chapter ranges, save voice/audio profiles, queue multiple books in the background, export to **MP3**, **TXT**, or **MP4 video**, and listen with equalizer, speed, pitch, sleep timer, Android Auto/Bluetooth controls, and home-screen widget.
- **Open source, private and ad-free** — No account required, no ads, no analytics, and an interface in English, Portuguese, and Spanish.

---

## Features

### Library, import & catalogs
- **10 formats**: `EPUB`, `PDF`, `TXT`, `MD`, `DOC`, `DOCX`, `MOBI`, `AZW3`, `FB2`, and `HTML`.
- **Import from anywhere**: Pick single or multiple files (with a report for any file that couldn't be imported), share files, text, or **web article links** from other apps, or paste a URL directly.
- **Built-in public-domain catalogs**: Search and download free books from **Project Gutenberg**, **Internet Archive**, **Wikisource**, and **Open Library** (including batch downloads).
- **Organized tabs & collections**: Browse by **All**, **Reading**, **With audio**, **Read**, **Favorites**, and **History**, or create custom **Collections** that appear as their own tabs.
- **Typographic covers & metadata**: Automatic covers when a book has none, editable metadata, progress tracking, search, and sorting.

### Reader & guided reading
- **Tap to listen**: Tap any paragraph to start guided reading with live highlight; long-press **Previous paragraph** to repeat the current sentence.
- **Reading layouts & focus**: Switch between **paginated** and **continuous vertical scroll**, collapse top/bottom bars into full screen with a compact mini guided strip, or open **"Just read"** mode without voices.
- **Chapter preparation & seamless switch**: Pre-render upcoming chapters ahead of playback and switch between guided reading and the generated audiobook while keeping your position.
- **Appearance & accessibility**: Light, Dark, Paper, and pure-black **OLED** themes, custom reading colors (HEX + opacity per layer with contrast check), adjustable font size, line spacing, margins, alignment, and **Default**, **Literata**, or **OpenDyslexic** fonts.
- **Bookmarks, highlights & tools**: Save bookmarks and colored highlights, export them, **share quote cards**, look up words in the dictionary, search across the book with a paragraph preview list, and use a **sleep timer** that remembers where it started so you can jump back to where you fell asleep.

### Pronunciation, blacklist & character voices
- **Pronunciation dictionary**: Select any word (or open the paragraph's word list) to teach how it should be spoken — scoped to **this book** or **all books** — with an option to **suggest names and terms with AI**.
- **Ignored phrases (blacklist)**: Skip recurring headers, footnotes, or watermarks automatically during reading and conversion.
- **Character cast**: Detect dialogue speakers with AI, assign a distinct voice (plus per-character speed, pitch, and treble tweaks) to each character, preview up to 3 lines, toggle between narrator-only and full cast without losing assignments, and export/import cast presets as JSON. Works in both guided reading and audiobook generation.
- **Natural narration**: Three rhythm profiles (*Calm*, *Natural*, *Fluid*), quality presets (*Fast*, *Balanced*, *High*), and fine audio controls (pitch, treble softening, expressiveness, speed).

### Audiobooks, queue & export
- **Preview & control before converting**: Generate a quick **first-chapter preview** (and resume from it), choose a specific **chapter range**, check how substitutions/pronunciations will read the text, and save reusable **voice/audio profiles**.
- **Background conversion queue**: Add multiple books to a persistent queue (Room + WorkManager), drag to reorder, convert one by one with live progress notifications, or tap **Read all** to listen to the queue in guided reading.
- **Full audiobook player**: Speed and pitch controls, **equalizer**, auto-rewind after pauses, sleep timer with fade-out, chapter navigation, lock-screen / Bluetooth / wearable / **Android Auto** controls, sorting, and importing external audio files.
- **Flexible export**: Export generated audiobooks as **MP3**, book text as **TXT**, or a chapter **MP4 video** ready to upload.

### Voices, cloning & customization
- **Curated voice picker**: Organized into *Favorites*, *Your voices*, *Recommended*, *On this device*, *More engines*, and *Online*, with audio previews, **device-measured pace labels**, and a **Voice Comparator** to listen to multiple voices reading the same excerpt from your book at the same speed.
- **Per-book voices & live switching**: Assign a different voice to each book and switch voices during guided reading without stopping.
- **Download center**: Download, filter by language, verify, and delete offline voice packs in one place.
- **App color palettes**: Customize the app's own color palette in addition to Light, Dark, and Paper themes.

### Statistics, shortcuts & backup
- **Reading & listening statistics**: Track total minutes, finished books, current streak, and a 7-day chart; set a **daily goal**; share stats as text or an image card; or pause tracking at any time.
- **Home-screen widget & icon shortcuts**: Control playback from your home screen and jump straight to *Continue reading*, *Audiobooks*, or *Search* by long-pressing the app icon.
- **Backup & restore**: Export your library, progress, highlights, pronunciations, cast, and settings to a ZIP file and restore with smart merging.
- **Interactive learning**: Built-in **Learn the app** hands-on lessons using a sample book, plus a full topic-by-topic tutorial accessible from every screen.

---

## Voices

### Online (internet required)
- **Edge TTS** (free, no key):
  - **pt-BR**: Francisca, Antonio
  - **pt-PT**: Raquel
  - **en-US / en-AU**: Ava, Andrew, Emma, Brian, William
  - **fr-FR**: Yvette, Yves
  - **de-DE**: Tanja, Christoph
  - **it-IT**: Diego
  - **ko-KR**: Hyunsu
- **Gemini TTS** (your Google AI Studio key): 29 voices, multilingual.
- **ElevenLabs** (your API key): 10 multilingual premade voices.
- **Azure Speech** (your key & region): 20 Neural voices across Portuguese (BR/PT), English, and Spanish, with a local monthly counter to help track the 500k-character free tier.
- **OpenAI-Compatible** (your URL & optional key): Presets for **OpenAI**, **Kokoro-FastAPI**, and **Speaches**, or any custom `/v1/audio/speech` server (including local/LAN servers), with connection test, automatic voice discovery, and optional style instructions.

### Offline (downloaded on demand, no internet after download)

| Engine | Packages & voices | Languages | Approx. download | License |
|---|---|---|---|---|
| **Phonon 40M** (Gradium) | Multilingual (37 voices) · PT-BR dedicated (12 voices) | PT-BR, EN, ES | ~84 MB · ~78 MB | CC BY-NC 4.0 (models) / Apache-2.0 (voices) |
| **Pokka** | Mini (23 voices) · 421M (23 voices) | PT-BR, EN, ES | ~157 MB · ~492 MB | Apache-2.0 |
| **MOSS Nano PT-BR** | 4 voices (with voice cloning) · Iasmin | PT-BR | ~375 MB · ~330 MB | Apache-2.0 |
| **ZONOS3-Mini** (Zyphra) | 22 voices (compatible devices) | PT-BR, EN, ES | ~1.1 GB | Apache-2.0 |
| **NeuTTS Mini 1** (Neuphonic) | 12 voices (8 PT-BR, 2 EN, 2 ES) + optional cloning | PT-BR, EN, ES | ~82 MB (+ ~49 MB encoder)* | NeuTTS Open License 1.1 |
| **Supertonic 2 & 3** (ONNX) | V2 (12 voices) · V3 (12 voices, 44.1 kHz, JSON styles) · V1 EN | V2: 5 langs · V3: 31 langs | ~300 MB · ~400 MB · ~255 MB | MIT |
| **Pocket TTS 3.3** (Kyutai) | 1 preset per language + on-device voice cloning | PT-BR, EN, ES | ~132 MB / lang | CC BY 4.0 |
| **Paradee-8M** | PT-BR (Dora, Alex) · EN/ES (Heart, Isabella, Puck, Fable, Alex) | PT-BR, EN, ES | ~17 MB · ~9 MB | Apache-2.0 |
| **Tiny-Voca PT-BR** | Haple (Lívia, Henrique) · SemFence (Camila, Bruno) | PT-BR | ~21 MB each | Apache-2.0 / CC BY 4.0 |
| **KittenTTS 2** | Pico (4 voices/lang) · Nano (4–10 voices/lang) | PT-BR, EN-US, ES-ES | ~10 MB · ~19–23 MB | Apache-2.0 |
| **Piper** (Sherpa-ONNX) | PT-BR (Cadu, Dii, Edresson, Faber, Jeff, Miro, Razo, Helena), EN-US (Laura, Norman), ES-MX (Claude) | PT-BR, EN-US, ES-MX | ~67–90 MB / voice | MIT / CC BY-NC-SA 4.0 |
| **Android System TTS** | Any voice installed on the device (Google, Samsung, MultiTTS, etc.) | Device languages | Managed by Android | Provider terms |

*\*NeuTTS Mini 1 downloads its model using your own Hugging Face token (after accepting the license on Hugging Face) or from a locally imported file.*

---

## Security & privacy

- API keys and tokens (Gemini, ElevenLabs, Azure Speech, OpenRouter, OpenAI-Compatible, Hugging Face) are stored in **EncryptedSharedPreferences** backed by the Android Keystore — never included in backups or logs.
- Online services are only contacted when you explicitly choose an online voice, AI suggestion, catalog search, or model download. Offline voices run 100% on-device.
- Downloaded voice packs are verified by SHA-256 checksum.
- Local/LAN OpenAI-Compatible servers are allowed for self-hosted setups; all cloud connections use HTTPS.
- Books, highlights, pronunciations, cast, and statistics stay strictly on your device. No telemetry, no tracking, no ads.

---

## Architecture

- **MVVM + Clean layers**: `domain/` (pure business rules and use cases), `data/` (repositories, Room database, secure preferences, ZIP backup), `tts/` (unified TTS engine router and isolated local runtime processes), `parser/` (10 book/document parsers + web article extractor), `player/` (MediaSession playback service, equalizer, widget), `service/` (WorkManager conversion queue), and `ui/` (Activities, ViewModels, dialogs, controllers).
- **Process isolation for local neural engines**: Heavy offline engines run in dedicated Android processes so memory is reclaimed cleanly when switching engines or finishing playback.

### Tech stack
- **Kotlin 2.2** · **Android SDK** (minSdk 26 / targetSdk 35) · **Material 3** · **Coroutines** · **ViewModel / LiveData** · **Room** · **WorkManager** · **Media3 / MediaSession**
- **Local TTS runtimes**: **ONNX Runtime**, **Sherpa-ONNX**, **llama.cpp / ggml**, **espeak-ng** + **dizione-ptbr**, native Rust/C runtimes (Pokka, ZONOS3-Mini, NeuTTS), and Android `TextToSpeech`
- **Audio & export**: **Android MediaCodec / MediaMuxer** (AAC/M4A & MP4 video export), **LAME MP3**
- **Document parsing**: **PDFBox-Android**, **Jsoup**, **Apache POI / OOXML**, and custom EPUB/MOBI/AZW3/FB2/MD parsers

---

## Installation & releases

- Download the latest APK from [GitHub Releases](https://github.com/JonJonesBR/LylyReader/releases/latest).
- **Android 8.0 (API 26) or newer** is required.
- Built-in update checker notifies you when a new stable release is available.

---

## Credits

LylyReader builds on open-source projects, models, and datasets from the community (full license texts and notices in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)):

- **Phonon 40M** — Gradium (`gradium/phonon-voices` & Phonon models)
- **Pokka** — Pokka TTS models and native runtime
- **MOSS-TTS-Nano & MOSS-Audio-Tokenizer-Nano** — OpenMOSS-Team, plus PT-BR fine-tunes (`marcosremar2`)
- **ZONOS3-Mini** — Zyphra
- **NeuTTS Mini 1** — Neuphonic (with curated PT-BR voice styles)
- **Supertonic 2 & 3** — Supertone Inc.
- **Pocket TTS 3.3** — Kyutai Labs
- **Paradee-8M** — Paradee TTS models
- **Tiny-Voca PT-BR** — Haple & SemFence PT-BR voice models
- **KittenTTS 2** — KittenML
- **Piper & Sherpa-ONNX** — Rhasspy / Piper Voices, k2-fsa / Sherpa-ONNX, and community PT-BR voice authors (Cadu, Dii, Edresson, Faber, Jeff, Miro, Razo, Helena)
- **espeak-ng & dizione-ptbr** — G2P / Portuguese phonemization
- **ONNX Runtime**, **llama.cpp / ggml**, **PDFBox-Android**, **Jsoup**, **OpenDyslexic**, **Literata**, **Project Gutenberg**, **Internet Archive**, **Wikisource**, and **Open Library**

---

## License

Licensed under the **GNU General Public License v3.0 or later** — see [LICENSE](LICENSE), [COPYING.EXCEPTION](COPYING.EXCEPTION) (linking exception for the NeuTTS Mini 1 runtime), and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

### Name and logo

The **LylyReader** name and the app's logo/icon (`ic_launcher*`) are not licensed for reuse in third-party distributions or modified versions. If you fork or redistribute this project under the GPL, please use a different name and icon.
