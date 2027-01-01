<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" width="96" alt="LylyReader">
</p>

<h1 align="center">LylyReader</h1>

<p align="center">
  Convierte libros, documentos y artículos web en audiolibros, o escucha mientras lees — directo en Android, incluso sin conexión.
</p>

<p align="center">
  <a href="https://github.com/JonJonesBR/LylyReader/releases/latest">
    <img src="https://img.shields.io/github/v/release/JonJonesBR/LylyReader?label=%C3%BAltima%20versi%C3%B3n&style=flat-square" alt="Última versión">
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.2">
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/Licencia-GPL--3.0--or--later-blue?style=flat-square" alt="Licencia: GPL-3.0-or-later">
  </a>
</p>

<p align="center">
  <a href="README.md">English</a> · <a href="README.pt-BR.md">Português (BR)</a> · <strong>Español</strong>
</p>

---

https://github.com/user-attachments/assets/1a8a9e33-4a92-45e0-a824-d4fa9be8bd66

## Destacados

- **10 formatos de libro + artículos web** — Abre `EPUB`, `PDF`, `TXT`, `MD`, `DOC`, `DOCX`, `MOBI`, `AZW3`, `FB2` y `HTML`, pega o comparte enlaces de artículos web, o busca libros gratuitos de dominio público dentro de la app.
- **Voces neuronales sin conexión** — Amplia selección de motores locales descargables bajo demanda: **Phonon 40M** (multilingüe y dedicado a PT-BR), **Pokka** (Mini y 421M), **MOSS Nano PT-BR**, **ZONOS3-Mini**, **NeuTTS Mini 1**, **Supertonic 2 y 3**, **Pocket TTS 3.3**, **Paradee-8M**, **Tiny-Voca PT-BR**, **KittenTTS 2**, **Piper** y **Android TTS** del dispositivo.
- **Clonación de voz en el dispositivo** — Clona una voz localmente desde una grabación breve con **Pocket TTS 3.3** (con asistente guiado para Hugging Face), **MOSS Nano PT-BR** o **NeuTTS Mini 1**, o importa estilos personalizados de **Supertonic 3** (JSON).
- **Voces en línea opcionales** — **Edge TTS** gratis sin clave, además de **Gemini TTS**, **ElevenLabs**, **Azure Speech** (con contador mensual local de cuota) y servidores **compatibles con OpenAI** (OpenAI, Kokoro-FastAPI, Speaches o cualquier servidor local/LAN `/v1/audio/speech`) con tu propia clave o URL.
- **Lectura guiada y lector completo** — Sigue el texto con resaltado por frase o palabra, alterna entre modo paginado y desplazamiento continuo, personaliza fuentes (incluida **OpenDyslexic**) y colores (HEX + opacidad + comprobación de contraste), prepara capítulos por adelantado y alterna entre lectura guiada y audiolibro conservando tu posición.
- **Pronunciación, frases ignoradas y elenco de personajes** — Enseña la pronunciación de palabras (por libro o en todos) con sugerencias de IA, ignora encabezados o frases repetidas y asigna una voz distinta a cada personaje con IA — tanto en lectura guiada como al generar audiolibros.
- **Conversión completa y reproductor de audiolibros** — Escucha una vista previa del 1.º capítulo antes de convertir, elige un rango de capítulos, guarda perfiles de voz y audio, procesa varios libros en cola en segundo plano, exporta en **MP3**, **TXT** o **video MP4** y escucha con ecualizador, velocidad, tono, temporizador de sueño, controles Bluetooth/Android Auto y widget en la pantalla de inicio.
- **Código abierto, privado y sin anuncios** — Sin cuenta, sin anuncios, sin rastreo y con interfaz en español, portugués e inglés.

---

## Funcionalidades

### Biblioteca, importación y catálogos
- **10 formatos**: `EPUB`, `PDF`, `TXT`, `MD`, `DOC`, `DOCX`, `MOBI`, `AZW3`, `FB2` y `HTML`.
- **Importación desde cualquier lugar**: Elige uno o varios archivos a la vez (con informe de cualquier archivo que no se haya podido importar), comparte archivos, texto o **enlaces de artículos web** desde otras apps, o pega una URL directamente.
- **Catálogos gratuitos integrados**: Busca y descarga obras de dominio público en **Project Gutenberg**, **Internet Archive**, **Wikisource** y **Open Library** (incluso descargas en lote).
- **Pestañas y colecciones**: Filtra por **Todos**, **Leyendo**, **Con audio**, **Leídos**, **Favoritos** e **Historial**, o crea **Colecciones** personalizadas que aparecen como sus propias pestañas.
- **Portadas tipográficas y metadatos**: Portadas automáticas cuando el libro no tiene imagen, edición de metadatos, seguimiento de progreso, búsqueda y ordenación.

