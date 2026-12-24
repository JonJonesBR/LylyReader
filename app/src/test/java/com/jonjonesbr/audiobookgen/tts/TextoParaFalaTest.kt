package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Test

/** Registro de uma chamada ao normalizador (no lugar do Python, que não roda no JUnit). */
private data class ChamadaNormalizador(
    val texto: String,
    val idioma: String,
    val numerosSoltos: Boolean,
    val semTravessoes: Boolean
)

/** Normalizador falso que anota cada chamada e responde com [resposta]. */
private fun gravando(
    chamadas: MutableList<ChamadaNormalizador>,
    resposta: (String) -> String
): (String, String, Boolean, Boolean) -> String = { texto, idioma, numerosSoltos, semTravessoes ->
    chamadas += ChamadaNormalizador(texto, idioma, numerosSoltos, semTravessoes)
    resposta(texto)
}

class TextoParaFalaTest {

    @Test
    fun androidNormalizaAntesDeSintetizar() {
        val chamadas = mutableListOf<ChamadaNormalizador>()
        val falado = textoParaFala(
            "O Dr. Lima pagou R$ 15.",
            "pt-BR",
            numerosSoltos = false,
            semTravessoes = false,
            normalizar = gravando(chamadas) { "O doutor Lima pagou quinze reais." }
        )

        assertEquals("O doutor Lima pagou quinze reais.", falado)
        assertEquals(
            ChamadaNormalizador("O Dr. Lima pagou R$ 15.", "pt-BR", numerosSoltos = false, semTravessoes = false),
            chamadas.single()
        )
    }

    @Test
    fun elevenLabsNormalizaAntesDeSintetizar() {
        val chamadas = mutableListOf<ChamadaNormalizador>()
        val falado = textoParaFala(
            "Dr. Watson was 50% sure.",
            "en-US",
            numerosSoltos = false,
            semTravessoes = false,
            normalizar = gravando(chamadas) { "Doctor Watson was fifty percent sure." }
        )
        assertEquals("Doctor Watson was fifty percent sure.", falado)

        // Normalizador vazio para um texto com letras: fala o original, nunca silêncio por engano.
        val vazio = textoParaFala("Dr. Watson", "en-US", numerosSoltos = false, semTravessoes = false) { _, _, _, _ ->
            ""
        }
        assertEquals("Dr. Watson", vazio)
    }

    @Test
    fun kokoroNormalizaAntesDeSintetizar() {
        val chamadas = mutableListOf<ChamadaNormalizador>()
        // Voz Kokoro (não é Piper etc.): o travessão fica, e o idioma é o da própria voz.
        val falado = textoParaFala(
            "— Olá, Dr. Smith.",
            "en-US",
            numerosSoltos = false,
            semTravessoes = false,
            normalizar = gravando(chamadas) { "— Olá, doctor Smith." }
        )

        assertEquals("— Olá, doctor Smith.", falado)
        assertEquals(
            ChamadaNormalizador("— Olá, Dr. Smith.", "en-US", numerosSoltos = false, semTravessoes = false),
            chamadas.single()
        )
    }
}
