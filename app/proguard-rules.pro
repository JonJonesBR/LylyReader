# ──────────────────────────────────────────────────────────────────────────────
# ProGuard / R8 rules for LylyReader
# ──────────────────────────────────────────────────────────────────────────────

# ── Chaquopy (Python bridge) ─────────────────────────────────────────────────
# Chaquopy reflectively loads its runtime classes and needs them intact.
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# OnnxSynthBridge is called from Python via Chaquopy reflection.
-keep class com.jonjonesbr.audiobookgen.tts.OnnxSynthBridge {
    public static *;
}

# KokoroSynthBridge is called from Python via Chaquopy reflection (import por
# nome de pacote totalmente qualificado — minificacao renomeia a classe e quebra
# o import Python com "No module named 'com'", reproduzido em release v1.8.4).
-keep class com.jonjonesbr.audiobookgen.tts.KokoroSynthBridge {
    public static *;
}

# PocketSynthBridge is imported by Python/Chaquopy using its package and class names.
-keep class com.jonjonesbr.audiobookgen.tts.PocketSynthBridge {
    public static *;
}

# PhononSynthBridge (Python/Chaquopy) e AIDL do processo :phonon.
-keep class com.jonjonesbr.audiobookgen.tts.PhononSynthBridge {
    public static *;
}
-keep class com.jonjonesbr.audiobookgen.tts.IPhononSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IPhononSynthService$* { *; }

# AndroidSynthBridge/ElevenLabsSynthBridge: mesmo padrao de import Python via
# Chaquopy que quebrou o KokoroSynthBridge acima (mesma causa raiz, faltavam
# aqui desde antes do ciclo do Kokoro) — sem -keep, o mesmo "No module named
# 'com'" ocorreria nos motores android/elevenlabs no pipeline de conversao em
# release.
-keep class com.jonjonesbr.audiobookgen.tts.AndroidSynthBridge {
    public static *;
}
-keep class com.jonjonesbr.audiobookgen.tts.ElevenLabsSynthBridge {
    public static *;
}
-keep class com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleSynthBridge {
    public static *;
}
-keep class com.jonjonesbr.audiobookgen.tts.AzureSpeechSynthBridge {
    public static *;
}

# ── AIDL (IPC - SupertonicSynthService isolado) ──────────────────────────────
-keep class com.jonjonesbr.audiobookgen.tts.ISupertonicSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.ISupertonicSynthService$* { *; }

# ── Supertonic TTS (JNI / Rust wrapper) ──────────────────────────────────────
-keep class com.brahmadeo.supertonic.tts.** { *; }
-dontwarn com.brahmadeo.supertonic.tts.**

# ── AIDL (IPC - SherpaSynthService isolado, motor Kokoro) ───────────────────
-keep class com.jonjonesbr.audiobookgen.tts.ISherpaSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.ISherpaSynthService$* { *; }

# ── AIDL (IPC - PocketSynthService isolado) ──────────────────────────────────
-keep class com.jonjonesbr.audiobookgen.tts.IPocketSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IPocketSynthService$* { *; }
-keep class com.jonjonesbr.audiobookgen.tts.NativePocketTts { *; }