### Lector y lectura guiada
- **Toca para escuchar**: Toca cualquier párrafo para iniciar la lectura guiada con resaltado en vivo; mantén pulsado **Párrafo anterior** para repetir la frase actual.
- **Modos de lectura y enfoque**: Alterna entre **modo paginado** y **desplazamiento vertical continuo**, oculta las barras en pantalla completa con una barra compacta de lectura guiada o abre el modo **"Solo leer"** sin voces.
- **Preparación de capítulos y cambio sin perder el punto**: Prepara los próximos capítulos antes de llegar a ellos y alterna entre lectura guiada y audiolibro manteniendo tu posición exacta.
- **Apariencia y accesibilidad**: Temas Claro, Oscuro, Papel y **OLED** (negro puro), colores de lectura personalizados (HEX + opacidad por capa con comprobación de contraste), ajuste de tamaño, interlineado, márgenes, alineación y fuentes **Predeterminada**, **Literata** u **OpenDyslexic**.
- **Marcadores, destacados y herramientas**: Guarda marcadores y destacados en color, expórtalos, **comparte citas como tarjeta**, consulta palabras en el diccionario, busca dentro del libro con vista previa por párrafo y usa el **temporizador de sueño**, que guarda dónde se activó para volver al punto en que te dormiste.

### Pronunciación, frases ignoradas y personajes
- **Diccionario de pronunciación**: Selecciona una palabra (o abre la lista de palabras del párrafo) para enseñar cómo decirla — para **este libro** o **todos los libros** — con opción de **sugerir nombres y términos con IA**.
- **Frases ignoradas (lista negra)**: Omite automáticamente encabezados, pies de página o textos repetidos durante la lectura y la conversión.
- **Voces de los personajes**: Detecta quién habla cada diálogo con IA, asigna voz propia (más ajustes de velocidad, tono y agudos por personaje), escucha una muestra de hasta 3 líneas, alterna entre narrador único y elenco sin perder la configuración y exporta/importa el elenco en JSON. Funciona en lectura guiada y al generar audiolibros.
- **Narración natural**: Tres ritmos de pausa (*Calma*, *Natural*, *Fluida*), niveles de calidad (*Rápida*, *Equilibrada*, *Alta*) y controles finos (tono, suavizado de agudos, expresividad, velocidad).

### Audiolibros, cola y exportación
- **Vista previa y control antes de convertir**: Genera una **vista previa del 1.º capítulo** (y retoma la conversión desde ahí), elige un **rango de capítulos**, comprueba cómo sonarán las sustituciones en el texto y guarda **perfiles de voz y audio** reutilizables.
- **Cola de conversión en segundo plano**: Añade varios libros a una cola persistente (Room + WorkManager), arrastra para reordenar, convierte uno por uno con notificación de progreso o toca **Leer todo** para escuchar la cola en lectura guiada.
- **Reproductor completo de audiolibros**: Controles de velocidad y tono, **ecualizador**, retroceso automático tras pausas, temporizador de sueño con desvanecimiento, navegación por capítulos, controles en pantalla de bloqueo / Bluetooth / relojes / **Android Auto**, ordenación e importación de archivos de audio externos.
- **Exportación flexible**: Exporta audiolibros en **MP3**, el texto del libro en **TXT** o un **video MP4** por capítulo listo para subir.

### Voces, clonación y personalización
- **Selector de voces curado**: Organizado en *Favoritas*, *Tus voces*, *Recomendadas*, *En este dispositivo*, *Más motores* y *En línea*, con muestras de audio, **etiquetas de ritmo medidas en el dispositivo** y el **Comparador de voces** para escuchar varias voces leyendo el mismo fragmento de tu libro a la misma velocidad.
- **Voz por libro y cambio en vivo**: Asigna una voz distinta a cada libro y cambia de voz durante la lectura guiada sin detener la reproducción.
- **Central de descargas**: Descarga, filtra por idioma, verifica y elimina paquetes de voz sin conexión en un solo lugar.
- **Paletas de colores de la app**: Personaliza la paleta de colores de la propia interfaz además de los temas Claro, Oscuro y Papel.

### Estadísticas, atajos y copia de seguridad
- **Estadísticas de lectura y escucha**: Registra minutos leídos y escuchados, libros terminados, racha diaria y gráfico de 7 días; fija una **meta diaria**; comparte como texto o tarjeta de imagen; o pausa el registro cuando quieras.
- **Widget en pantalla de inicio y atajos del icono**: Controla la reproducción desde tu pantalla de inicio y mantén pulsado el icono de la app para ir directo a *Continuar lectura*, *Audiolibros* o *Buscar*.
- **Copia de seguridad y restauración**: Exporta biblioteca, progreso, destacados, pronunciaciones, elenco y ajustes a un archivo ZIP y restaura combinando los datos.
- **Aprendizaje práctico**: Pantalla **Aprender la app** con lecciones interactivas usando un libro de ejemplo, además de un tutorial completo por temas accesible desde cada pantalla.

