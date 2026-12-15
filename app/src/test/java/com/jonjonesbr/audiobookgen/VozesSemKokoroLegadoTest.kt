package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.tts.KittenVozes
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import com.jonjonesbr.audiobookgen.tts.TinyVocaVozes
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A lista de vozes não pode oferecer nenhuma voz que dependa do bundle Kokoro antigo (~350 MB), que o app não
 * baixa mais: no VoiceDownloadFlow, uma voz "kokoro" sem pacote próprio só mostra "voz indisponível".
 * Cobre no CI o passo "lista de vozes sem Kokoro e baixar outra voz" do teste manual.
 */
class VozesSemKokoroLegadoTest {

    private val vozesKokoro = VoiceCatalog.forVoiceSelection().filter { it.engine == "kokoro" }

    @Test
    fun `toda voz do motor kokoro tem um pacote proprio para baixar`() {
        val presasAoBundleAntigo = vozesKokoro.filterNot { voz ->
            voz.id.contains("::") ||
                ParadeeVozes.ehParadee(voz.id) ||
                TinyVocaVozes.ehTinyVoca(voz.id) ||
                KittenVozes.ehKitten(voz.id)
        }

        assertTrue(
            "vozes que só o bundle Kokoro antigo atenderia: $presasAoBundleAntigo",
            presasAoBundleAntigo.isEmpty()
        )
    }

    @Test
    fun `cada voz de pacote aponta para um pacote registrado que sabe se baixar`() {
        vozesKokoro.forEach { voz ->
            val pacote = VoiceCatalog.pacoteDaVoz(voz.id)
            assertNotNull("a voz ${voz.id} não tem pacote para baixar", pacote)
            assertNotNull("o pacote ${pacote?.id} não sabe se baixar", pacote?.download)
            assertTrue("o pacote ${pacote?.id} não informa o tamanho", (pacote?.tamanhoDownloadMb ?: 0) > 0)
        }
    }

    @Test
    fun `a selecao continua oferecendo vozes de download em portugues`() {
        assertTrue(vozesKokoro.any { it.language == "pt-BR" })
    }
}
