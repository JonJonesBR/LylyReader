package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MossVozesTest {
    @Test
    fun `vozes demonstrativas tem ids unicos PTBR e respeitam o genero`() {
        val vozes = MossVozes.todas
        assertEquals(5, vozes.size)
        assertEquals(vozes.size, vozes.map { it.voiceId }.toSet().size)
        assertTrue(vozes.all { it.voiceId.startsWith("moss-ptbr-") })
        assertEquals(listOf(true, false, true, false), MossVozes.vozes4.map { it.feminina })
        assertEquals(listOf(1, 2, 3, 4), MossVozes.vozes4.map { it.preset })
        assertEquals(MossVozes.PACOTE_IASMIN, MossVozes.vozesIasmin.single().voiceId)
        assertEquals(MossVozes.PRESET_CONTINUACAO, MossVozes.vozesIasmin.single().preset)
        assertTrue(MossVozes.vozesIasmin.single().feminina)
        assertEquals(MossVozes.PACOTE_ID, MossVozes.pacoteDaVoz("moss-ptbr-1"))
        assertEquals(MossVozes.PACOTE_IASMIN, MossVozes.pacoteDaVoz("moss-ptbr-iasmin"))
    }

    @Test
    fun `reconhece vozes clonadas persistidas e recusa ids externos`() {
        assertTrue(MossVozes.aceita("moss-ptbr-1"))
        assertTrue(MossVozes.aceita("moss-ptbr-4"))
        assertTrue(MossVozes.aceita("moss-ptbr-iasmin"))
        assertTrue(MossVozes.aceita("moss-ptbr-clone-123e4567-e89b-12d3-a456-426614174000"))
        assertTrue(MossCustomVoices.isCustom("moss-ptbr-clone-123e4567-e89b-12d3-a456-426614174000"))
        assertFalse(MossVozes.aceita("moss-ptbr-clone-../../outside"))
        assertFalse(MossCustomVoices.isCustom("moss-ptbr-clone-../../outside"))
        assertFalse(MossVozes.aceita("moss-ptbr-clone-abc123"))
        assertFalse(MossVozes.aceita("pocket-ptbr-rafael"))
        assertFalse(MossVozes.aceita("moss-ptbr-desconhecida"))
    }

    @Test
    fun `converte referencia PCM16 de 3 segundos para PCM48k e rejeita audio curto`() {
        val amostras = ShortArray(24_000 * 3) { (it % Short.MAX_VALUE).toShort() }
        val wav = ByteBuffer.allocate(44 + amostras.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36 + amostras.size * 2).put("WAVE".toByteArray())
        wav.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        wav.putInt(24_000).putInt(48_000).putShort(2).putShort(16)
        wav.put("data".toByteArray()).putInt(amostras.size * 2)
        amostras.forEach { wav.putShort(it) }

        val pcm48k = MossCustomVoices.pcm48kDeReferencia(wav.array())
        assertEquals(48_000 * 3 * 2, pcm48k.size)
        val pcm = ByteBuffer.wrap(pcm48k).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(amostras[0], pcm.short)
        assertEquals(((amostras[0] + amostras[1]) / 2).toShort(), pcm.short)

        val curta = wav.array().copyOf(44 + 24_000 * 2 * 2)
        ByteBuffer.wrap(curta).order(ByteOrder.LITTLE_ENDIAN).putInt(4, curta.size - 8)
        ByteBuffer.wrap(curta).order(ByteOrder.LITTLE_ENDIAN).putInt(40, curta.size - 44)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            MossCustomVoices.pcm48kDeReferencia(curta)
        }
    }
}