---

## Voces

### En línea (requieren internet)
- **Edge TTS** (gratis, sin clave):
  - **pt-BR**: Francisca, Antonio
  - **pt-PT**: Raquel
  - **en-US / en-AU**: Ava, Andrew, Emma, Brian, William
  - **fr-FR**: Yvette, Yves
  - **de-DE**: Tanja, Christoph
  - **it-IT**: Diego
  - **ko-KR**: Hyunsu
- **Gemini TTS** (tu clave de Google AI Studio): 29 voces, multilingüe.
- **ElevenLabs** (tu clave de API): 10 voces multilingües listas para usar.
- **Azure Speech** (tu clave y región): 20 voces Neuronales en español, portugués (BR/PT) e inglés, con contador mensual local para seguir la cuota gratuita de 500 000 caracteres.
- **Compatible con OpenAI** (tu URL y clave opcional): Preajustes para **OpenAI**, **Kokoro-FastAPI** y **Speaches**, o cualquier servidor `/v1/audio/speech` (incluidos servidores locales/LAN), con prueba de conexión, detección automática de voces e instrucciones de estilo opcionales.

### Sin conexión (descargables bajo demanda, sin internet tras la descarga)

| Motor | Paquetes y voces | Idiomas | Descarga aprox. | Licencia |
|---|---|---|---|---|
| **Phonon 40M** (Gradium) | Multilingüe (37 voces) · PT-BR dedicado (12 voces) | PT-BR, EN, ES | ~84 MB · ~78 MB | CC BY-NC 4.0 (modelos) / Apache-2.0 (voces) |
| **Pokka** | Mini (23 voces) · 421M (23 voces) | PT-BR, EN, ES | ~157 MB · ~492 MB | Apache-2.0 |
| **MOSS Nano PT-BR** | 4 voces (con clonación de voz) · Iasmin | PT-BR | ~375 MB · ~330 MB | Apache-2.0 |
| **ZONOS3-Mini** (Zyphra) | 22 voces (dispositivos compatibles) | PT-BR, EN, ES | ~1,1 GB | Apache-2.0 |
| **NeuTTS Mini 1** (Neuphonic) | 12 voces (8 PT-BR, 2 EN, 2 ES) + clonación opcional | PT-BR, EN, ES | ~82 MB (+ ~49 MB codificador)* | NeuTTS Open License 1.1 |
| **Supertonic 2 y 3** (ONNX) | V2 (12 voces) · V3 (12 voces, 44,1 kHz, estilos JSON) · V1 EN | V2: 5 idiomas · V3: 31 idiomas | ~300 MB · ~400 MB · ~255 MB | MIT |
| **Pocket TTS 3.3** (Kyutai) | 1 voz fija por idioma + clonación en el dispositivo | PT-BR, EN, ES | ~132 MB / idioma | CC BY 4.0 |
| **Paradee-8M** | PT-BR (Dora, Alex) · EN/ES (Heart, Isabella, Puck, Fable, Alex) | PT-BR, EN, ES | ~17 MB · ~9 MB | Apache-2.0 |
| **Tiny-Voca PT-BR** | Haple (Lívia, Henrique) · SemFence (Camila, Bruno) | PT-BR | ~21 MB c/u | Apache-2.0 / CC BY 4.0 |
| **KittenTTS 2** | Pico (4 voces/idioma) · Nano (4–10 voces/idioma) | PT-BR, EN-US, ES-ES | ~10 MB · ~19–23 MB | Apache-2.0 |
| **Piper** (Sherpa-ONNX) | PT-BR (Cadu, Dii, Edresson, Faber, Jeff, Miro, Razo, Helena), EN-US (Laura, Norman), ES-MX (Claude) | PT-BR, EN-US, ES-MX | ~67–90 MB / voz | MIT / CC BY-NC-SA 4.0 |
| **Android TTS** | Cualquier voz instalada en el dispositivo (Google, Samsung, MultiTTS, etc.) | Idiomas del dispositivo | Gestionado por Android | Términos del proveedor |

*\*NeuTTS Mini 1 descarga su modelo con tu propio token de Hugging Face (tras aceptar la licencia en Hugging Face) o mediante importación local.*

---

## Seguridad y privacidad

