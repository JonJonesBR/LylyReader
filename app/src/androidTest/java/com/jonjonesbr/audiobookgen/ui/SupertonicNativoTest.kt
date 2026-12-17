package com.jonjonesbr.audiobookgen.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.brahmadeo.supertonic.tts.SupertonicTTS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SupertonicNativoTest {
    @Test
    fun carregaBibliotecasEChamaRustSemBaixarModelo() {
        assertTrue(SupertonicTTS.isNativeLoaded())
        // chunkText tem alternativa Kotlin. Chamar o JNI diretamente para detectar falhas de vínculo.
        val dividir = SupertonicTTS::class.java.getDeclaredMethod(
            "nativeChunkText", String::class.java, String::class.java
        )
        dividir.isAccessible = true
        assertEquals("Olá.", dividir.invoke(SupertonicTTS, "Olá.", "pt"))
    }
}