# ── AIDL e JNI (Paradee, processo :paradee) ──────────────────
-keep class com.jonjonesbr.audiobookgen.tts.IParadeeSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IParadeeSynthService$* { *; }
-keep class com.jonjonesbr.audiobookgen.tts.NativeParadee { *; }
-keep class com.jonjonesbr.audiobookgen.tts.ITinyVocaSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.ITinyVocaSynthService$* { *; }
-keep class com.jonjonesbr.audiobookgen.tts.NativeTinyVoca { *; }
-keep class com.jonjonesbr.audiobookgen.tts.NativeKitten { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IKittenSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IKittenSynthService$* { *; }

# ── Sherpa-ONNX (JNI / motor Kokoro local) ───────────────────────────────────
# As classes de config (OfflineTtsConfig, OfflineTtsKokoroModelConfig, GenerationConfig
# etc.) sao lidas campo a campo via JNI (GetFieldID/GetObjectField) pelo
# libsherpa-onnx-jni.so — minificacao renomeia/remove campos que o R8 acha "nao usados"
# do lado Kotlin e quebra a leitura nativa (SIGABRT: "JNI DETECTED ERROR ... fid == null
# ... OfflineTts.newFromFile"), reproduzido em release (v1.8.3) e ausente em debug.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# ── Phonon TTS (JNA, chamada à libptts_ffi.so) ──────────────────────────────
# JNA carrega as classes e os métodos por reflexão; sem estas regras o R8 quebra a ligação com a biblioteca nativa.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn java.awt.**
# PhononNative (interface JNA e suas classes internas Lib, Result, FrameFn) é lida por reflexão do JNA.
-keep class com.jonjonesbr.audiobookgen.tts.PhononNative { *; }
-keep class com.jonjonesbr.audiobookgen.tts.PhononNative$* { *; }

# ── Pokka (JNA libpokka_ffi.so, Chaquopy bridge e AIDL do processo :pokka) ──
# PokkaNative (interface JNA Lib e as classes internas) é lida por reflexão do JNA.
-keep class com.jonjonesbr.audiobookgen.tts.PokkaSynthBridge { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IPokkaSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IPokkaSynthService$* { *; }
-keep class com.jonjonesbr.audiobookgen.tts.PokkaNative { *; }
-keep class com.jonjonesbr.audiobookgen.tts.PokkaNative$* { *; }

# ── NeuTTS Mini 1 (JNA libneutts.so, Chaquopy bridge e AIDL do processo :neutts) ──
-keep class com.jonjonesbr.audiobookgen.tts.NeuTtsSynthBridge {
    public static *;
}
-keep class com.jonjonesbr.audiobookgen.tts.INeuTtsSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.INeuTtsSynthService$* { *; }
-keep class com.jonjonesbr.audiobookgen.tts.NeuTtsNative { *; }
-keep class com.jonjonesbr.audiobookgen.tts.NeuTtsNative$* { *; }

# MOSS bridge e Binder são chamados por Chaquopy e pelo processo isolado.
-keep class com.jonjonesbr.audiobookgen.tts.MossSynthBridge { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IMossSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IMossSynthService$* { *; }
-keep class com.jonjonesbr.audiobookgen.tts.MossJni { *; }

# ZONOS3-Mini: bridge e Binder chamados por Chaquopy e pelo processo :zonos; ZonosJni é a ponte JNI.
-keep class com.jonjonesbr.audiobookgen.tts.ZonosSynthBridge { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IZonosSynthService { *; }
-keep class com.jonjonesbr.audiobookgen.tts.IZonosSynthService$* { *; }
-keep class com.jonjonesbr.audiobookgen.tts.ZonosJni { *; }

# ── Room Database ────────────────────────────────────────────────────────────
# Room entities and DAOs — annotation processor generates code that uses reflection.
-keep class com.jonjonesbr.audiobookgen.data.QueueItemEntity { *; }
-keep class com.jonjonesbr.audiobookgen.data.QueueItemDao { *; }
-keep class com.jonjonesbr.audiobookgen.data.LylyDatabase { *; }

# ── AndroidX / Jetpack ───────────────────────────────────────────────────────
# WorkManager
-keep class androidx.work.** { *; }
-dontwarn androidx.work.**

# Media3 / ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Security-crypto (EncryptedSharedPreferences)
-keep class androidx.security.crypto.** { *; }
-dontwarn androidx.security.crypto.**

# ── Kotlin Coroutines / Serialization ────────────────────────────────────────
-dontwarn kotlinx.coroutines.**
-keep class kotlinx.coroutines.** { *; }

# ── Native libraries ────────────────────────────────────────────────────────
# Prevent stripping of JNI-registered native methods.
-keepclasseswithmembernames class * {
    native <methods>;
}

# ── Enums (used by Room, QueueStatus, etc.) ──────────────────────────────────
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ── AppWidgetProvider (PlayerWidget - invocado pelo sistema via manifest) ─────
-keep class com.jonjonesbr.audiobookgen.ui.PlayerWidget { *; }

# ── Preserve line numbers for crash reports ──────────────────────────────────
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
# Sem ofuscar nomes: o R8 continua removendo o código sem uso, mas os logs de erro que o usuário compartilha
# (Ajustes › Logs de erro) mostram as classes e métodos reais, sem precisar do mapping de cada versão.
-dontobfuscate

# ── Suppress harmless warnings ───────────────────────────────────────────────
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