- Las claves de API y tokens (Gemini, ElevenLabs, Azure Speech, OpenRouter, Compatible con OpenAI, Hugging Face) se guardan en **EncryptedSharedPreferences** respaldado por Android Keystore — nunca incluidos en copias de seguridad ni en registros.
- Los servicios en línea solo se usan cuando eliges explícitamente una voz en línea, sugerencias con IA, búsqueda en catálogos o descarga de modelos. Las voces sin conexión funcionan 100 % en el dispositivo.
- La integridad de los paquetes de voz descargados se verifica con SHA-256.
- Se permiten servidores compatibles con OpenAI en red local/LAN para despliegues propios; todas las conexiones a la nube usan HTTPS.
- Libros, destacados, pronunciaciones, elenco y estadísticas permanecen únicamente en tu dispositivo. Sin telemetría, sin rastreo, sin anuncios.

---

## Arquitectura

- **MVVM + capas limpias**: `domain/` (reglas de negocio y casos de uso puros), `data/` (repositorios, base de datos Room, preferencias cifradas, copia ZIP), `tts/` (enrutador unificado de TTS y procesos aislados para motores locales), `parser/` (10 lectores de formato + extractor de artículos web), `player/` (servicio de reproducción MediaSession, ecualizador, widget), `service/` (cola de conversión WorkManager) y `ui/` (Activities, ViewModels, diálogos y controladores).
- **Aislamiento de procesos para motores neuronales**: Los motores sin conexión pesados se ejecutan en procesos Android dedicados para liberar memoria limpiamente al cambiar de motor o detener la lectura.

### Tecnologías
- **Kotlin 2.2** · **Android SDK** (minSdk 26 / targetSdk 35) · **Material 3** · **Coroutines** · **ViewModel / LiveData** · **Room** · **WorkManager** · **Media3 / MediaSession**
- **Motores locales de TTS**: **ONNX Runtime**, **Sherpa-ONNX**, **llama.cpp / ggml**, **espeak-ng** + **dizione-ptbr**, runtimes nativos Rust/C (Pokka, ZONOS3-Mini, NeuTTS) y Android `TextToSpeech`
- **Audio y exportación**: **Android MediaCodec / MediaMuxer** (exportación AAC/M4A y video MP4), **LAME MP3**
- **Lectura de documentos**: **PDFBox-Android**, **Jsoup**, **Apache POI / OOXML** y parsers propios de EPUB/MOBI/AZW3/FB2/MD

---

## Instalación y versiones

- Descarga el APK más reciente desde [GitHub Releases](https://github.com/JonJonesBR/LylyReader/releases/latest).
- Requiere **Android 8.0 (API 26) o superior**.
- El comprobador integrado avisa cuando hay una nueva versión estable disponible.

---

## Créditos

LylyReader se apoya en proyectos, modelos y conjuntos de datos abiertos de la comunidad (textos completos de licencias y avisos en [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)):

- **Phonon 40M** — Gradium (`gradium/phonon-voices` y modelos Phonon)
- **Pokka** — Modelos Pokka TTS y runtime nativo
- **MOSS-TTS-Nano y MOSS-Audio-Tokenizer-Nano** — OpenMOSS-Team, además de ajustes finos en PT-BR (`marcosremar2`)
- **ZONOS3-Mini** — Zyphra
- **NeuTTS Mini 1** — Neuphonic (con estilos de voz curados en PT-BR)
- **Supertonic 2 y 3** — Supertone Inc.
- **Pocket TTS 3.3** — Kyutai Labs
- **Paradee-8M** — Modelos Paradee TTS
- **Tiny-Voca PT-BR** — Modelos de voz Haple y SemFence en PT-BR
- **KittenTTS 2** — KittenML
- **Piper y Sherpa-ONNX** — Rhasspy / Piper Voices, k2-fsa / Sherpa-ONNX y autores comunitarios de voces PT-BR (Cadu, Dii, Edresson, Faber, Jeff, Miro, Razo, Helena)
- **espeak-ng y dizione-ptbr** — Fonemización G2P y portugués
- **ONNX Runtime**, **llama.cpp / ggml**, **PDFBox-Android**, **Jsoup**, **OpenDyslexic**, **Literata**, **Project Gutenberg**, **Internet Archive**, **Wikisource** y **Open Library**

---

## Licencia

Licenciado bajo la **GNU General Public License v3.0 o posterior** — consulta [LICENSE](LICENSE), [COPYING.EXCEPTION](COPYING.EXCEPTION) (excepción de enlace para el runtime NeuTTS Mini 1) y [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

### Nombre y logotipo

El nombre **LylyReader** y el logotipo/icono de la aplicación (`ic_launcher*`) no tienen licencia para su reutilización en distribuciones de terceros ni en versiones modificadas. Si haces un fork o redistribuyes este proyecto bajo la GPL, usa otro nombre y otro icono.
