package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TrocaDeModeloEmRamTest {

    @Test
    fun `Pokka reaproveita mesmo pacote e fecha o anterior antes de abrir outro`() {
        val eventos = mutableListOf<String>()
        val gerenciador = GerenciadorModeloPokka { pasta ->
            eventos += "open:$pasta"
            PokkaFalso(pasta, eventos)
        }
        assertFalse(gerenciador.temModeloCarregado)

        val mini1 = gerenciador.obter(PokkaVozes.PACOTE_MINI) { "mini-v1" }
        val mini2 = gerenciador.obter(PokkaVozes.PACOTE_MINI) { "mini-v1" }
        assertSame(mini1, mini2)
        assertTrue(gerenciador.temModeloCarregado)

        gerenciador.obter(PokkaVozes.PACOTE_421M) { "421m-v1" }
        gerenciador.liberar()
        assertFalse(gerenciador.temModeloCarregado)

        assertEquals(
            listOf("open:mini-v1", "close:mini-v1", "open:421m-v1", "close:421m-v1"),
            eventos,
        )
    }

    @Test
    fun `Phonon reaproveita modelo ao trocar idioma e fecha anterior ao trocar pacote`() {
        val eventos = mutableListOf<String>()
        val gerenciador = GerenciadorModeloPhonon { pasta, idioma ->
            eventos += "open:$pasta:$idioma"
            PhononFalso(pasta, eventos)
        }
        val vozPtMulti = PhononVozes.doPacote(PhononVozes.PACOTE_ID).first { it.idioma == "pt" }
        val vozEnMulti = PhononVozes.doPacote(PhononVozes.PACOTE_ID).first { it.idioma == "en" }
        val vozPtExclusivo = PhononVozes.doPacote(PhononVozes.PACOTE_PT).first()

        val primeiro = gerenciador.preparar(vozPtMulti) { it }
        val mesmo = gerenciador.preparar(vozPtMulti) { it }
        assertSame(primeiro, mesmo)

        // Trocar de idioma no mesmo pacote não recarrega o modelo e reaplica a voz.
        val aindaMesmo = gerenciador.preparar(vozEnMulti) { it }
        assertSame(primeiro, aindaMesmo)

        // Trocar de pacote fecha o 40m antes de abrir o 40m-pt.
        gerenciador.preparar(vozPtExclusivo) { it }
        gerenciador.liberar()
        assertFalse(gerenciador.temModeloCarregado)

        assertEquals(
            listOf(
                "open:${PhononVozes.PACOTE_ID}:pt",
                "seed:${PhononVozes.PACOTE_ID}:0",
                "voice:${PhononVozes.PACOTE_ID}:${vozPtMulti.hashId}",
                "lang:${PhononVozes.PACOTE_ID}:en",
                "voice:${PhononVozes.PACOTE_ID}:${vozEnMulti.hashId}",
                "close:${PhononVozes.PACOTE_ID}",
                "open:${PhononVozes.PACOTE_PT}:pt",
                "seed:${PhononVozes.PACOTE_PT}:0",
                "voice:${PhononVozes.PACOTE_PT}:${vozPtExclusivo.hashId}",
                "close:${PhononVozes.PACOTE_PT}",
            ),
            eventos,
        )
    }

    private class PokkaFalso(
        private val id: String,
        private val eventos: MutableList<String>,
    ) : PokkaModelo {
        override fun sintetizarParaWav(
            texto: String,
            idioma: String,
            variedade: String?,
            voz: FloatArray,
            destino: File,
        ): Boolean = true

        override fun close() {
            eventos += "close:$id"
        }
    }

    private class PhononFalso(
        private val id: String,
        private val eventos: MutableList<String>,
    ) : PhononModelo {
        override fun setVoice(name: String) {
            eventos += "voice:$id:$name"
        }

        override fun setLanguage(lang: String) {
            eventos += "lang:$id:$lang"
        }

        override fun setSeed(seed: Long) {
            eventos += "seed:$id:$seed"
        }

        override fun sintetizar(text: String, onAudio: (FloatArray, Int) -> Boolean) = Unit

        override fun close() {
            eventos += "close:$id"
        }
    }
}
