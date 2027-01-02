cmake_minimum_required(VERSION 3.22.1)
project(lyly_pocket_tts LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
get_filename_component(POCKET_REPO_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../../.." ABSOLUTE)
add_compile_options(
    "-ffile-prefix-map=${POCKET_REPO_ROOT}="
    "-fdebug-prefix-map=${POCKET_REPO_ROOT}=")
if(DEFINED ANDROID_NDK)
    add_compile_options(
        "-ffile-prefix-map=${ANDROID_NDK}=<android-ndk>"
        "-fdebug-prefix-map=${ANDROID_NDK}=<android-ndk>")
endif()

set(POCKET_ROOT "${CMAKE_CURRENT_LIST_DIR}/third_party/PocketTTS.cpp")
set(DR_LIBS_ROOT "${CMAKE_CURRENT_LIST_DIR}/third_party/dr_libs")
set(ORT_ROOT "${CMAKE_CURRENT_LIST_DIR}/third_party/onnxruntime/include")
set(ORT_LIBRARY "${CMAKE_CURRENT_LIST_DIR}/../jniLibs/${ANDROID_ABI}/libonnxruntime_supertonic.so")

if(NOT EXISTS "${ORT_LIBRARY}")
    message(FATAL_ERROR "Pocket TTS reuses libonnxruntime_supertonic.so; fetch it before configuring the Android build.")
endif()
if(NOT EXISTS "${ORT_ROOT}/onnxruntime/core/session/onnxruntime_cxx_api.h")
    message(FATAL_ERROR "Pinned ONNX Runtime headers are missing from app/src/main/cpp/third_party/onnxruntime/include.")
endif()

# Keep the native dependency graph deterministic. The ONNX Runtime binary is the same
# 1.26.0 library used by Supertonic; the vendored 1.20 C API headers are backward
# compatible and keep this integration from adding another ~17 MB runtime per ABI.
include(FetchContent)
set(SPM_ENABLE_SHARED OFF CACHE BOOL "" FORCE)
set(SPM_ENABLE_TCMALLOC OFF CACHE BOOL "" FORCE)
set(SPM_PROTOBUF_PROVIDER "internal" CACHE STRING "" FORCE)
set(SPM_ABSL_PROVIDER "internal" CACHE STRING "" FORCE)
set(SPM_ENABLE_NFKC_COMPILE OFF CACHE BOOL "" FORCE)
FetchContent_Declare(
    sentencepiece
    URL https://github.com/google/sentencepiece/archive/refs/tags/v0.2.1.tar.gz
    URL_HASH SHA256=c1a59e9259c9653ad0ade653dadff074cd31f0a6ff2a11316f67bee4189a8f1b
)
FetchContent_GetProperties(sentencepiece)
if(NOT sentencepiece_POPULATED)
    FetchContent_Populate(sentencepiece)
    add_subdirectory(
        "${sentencepiece_SOURCE_DIR}"
        "${sentencepiece_BINARY_DIR}"
        EXCLUDE_FROM_ALL
    )
endif()

if(TARGET sentencepiece-static)
    target_compile_options(sentencepiece-static PRIVATE -w)
endif()
foreach(spm_tool spm_decode spm_encode spm_export_vocab spm_normalize spm_train)
    if(TARGET ${spm_tool})
        target_link_libraries(${spm_tool} log)
    endif()
endforeach()

add_library(pockettts_jni SHARED
    "${POCKET_ROOT}/pocket_tts.cpp"
    "pocket_jni.cpp"
)
target_compile_definitions(pockettts_jni PRIVATE PTT_SHARED_LIB)
target_compile_options(pockettts_jni PRIVATE
    -fvisibility=hidden -fvisibility-inlines-hidden $<$<NOT:$<CONFIG:Debug>>:-O3;-fno-math-errno>)
target_include_directories(pockettts_jni PRIVATE
    "${ORT_ROOT}"
    "${ORT_ROOT}/onnxruntime/core/session"
    "${sentencepiece_SOURCE_DIR}/src"
    "${DR_LIBS_ROOT}"
)
target_link_libraries(pockettts_jni PRIVATE
    "${ORT_LIBRARY}"
    sentencepiece-static
    log
    android
)
target_link_options(pockettts_jni PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")

# Paradee (fonemizador espeak-ng 1.52.0 + ORT). Só o código-fonte é baixado: sem add_subdirectory,
# porque o CMake upstream baixa sonic, inclui CTest e executa binário do host.
FetchContent_Declare(
    espeakng
    URL https://github.com/espeak-ng/espeak-ng/archive/refs/tags/1.52.0.tar.gz
    URL_HASH SHA256=bb4338102ff3b49a81423da8a1a158b420124b055b60fa76cfb4b18677130a23
)
FetchContent_GetProperties(espeakng)
if(NOT espeakng_POPULATED)
    FetchContent_Populate(espeakng)
endif()

# config.h equivalente ao config.h.in upstream (as macros que os fontes usam; ARCH_BIG e
# PLATFORM_POSIX já vêm de speech.h).
set(ESPEAK_CONFIG_DIR "${CMAKE_CURRENT_BINARY_DIR}/espeak-config")
file(MAKE_DIRECTORY "${ESPEAK_CONFIG_DIR}")
file(WRITE "${ESPEAK_CONFIG_DIR}/config.h"
"#define HAVE_MKSTEMP 1
#define USE_ASYNC 0
#define USE_KLATT 0
#define USE_LIBPCAUDIO 0
#define USE_LIBSONIC 0
#define USE_MBROLA 0
#define USE_SPEECHPLAYER 0
#define PACKAGE_VERSION \"1.52.0\"
")

set(ESPEAK_LIB_DIR "${espeakng_SOURCE_DIR}/src/libespeak-ng")
set(ESPEAK_UCD_DIR "${espeakng_SOURCE_DIR}/src/ucd-tools/src")
add_library(espeak_ng_paradee STATIC
    "${ESPEAK_LIB_DIR}/common.c"
    "${ESPEAK_LIB_DIR}/mnemonics.c"
    "${ESPEAK_LIB_DIR}/error.c"
    "${ESPEAK_LIB_DIR}/ieee80.c"
    "${ESPEAK_LIB_DIR}/compiledata.c"
    "${ESPEAK_LIB_DIR}/compiledict.c"
    "${ESPEAK_LIB_DIR}/dictionary.c"
    "${ESPEAK_LIB_DIR}/encoding.c"
    "${ESPEAK_LIB_DIR}/intonation.c"
    "${ESPEAK_LIB_DIR}/langopts.c"
    "${ESPEAK_LIB_DIR}/numbers.c"
    "${ESPEAK_LIB_DIR}/phoneme.c"
    "${ESPEAK_LIB_DIR}/phonemelist.c"
    "${ESPEAK_LIB_DIR}/readclause.c"
    "${ESPEAK_LIB_DIR}/setlengths.c"
    "${ESPEAK_LIB_DIR}/soundicon.c"
    "${ESPEAK_LIB_DIR}/spect.c"
    "${ESPEAK_LIB_DIR}/ssml.c"
    "${ESPEAK_LIB_DIR}/synthdata.c"
    "${ESPEAK_LIB_DIR}/synthesize.c"
    "${ESPEAK_LIB_DIR}/tr_languages.c"
    "${ESPEAK_LIB_DIR}/translate.c"
    "${ESPEAK_LIB_DIR}/translateword.c"
    "${ESPEAK_LIB_DIR}/voices.c"
    "${ESPEAK_LIB_DIR}/wavegen.c"
    "${ESPEAK_LIB_DIR}/speech.c"
    "${ESPEAK_LIB_DIR}/espeak_api.c"
    "${ESPEAK_UCD_DIR}/case.c"
    "${ESPEAK_UCD_DIR}/categories.c"
    "${ESPEAK_UCD_DIR}/ctype.c"
    "${ESPEAK_UCD_DIR}/proplist.c"
    "${ESPEAK_UCD_DIR}/scripts.c"
    "${ESPEAK_UCD_DIR}/tostring.c"
)
target_include_directories(espeak_ng_paradee
    PRIVATE
        "${ESPEAK_CONFIG_DIR}"
        "${ESPEAK_LIB_DIR}"
        "${ESPEAK_UCD_DIR}/include"
        "${espeakng_SOURCE_DIR}/src/include/compat"
    PUBLIC
        "${espeakng_SOURCE_DIR}/src/include"
)
target_compile_definitions(espeak_ng_paradee PRIVATE
    "LIBESPEAK_NG_EXPORT=1"
    "PATH_ESPEAK_DATA=\"/nonexistent\""
)
target_compile_options(espeak_ng_paradee PRIVATE
    -fvisibility=hidden -fwrapv -w $<$<NOT:$<CONFIG:Debug>>:-O3;-fno-math-errno>)
set_target_properties(espeak_ng_paradee PROPERTIES POSITION_INDEPENDENT_CODE ON)
target_link_libraries(espeak_ng_paradee PRIVATE m)

add_library(paradee_jni SHARED
    "paradee_jni.cpp"
)
target_include_directories(paradee_jni PRIVATE
    "${ORT_ROOT}"
    "${ORT_ROOT}/onnxruntime/core/session"
)
target_link_libraries(paradee_jni PRIVATE
    "${ORT_LIBRARY}"
    espeak_ng_paradee
    log
)
# Inline/templates dos headers do ORT e do libc++ ficam ocultos; o JNIEXPORT segue exportado.
target_compile_options(paradee_jni PRIVATE
    -fvisibility=hidden -fvisibility-inlines-hidden $<$<NOT:$<CONFIG:Debug>>:-O3;-fno-math-errno>)
# Nenhum símbolo do espeak/ucd sai exportado pela .so: só as funções JNI de NativeParadee.
target_link_options(paradee_jni PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")

add_library(tinyvoca_jni SHARED
    "tinyvoca_jni.cpp"
)
target_include_directories(tinyvoca_jni PRIVATE
    "${ORT_ROOT}"
    "${ORT_ROOT}/onnxruntime/core/session"
)
target_link_libraries(tinyvoca_jni PRIVATE
    "${ORT_LIBRARY}"
    espeak_ng_paradee
    log
)
target_compile_options(tinyvoca_jni PRIVATE
    -fvisibility=hidden -fvisibility-inlines-hidden $<$<NOT:$<CONFIG:Debug>>:-O3;-fno-math-errno>)
target_link_options(tinyvoca_jni PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")

add_library(kitten_jni SHARED
    "kitten_jni.cpp"
)
target_include_directories(kitten_jni PRIVATE
    "${ORT_ROOT}"
    "${ORT_ROOT}/onnxruntime/core/session"
)
target_link_libraries(kitten_jni PRIVATE
    "${ORT_LIBRARY}"
    espeak_ng_paradee
    log
)
target_compile_options(kitten_jni PRIVATE
    -fvisibility=hidden -fvisibility-inlines-hidden $<$<NOT:$<CONFIG:Debug>>:-O3;-fno-math-errno>)
target_link_options(kitten_jni PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")

# MOSS usa o mesmo SentencePiece e ORT do Pocket, em processo próprio.
add_library(moss_jni SHARED "moss_jni.cpp")
target_include_directories(moss_jni PRIVATE
    "${ORT_ROOT}/onnxruntime/core/session"
    "${sentencepiece_SOURCE_DIR}/src")
target_link_libraries(moss_jni PRIVATE "${ORT_LIBRARY}" sentencepiece-static log android)
target_compile_options(moss_jni PRIVATE
    -fvisibility=hidden -fvisibility-inlines-hidden $<$<NOT:$<CONFIG:Debug>>:-O3;-fno-math-errno>)
target_link_options(moss_jni PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")

# ZONOS3-Mini (third_party/zonos3, ver LEIAME.md) sobre o ggml, só na CPU. As rotinas do ggml usam dotprod e fp16 do
# ARMv8.2; o app pergunta a ZonosJni.supported() antes de oferecer o motor. Fora do arm64-v8a só essa pergunta existe.
add_library(zonos_jni SHARED "zonos_jni.cpp")
target_link_options(zonos_jni PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")
if(ANDROID_ABI STREQUAL "arm64-v8a")
    FetchContent_Declare(
        ggml
        URL https://github.com/ggml-org/ggml/archive/a05c9922613c6a2230dbb1d0de679519ecafb4f0.tar.gz
        URL_HASH SHA256=c36f8ae9c99cf933839aff890db7af1ae73baf8d2b34d6cfb7b4c4b030b1be9e
    )
    FetchContent_Declare(
        nlohmann_json
        URL https://github.com/nlohmann/json/releases/download/v3.11.3/json.hpp
        URL_HASH SHA256=9bea4c8066ef4a1c206b2be5a36302f8926f7fdc6087af5d20b417d0cf103ea6
        DOWNLOAD_NO_EXTRACT TRUE
    )
    FetchContent_GetProperties(ggml)
    if(NOT ggml_POPULATED)
        FetchContent_Populate(ggml)
        set(BUILD_SHARED_LIBS OFF)
        set(GGML_NATIVE OFF)
        set(GGML_OPENMP OFF)
        set(GGML_CCACHE OFF)
        set(GGML_BUILD_TESTS OFF)
        set(GGML_BUILD_EXAMPLES OFF)
        set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16")
        add_subdirectory("${ggml_SOURCE_DIR}" "${ggml_BINARY_DIR}" EXCLUDE_FROM_ALL)
        # -O3 também no Debug: sem otimização, o APK de teste falaria muitas vezes mais devagar que o publicado.
        foreach(alvo ggml ggml-base ggml-cpu)
            target_compile_options(${alvo} PRIVATE -O3)
        endforeach()
    endif()
    FetchContent_GetProperties(nlohmann_json)
    if(NOT nlohmann_json_POPULATED)
        FetchContent_Populate(nlohmann_json)
    endif()

    # Os registros JSON do projeto original entram na biblioteca como vetores de bytes.
    set(ZONOS3_ROOT "${CMAKE_CURRENT_LIST_DIR}/third_party/zonos3")
    set(ZONOS3_REGISTROS "${CMAKE_CURRENT_BINARY_DIR}/zonos3")
    foreach(registro generation short_text)
        set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${ZONOS3_ROOT}/registros/${registro}.json")
        file(READ "${ZONOS3_ROOT}/registros/${registro}.json" hex HEX)
        string(REGEX REPLACE "([0-9a-f][0-9a-f])" "0x\\1," hex "${hex}")
        set(simbolo "zonos3_${registro}_json")
        string(REPLACE "_" "-" cabecalho "${simbolo}.h")
        file(WRITE "${ZONOS3_REGISTROS}/${cabecalho}"
            "#include <cstddef>\nstatic const unsigned char ${simbolo}[] = {${hex}};\n"
            "static const size_t ${simbolo}_len = sizeof(${simbolo});\n")
    endforeach()

    file(GLOB ZONOS3_FONTES CONFIGURE_DEPENDS "${ZONOS3_ROOT}/src/*.cpp" "${CMAKE_CURRENT_LIST_DIR}/zonos/*.cpp")
    target_sources(zonos_jni PRIVATE ${ZONOS3_FONTES})
    target_include_directories(zonos_jni PRIVATE
        "${CMAKE_CURRENT_LIST_DIR}/zonos"
        "${ZONOS3_ROOT}"
        "${ZONOS3_ROOT}/src"
        "${ZONOS3_REGISTROS}"
        "${nlohmann_json_SOURCE_DIR}"
        "${ggml_SOURCE_DIR}/src")
    target_link_libraries(zonos_jni PRIVATE ggml log)
    target_compile_options(zonos_jni PRIVATE
        -fvisibility=hidden -fvisibility-inlines-hidden -O3 -fno-math-errno)
endif()
