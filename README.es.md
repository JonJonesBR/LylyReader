# LylyReader

**Convierte cualquier libro en audiolibro, directamente en tu móvil Android.** LylyReader importa archivos EPUB, PDF, TXT, DOCX, MOBI y Markdown, los lee en voz alta con voces neuronales (incluidas voces totalmente sin conexión) y guarda tus audiolibros y tu progreso de lectura en una sola biblioteca.

Lee este README en [English](README.md) o [Português](README.pt-BR.md).

<div align="center">

[![Descargar APK](https://img.shields.io/github/v/release/JonJonesBR/LylyReader?label=Descargar%20APK&style=for-the-badge&color=4F46E5)](https://github.com/JonJonesBR/LylyReader/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/JonJonesBR/LylyReader/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](app/src/main/java/com/jonjonesbr/audiobookgen)
[![Licencia](https://img.shields.io/badge/Licencia-GPL--3.0--or--later-blue?style=for-the-badge)](LICENSE)

</div>

## Videos

Videos promocionales cortos, uno por idioma:

<div align="center">

https://github.com/user-attachments/assets/85d1265c-99d0-4d1c-a38f-a593696509f6

</div>

## Destacados

- **Audiolibro de cualquier libro:** importa un archivo o busca libros gratuitos de dominio público (Proyecto Gutenberg, Wikisource, Internet Archive) sin salir de la app.
- **Voces neuronales, en línea y sin conexión:** Edge, Gemini, ElevenLabs, Azure Speech y servidores compatibles con OpenAI en línea/LAN; Supertonic (V2/V3), MOSS Nano PT-BR, Pocket TTS, Phonon, Pokka, ZONOS3-Mini, Paradee, Piper, Tiny-Voca, KittenTTS 2 y voces del sistema Android sin conexión, en el propio dispositivo.
- **Lectura guiada:** el texto sigue la narración frase a frase, sigue sonando en segundo plano y retoma donde lo dejaste.
- **Cola de conversiones:** convierte varios libros seguidos; la cola sigue aunque cierres la app.
- **Voz por libro y presets de reparto:** cada libro guarda su voz, velocidad y tono, puedes asignar voces y perfiles de timbre a los personajes y exportar/importar presets ligeros del reparto en JSON.
- **Gratis y privado:** sin cuenta, sin anuncios y sin rastreo. Tus libros y tus claves de API se quedan en tu dispositivo.

## Funcionalidades

### Importación y libros
- Importa EPUB, PDF, TXT, DOC, DOCX, MOBI y Markdown desde el menú de compartir o el selector de archivos.
- Importa un artículo web o un libro desde un enlace (por ejemplo una noticia, Google Drive, Dropbox o un enlace directo al archivo).
- Descarga en segundo plano todos los resultados de una búsqueda.
- Biblioteca con pestañas (Todos, Leyendo, Con audio, Descargados), búsqueda, portadas, accesos "Continuar" y ordenación.
- Copia de seguridad y restauración de marcadores, destacados, progreso, estadísticas y ajustes en un único ZIP, con una fusión que nunca borra datos locales.

### Lectura
- Lectura guiada con control de velocidad en vivo, normalización del texto para una pronunciación natural (abreviaturas, fechas, monedas, unidades, siglas) y diccionario de pronunciación, que vale para todos los libros o solo para el libro que estás leyendo.
- Narración en segundo plano, con indicador y una notificación que te lleva de vuelta al párrafo exacto.
- **Leer sin audio:** abre cualquier libro como un e-book normal, sin voz ni reproductor, conservando capítulos, marcadores, destacados, búsqueda y tu posición de lectura.
- Índice, marcadores, destacados con notas, consulta de palabras, búsqueda en el texto y progreso de lectura por capítulo.
- Temas: Claro, Oscuro, Papel y negro puro, con fuente con serifas opcional (Literata) y control de márgenes.

### Audiolibros y conversión
- Convierte un libro completo, un capítulo o un fragmento seleccionado, con portada y marcas de capítulo.
- La pantalla **Conversiones** muestra lo que se está generando, la cola y el resultado. Puedes pausar una conversión y continuarla después, y las muy largas se pausan solas antes de que Android las interrumpa.
- Si falla una conversión, la del siguiente libro de la cola empieza automáticamente.
- Los libros con voces de personajes usan esas voces también en las conversiones de la cola y de la biblioteca, no solo en la lectura guiada, y puedes exportar o importar presets ligeros del reparto en JSON (referencias de voz y ajustes de tono/agudos/velocidad, sin pesos de modelos).
- **Comprobar cómo se leerá el texto:** antes de convertir, mira qué cambia (números, abreviaturas, siglas y tus pronunciaciones) para la voz elegida.
- Cada libro mantiene su voz, velocidad y tono; puedes escuchar una muestra de la voz antes de una conversión larga.
- Las muestras de voz vienen dentro de la app: fragmentos cortos de las voces Supertonic, Paradee y Piper suenan sin descargar el paquete de voz.
- Exporta el audiolibro en MP3, los capítulos en .txt o el audiolibro como video MP4 (dividido en partes para YouTube). Si el EPUB tiene portada, la app la incluye en el MP3.
- Reproducción con continuación donde la dejaste, temporizador con desvanecimiento, retroceso automático, reproducción en segundo plano y controles en la notificación.
- Cambio de capítulo desde la notificación, controles Bluetooth, relojes y **Android Auto**.

### Voces y ajustes
- Selector de voces con filtros por idioma y categoría, descarga en segundo plano (con pausa y reanudación) y etiqueta corta de ritmo real medido (*tiempo real*, *ritmo moderado*, *lento en este dispositivo*) para motores locales tras medirse en tu teléfono.
- Interfaz y contenido en **portugués, inglés y español**.
- Tema Claro, Oscuro o del sistema; velocidad de la voz, pausas, bitrate y carpeta de salida configurables.
- Visor de registros para diagnóstico.
- Clonación de voz (Pocket TTS y MOSS Nano PT-BR): graba o importa un fragmento corto de tu propia voz localmente en el dispositivo. En Pocket TTS, una guía paso a paso te ayuda a descargar el archivo oficial gratuito de Kyutai con tu cuenta de Hugging Face.

## Voces

**Incluidas en la app (sin conexión, sin descarga):** 10 voces Supertonic (F1–F5, M1–M5), que funcionan en varios idiomas, incluido el portugués.

**En línea (requieren internet):**

| Idioma | Voces |
|---|---|
| Portugués (Brasil) | Thalita, Antonio, Francisca |
| Portugués (Portugal) | Raquel |
| Inglés (EE. UU., Australia) | Ava, Andrew, Emma, Brian, William |
| Francés | Vivienne, Remy |
| Alemán | Seraphina, Florian |
| Italiano | Giuseppe |
| Coreano | Hyunsu |

Las voces en línea gratuitas vienen de Microsoft Edge TTS. También puedes conectar tu propia clave de API (BYOK) o un servidor local:
- **Google Gemini** y **ElevenLabs** (BYOK).
- **Azure Speech** (BYOK): clave y región configurables con voces Neural seleccionadas en PT-BR, PT-PT, EN y ES.
- **Compatible con OpenAI (`/v1/audio/speech`)**: funciona con OpenAI (`gpt-4o-mini-tts`, con instrucciones de estilo opcionales) o servidores autoalojados en red local (como Kokoro-FastAPI o Speaches) por HTTP/HTTPS en LAN.

**Paquetes sin conexión para descargar y voces del dispositivo:**

| Motor | Idioma(s) | Notas |
|---|---|---|
| Supertonic (V2 / V3) | Multilingüe (V2: EN, PT, ES, FR, KO; V3: 31 idiomas) | Motor sin conexión predeterminado; V3 admite importar estilos JSON personalizados |
| MOSS Nano PT-BR | Portugués de Brasil | Motor nativo C++/NEON con 4 voces nativas, paquete Iasmin y clonación de voz local |
| Pocket TTS 3.3 | Portugués de Brasil, inglés, español | Presets públicos fijos y clonación de voz opcional en el dispositivo |
| Phonon | Portugués de Brasil, inglés, español | Voces neuronales ligeras sin conexión |
| Pokka | Portugués de Brasil, inglés, español | 23 voces naturales en dos tamaños: Mini (157 MB) y 421M (492 MB) |
| ZONOS3-Mini | Portugués de Brasil, inglés, español | 22 voces de alta fidelidad (44,1 kHz); requiere un móvil potente (ARMv8.2 y 6 GB de RAM) |
| Paradee-8M / Piper (Sherpa-ONNX) | Portugués de Brasil, inglés (EE. UU./Reino Unido), español | Paquetes compactos Paradee-8M (~9–17 MB) y Sherpa-ONNX/Piper |
| Tiny-Voca y KittenTTS 2 | Portugués de Brasil (Tiny-Voca), inglés (KittenTTS 2 Pico/Nano) | Modelos ultraligeros para síntesis rápida en CPU |
| Piper | Portugués (Helena, Cadu, Edresson, Faber, Jeff, Dii, Miro), inglés (Norman, LJSpeech), español (Claude) | La licencia varía según la voz; Dii y Miro son CC BY-NC-SA |
| Voces del sistema Android | Según el motor instalado | Cero MB extra; usa motores ya instalados en el dispositivo (Google TTS, Vocalizer, etc.) |

Cada paquete sin conexión mantiene su propia licencia. Consulta [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) antes de redistribuir un modelo.

## Seguridad y privacidad

- Sin cuenta y sin analítica. Libros, progreso y estadísticas se quedan en el dispositivo.
- Las voces sin conexión leen todo en el propio dispositivo. Con una voz en línea (Edge, Gemini, ElevenLabs, Azure Speech, compatible con OpenAI) o una función de IA (Gemini, OpenRouter), el texto que se lee se envía al servicio o servidor elegido, bajo su propia política de privacidad. HTTP sin TLS en el motor compatible con OpenAI está restringido a direcciones privadas de red local/localhost.
- Una vez al día, la app consulta la página de versiones del proyecto en GitHub para avisar cuando hay una versión nueva. Se puede desactivar en Ajustes › Acerca de LylyReader.
- Antes de instalar una actualización, la app compara el tamaño y el SHA-256 del APK con los valores publicados en GitHub. Si falta el SHA-256 o no coincide, la instalación se bloquea.
- La clonación de voz no pide iniciar sesión en la app: entras en tu cuenta solo en el navegador, y la muestra de tu voz se queda en el dispositivo.
- Las claves de API (Gemini, ElevenLabs, Azure Speech, compatible con OpenAI, OpenRouter) se guardan en el almacenamiento cifrado del dispositivo y nunca se envían a este proyecto.
- Las claves reales de API no se versionan en el repositorio.
- El repositorio tiene un flujo de higiene en GitHub Actions que bloquea patrones comunes de secretos filtrados.
- El audio generado, los libros importados, los archivos de caché y las claves de publicación y de firma local se ignoran en Git.

## Arquitectura

La app combina una interfaz nativa en Kotlin con un motor en Python integrado:

- Kotlin se encarga de la interfaz Android, el ciclo de vida, los intents de archivos, la reproducción, las notificaciones, la cola y los ajustes.
- Python se ejecuta dentro del APK mediante Chaquopy y se encarga de la lectura de archivos, la normalización del texto, la orquestación de TTS, la caché de audio y los metadatos.
- Las voces sin conexión funcionan con ONNX Runtime, Sherpa-ONNX, Piper y runtimes nativos en Rust/C++ (NEON) para Supertonic, Pocket TTS y MOSS Nano; Pokka funciona con un runtime nativo en Rust; ZONOS3-Mini funciona con un runtime nativo en C++ (ggml).

Carpetas principales:

```text
app/src/main/java/com/jonjonesbr/audiobookgen/
  ui/       pantallas, diálogos y adaptadores
  domain/   casos de uso y reglas de negocio
  service/  conversión, reproducción y descargas en segundo plano
  tts/      motores de voz sin conexión y gestores de modelos
  data/     almacenamiento local y repositorios
app/src/main/python/   lectura, normalización y pipeline de TTS
```

## Stack técnico

- Kotlin, Android Views, ViewBinding y Material Components
- WorkManager, servicios en primer plano y controles de medios en la notificación
- Chaquopy con Python 3.11 (`edge-tts`, `aiohttp`, `mutagen`, `pypdf`, `python-docx`, `ebooklib`, `beautifulsoup4`, `Pillow`, `numpy`)
- ONNX Runtime y Sherpa-ONNX para las voces sin conexión
- Gradle Kotlin DSL

## Requisitos

- Android Studio con JDK 17
- Android SDK 36
- Android 8.0 o superior en el dispositivo
- Internet para los motores de voz en línea
- Opcional: una clave de API de Google AI Studio para Gemini TTS

## Ejecución local

```bash
git clone https://github.com/JonJonesBR/LylyReader.git
cd LylyReader
./scripts/fetch-onnxruntime.sh
./gradlew :app:assembleDebug
```

En Windows, ejecuta `powershell -File scripts/fetch-onnxruntime.ps1` en lugar del primer script.

Para instalar el APK de depuración en un dispositivo conectado:

```bash
./gradlew :app:installDebug
```

## Descarga

El APK más reciente está en la [página de Releases](https://github.com/JonJonesBR/LylyReader/releases/latest). Desde la 1.8.63 es una **compilación de producción** (optimizada, sin depuración) que mantiene el id `com.jonjonesbr.audiobookgen.debug` y la misma clave de las versiones anteriores, así que se instala encima de ellas; no está firmada con clave de tienda. Desde la 1.8.30, todos los APK se firman con la misma clave, así que una versión nueva se instala encima de la anterior y conserva tus datos. Pasar de la 1.8.29 o anterior a la 1.8.30 es la última vez que hay que desinstalar antes (haz una copia de seguridad antes, porque desinstalar borra los datos de la app).

## Hoja de ruta

- Pruebas automatizadas para la extracción de documentos y casos de archivos compartidos.
- Pruebas instrumentadas para las pantallas principales de importación y conversión.
- Exportación de video de audiolibros largos más rápida en dispositivos sencillos.
- Más idiomas en la interfaz.

Las ideas y los reportes de errores son bienvenidos en [Issues](../../issues).

## Contribuir

Consulta [CONTRIBUTING.md](CONTRIBUTING.md). Los reportes de seguridad van por [SECURITY.md](SECURITY.md).

## Créditos

LylyReader se apoya en el trabajo de muchos proyectos y comunidades de código abierto:

- **Supertone – Supertonic** (voces neuronales sin conexión): https://github.com/supertone-inc/supertonic
- **Kyutai Labs – Pocket TTS** (voces sin conexión, CC BY 4.0) y el runtime **PocketTTS.cpp** de VolgaGerm (MIT): https://github.com/kyutai-labs/pocket-tts · https://github.com/VolgaGerm/PocketTTS.cpp
- **Kokoro** y **sherpa-onnx** de k2-fsa (Apache-2.0): https://github.com/k2-fsa/sherpa-onnx
- **ONNX Runtime** de Microsoft (MIT): https://github.com/microsoft/onnxruntime
- **Voces Piper** de los proyectos rhasspy y de la comunidad (cada voz tiene su propia licencia): https://github.com/rhasspy/piper
- **Chaquopy** – Python en Android (MIT): https://chaquo.com/chaquopy/
- **Voces en línea de Microsoft Edge** (mediante el cliente no oficial `edge-tts`, LGPL-3.0): https://github.com/rany2/edge-tts
- **Tipografía Literata** de The Literata Project (SIL OFL 1.1): https://github.com/googlefonts/literata
- **Tipografía OpenDyslexic** de Abbie Gonzalez (SIL OFL 1.1): https://github.com/antijingoist/opendyslexic
- **Proyecto Gutenberg**, **Wikisource** e **Internet Archive**, las fuentes de dominio público de la búsqueda de libros.
- Paquetes de Python: `aiohttp`, `mutagen`, `Pillow`, `pypdf`, `python-docx`, `ebooklib`, `beautifulsoup4`, `numpy`, `olefile`, `mobi`, `httpx`.
- Bibliotecas de Android de Google y AndroidX (Apache-2.0), y el lenguaje Kotlin de JetBrains (Apache-2.0).

Los detalles completos de atribución de los recursos y modelos incluidos están en [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

## Licencia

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

LylyReader es software libre bajo la [GNU GPL v3 o posterior](LICENSE) con un [permiso adicional (§7)](COPYING.EXCEPTION) para enlazar el runtime nativo de NeuTTS (`libneutts.so`, NeuTTS Open License 1.1): cualquier persona puede usarlo, estudiarlo, modificarlo y compartirlo. Quien distribuya la aplicación o una versión modificada debe mantener la misma licencia y publicar el código. Las versiones publicadas antes de este cambio siguen disponibles bajo MIT. Los modelos de voz y las bibliotecas de terceros mantienen sus propias licencias (consulta [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)).

### Nombre y logo

La GPL cubre el código, no la identidad de la aplicación. El nombre "LylyReader", el logo y el ícono de la aplicación pertenecen al proyecto y no están licenciados para versiones modificadas. Si publicas un fork o una versión modificada, usa otro nombre y otro ícono, y no la presentes como el LylyReader oficial. Decir que está "basada en LylyReader", con un enlace a este repositorio, es bienvenido. Las versiones oficiales son solo las de la [página de Releases](https://github.com/JonJonesBR/LylyReader/releases) de este repositorio.
