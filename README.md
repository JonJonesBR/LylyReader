# LylyReader

**Turn any book into an audiobook, right on your Android phone.** LylyReader imports EPUB, PDF, TXT, DOCX, MOBI and Markdown files, reads them aloud with neural voices (including fully offline ones), and keeps your audiobooks and reading progress in one library.

Read this README in [Português](README.pt-BR.md) or [Español](README.es.md).

<div align="center">

[![Download APK](https://img.shields.io/github/v/release/JonJonesBR/LylyReader?label=Download%20APK&style=for-the-badge&color=4F46E5)](https://github.com/JonJonesBR/LylyReader/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/JonJonesBR/LylyReader/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](app/src/main/java/com/jonjonesbr/audiobookgen)
[![License](https://img.shields.io/badge/License-GPL--3.0--or--later-blue?style=for-the-badge)](LICENSE)

</div>

## Videos

Short promotional videos, one per language:

<div align="center">

https://github.com/user-attachments/assets/3f099670-c9ce-47a4-8846-af99d97583c0

</div>

## Highlights

- **Audiobooks from any book:** import a file, or search free public-domain books (Project Gutenberg, Wikisource, Internet Archive) without leaving the app.
- **Neural voices, online and offline:** Edge, Gemini, ElevenLabs, Azure Speech and OpenAI-compatible servers online/LAN; Supertonic (V2/V3), MOSS Nano PT-BR, Pocket TTS, Phonon, Pokka, ZONOS3-Mini, Paradee, Piper, Tiny-Voca, KittenTTS 2 and Android system voices offline, on the device.
- **Guided reading:** the text follows the narration sentence by sentence, keeps playing in the background, and resumes where you stopped.
- **Conversion queue:** convert several books in a row, and the queue keeps going with the app closed.
- **Per-book voice and cast presets:** each book keeps its own voice, speed and tone, you can assign voices and timbre profiles to characters, and export/import lightweight JSON cast presets.
- **Free and private:** no account, no ads, no tracking. Your books and API keys stay on your device.

## Features

### Import and books
- Import EPUB, PDF, TXT, DOC, DOCX, MOBI and Markdown from the share sheet or the file picker.
- Import a web article or a book from a link (for example a news page, Google Drive, Dropbox or a direct file link).
- Download all results of a search in the background.
- A library with tabs (All, Reading, With audio, Downloaded), search, covers, "Continue" shortcuts and sorting.
- Backup and restore of bookmarks, highlights, progress, statistics and settings in a single ZIP, with a merge that never deletes local data.

### Reading
- Guided reading with live speed control, text normalization for natural pronunciation (abbreviations, dates, currency, units, acronyms) and a pronunciation dictionary that works for all books or only for the book you are reading.
- Background narration, with an indicator and a notification that returns you to the exact paragraph.
- **Read without audio:** open any book as a plain e-book, with no voice or player, keeping chapters, bookmarks, highlights, search and your reading position.
- Table of contents, bookmarks, highlights with notes, word lookup, text search and reading progress per chapter.
- Themes: Light, Dark, Sepia and pure black, with an optional serif font (Literata) and margin control.

### Audiobooks and conversion
- Convert a whole book, a chapter or a selected excerpt, with cover art and chapter marks.
- The **Conversions** screen shows what is being generated, with the queue and the result. You can pause a conversion and continue it later, and very long ones pause by themselves before Android would stop them.
- If a conversion fails, the next book in the queue starts automatically.
- Books with character voices use them in queue and library conversions too, not only in guided reading, and you can export or import lightweight JSON cast presets (voice references plus pitch/treble/speed adjustments, without model weights).
- **Check how the text will be spoken:** before converting, see what changes (numbers, abbreviations, acronyms and your pronunciation entries) for the selected voice.
- Each book keeps its voice, speed and tone; you can preview voices before a long conversion.
- Voice previews ship inside the app: short samples of the Supertonic, Paradee and Piper voices play without downloading the voice pack.
- Export audiobooks as MP3, chapters as .txt, or the audiobook as an MP4 video (split into parts for YouTube). When an EPUB includes cover art, the app embeds it in the MP3.
- Playback with resume, sleep timer with fade-out, auto-rewind, background playback and notification controls.
- Chapter skipping from the notification, Bluetooth controls, wearables and **Android Auto**.

### Voices and settings
- Voice picker with language and category filters, background downloads (pause/resume), and real measured pace labels (*real-time*, *moderate pace*, *slow on this device*) for local engines once measured on your phone.
- Interface and content in **Portuguese, English and Spanish**.
- Light, Dark and System theme; configurable speech speed, pauses, bitrate and output folder.
- Built-in log viewer for troubleshooting.
- Voice cloning (Pocket TTS and MOSS Nano PT-BR): record or import a short sample of your own voice locally on the device. For Pocket TTS, a step-by-step guide helps you download Kyutai's free official file with your own Hugging Face account.

## Voices

**Included in the app (offline, no download):** 10 Supertonic voices (F1–F5, M1–M5), usable in several languages, including Portuguese.

**Online (need internet):**

| Language | Voices |
|---|---|
| Português (Brasil) | Thalita, Antonio, Francisca |
| Português (Portugal) | Raquel |
| English (US, AU) | Ava, Andrew, Emma, Brian, William |
| Français | Vivienne, Remy |
| Deutsch | Seraphina, Florian |
| Italiano | Giuseppe |
| Korean | Hyunsu |

Online voices come from Microsoft Edge TTS (no key needed). You can also connect your own API key (BYOK) or local server:
- **Google Gemini** and **ElevenLabs** (BYOK).
- **Azure Speech** (BYOK): configurable region and key with curated Neural voices in PT-BR, PT-PT, EN and ES.
- **OpenAI-Compatible (`/v1/audio/speech`)**: works with OpenAI (`gpt-4o-mini-tts` with optional style instructions) or self-hosted LAN servers (such as Kokoro-FastAPI or Speaches) over local HTTP/HTTPS.

**Downloadable offline packages and device voices:**

| Engine | Language(s) | Notes |
|---|---|---|
| Supertonic (V2 / V3) | Multilingual (V2: EN, PT, ES, FR, KO; V3: 31 languages) | Default offline engine; V3 supports importing custom JSON voice styles |
| MOSS Nano PT-BR | Português do Brasil | Native C++/NEON engine with 4 native voices, Iasmin pack and local voice cloning |
| Pocket TTS 3.3 | Português do Brasil, English, Español | Fixed public presets plus optional on-device voice cloning |
| Phonon | Português do Brasil, English, Español | Lightweight offline neural voices |
| Pokka | Português do Brasil, English, Español | 23 natural voices in two sizes: Mini (157 MB) and 421M (492 MB) |
| ZONOS3-Mini | Português do Brasil, English, Español | 22 high-fidelity voices (44.1 kHz); needs a powerful phone (ARMv8.2 and 6 GB of RAM) |
| Paradee-8M / Piper (Sherpa-ONNX) | Português do Brasil, English (US/UK), Español | Compact Paradee-8M packs (~9–17 MB) and Sherpa-ONNX/Piper |
| Tiny-Voca & KittenTTS 2 | Português do Brasil (Tiny-Voca), English (KittenTTS 2 Pico/Nano) | Ultra-lightweight models for fast synthesis on CPU |
| Piper | Português (Helena, Cadu, Edresson, Faber, Jeff, Dii, Miro), English (Norman, LJSpeech), Español (Claude) | License varies per voice; Dii and Miro are CC BY-NC-SA |
| Android System TTS | Depends on installed engine | Zero extra storage; works with voices installed on the device (Google TTS, Vocalizer, etc.) |

Each offline package keeps its own license. Check [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) before redistributing a model.

## Credits

LylyReader stands on the work of many open-source projects and communities. The full list is in the README (credits section) and in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md). In short: Supertonic (Supertone), Pocket TTS (Kyutai Labs), Kokoro and sherpa-onnx (k2-fsa), ONNX Runtime (Microsoft), Piper and its voices, Chaquopy, edge-tts, the Literata font, the OpenDyslexic font, and the public-domain sources Project Gutenberg, Wikisource and Internet Archive.

## Security And Privacy

- No account and no analytics. Books, progress and statistics stay on the device.
- Offline voices read everything on the device. With an online voice (Edge, Gemini, ElevenLabs, Azure Speech, OpenAI-Compatible) or an AI feature (Gemini, OpenRouter), the text being read is sent to the service or server you chose, under that service's own privacy policy. Plain HTTP on the OpenAI-Compatible engine is restricted to private LAN/localhost addresses.
- Once a day, the app checks the project's GitHub releases page to tell you about a new version. You can turn this off in Settings › About LylyReader.
- Before installing an update, the app checks the APK size and SHA-256 against the values on GitHub. If the checksum is missing or does not match, installation stops.
- Voice cloning needs no login in the app: you sign in only in your browser, and your voice sample stays on the device.
- API keys (Gemini, ElevenLabs, Azure Speech, OpenAI-Compatible, OpenRouter) are stored in the device's encrypted storage and are never sent to this project.
- Real API keys are not committed to the repository.
- The repository has a GitHub Actions hygiene workflow that blocks common leaked-secret patterns.
- Generated audio, imported books, cache files, release keys and local signing files are ignored by Git.

## Architecture

The app combines a native Kotlin interface with an embedded Python engine:

- Kotlin handles the Android UI, lifecycle, file intents, playback, notifications, the queue and the settings.
- Python runs inside the APK through Chaquopy and handles parsing, text normalization, TTS orchestration, the audio cache and metadata.
- Offline voices run on ONNX Runtime, Sherpa-ONNX, Piper, and native Rust/C++ (NEON) runtimes for Supertonic, Pocket TTS and MOSS Nano; Pokka runs on a native Rust runtime; ZONOS3-Mini runs on a native C++ (ggml) runtime.

Main folders:

```text
app/src/main/java/com/jonjonesbr/audiobookgen/
  ui/       screens, dialogs and adapters
  domain/   use cases and business rules
  service/  background conversion, playback and downloads
  tts/      offline voice engines and model managers
  data/     local storage and repositories
app/src/main/python/   parsing, normalization and TTS pipeline
```

## Tech Stack

- Kotlin, Android Views, ViewBinding and Material Components
- WorkManager, foreground services and media notification controls
- Chaquopy with Python 3.11 (`edge-tts`, `aiohttp`, `mutagen`, `pypdf`, `python-docx`, `ebooklib`, `beautifulsoup4`, `Pillow`, `numpy`)
- ONNX Runtime and Sherpa-ONNX for offline voices
- Gradle Kotlin DSL

## Requirements

- Android Studio with JDK 17
- Android SDK 36
- Android 8.0 or newer on the target device
- Internet access for online TTS engines
- Optional: a Google AI Studio API key for Gemini TTS

## Run Locally

```bash
git clone https://github.com/JonJonesBR/LylyReader.git
cd LylyReader
./scripts/fetch-onnxruntime.sh
./gradlew :app:assembleDebug
```

On Windows, run `powershell -File scripts/fetch-onnxruntime.ps1` instead of the first script.

Install the debug APK on a connected device:

```bash
./gradlew :app:installDebug
```

## Download

The latest APK is on the [Releases page](https://github.com/JonJonesBR/LylyReader/releases/latest). From 1.8.63 on it is a **production build** (optimized, not debuggable) that keeps the id `com.jonjonesbr.audiobookgen.debug` and the same key as the previous versions, so it installs right over them; it is not signed with a store key. From 1.8.30 on, every APK is signed with the same key, so a new version installs right over the previous one and keeps your data. Going from 1.8.29 or older to 1.8.30 is the last time you must uninstall first (make a backup before, since uninstalling erases the app data).

## Roadmap

- Automated tests for document extraction and shared-file edge cases.
- Instrumented tests for the main import and conversion screens.
- Faster long-audiobook video export on low-end devices.
- More languages for the interface.

Ideas and bug reports are welcome in [Issues](../../issues).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Security reports go through [SECURITY.md](SECURITY.md).

## License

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

LylyReader is free software under the [GNU GPL v3 or later](LICENSE) with a [section 7 linking exception](COPYING.EXCEPTION) for the NeuTTS native runtime (`libneutts.so`, NeuTTS Open License 1.1): anyone can use, study, modify and share it. Whoever distributes the app or a modified version must keep the same license and publish the source code. Versions published before this change remain available under MIT. Voice models and third-party libraries keep their own licenses (see [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)).

### Name and logo

The GPL covers the code, not the identity of the app. The name "LylyReader", the logo and the app icon belong to the project and are not licensed for modified versions. If you publish a fork or a modified build, give it another name and icon, and do not present it as the official LylyReader. Saying that it is "based on LylyReader", with a link to this repository, is welcome. The official releases are only the ones on the [Releases page](https://github.com/JonJonesBR/LylyReader/releases) of this repository.
