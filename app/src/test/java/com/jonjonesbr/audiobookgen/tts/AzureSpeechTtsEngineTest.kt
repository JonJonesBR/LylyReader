package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.TextoDaListaDeVozes
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.ocultarSegredos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AzureSpeechTtsEngineTest {

    @Test
    fun validaRegiaoEMontaEndpointOficial() {
        assertTrue(AzureSpeechTtsEngine.regiaoValida("brazilsouth"))
        assertTrue(AzureSpeechTtsEngine.regiaoValida("  EastUS  "))
        assertFalse(AzureSpeechTtsEngine.regiaoValida(""))
        assertFalse(AzureSpeechTtsEngine.regiaoValida("brazil south"))
        assertFalse(AzureSpeechTtsEngine.regiaoValida("https://evil.example/"))

        assertEquals(
            "https://brazilsouth.tts.speech.microsoft.com/cognitiveservices/v1",
            AzureSpeechTtsEngine.endpointParaRegiao("BrazilSouth").getOrThrow()
        )
        assertTrue(AzureSpeechTtsEngine.endpointParaRegiao("").isFailure)
        assertTrue(AzureSpeechTtsEngine.endpointParaRegiao("a/b").isFailure)
    }

    @Test
    fun estaConfiguradoExigeChaveERegiaoValida() {
        assertTrue(AzureSpeechTtsEngine.estaConfigurado("minha-chave", "brazilsouth"))
        assertFalse(AzureSpeechTtsEngine.estaConfigurado("", "brazilsouth"))
        assertFalse(AzureSpeechTtsEngine.estaConfigurado("minha-chave", ""))
        assertFalse(AzureSpeechTtsEngine.estaConfigurado("minha-chave", "regiao invalida"))
    }

    @Test
    fun converteRitmoParaProsodiaComLimites() {
        assertEquals("+0%", AzureSpeechTtsEngine.taxaProsodia(100))
        assertEquals("+25%", AzureSpeechTtsEngine.taxaProsodia(125))
        assertEquals("-20%", AzureSpeechTtsEngine.taxaProsodia(80))
        assertEquals("-50%", AzureSpeechTtsEngine.taxaProsodia(10))
        assertEquals("+100%", AzureSpeechTtsEngine.taxaProsodia(300))
    }

    @Test
    fun extraiIdiomaEMontaSsmlEscapandoXmlEControles() {
        assertEquals("pt-BR", AzureSpeechTtsEngine.idiomaDaVoz("pt-BR-FranciscaNeural"))
        assertEquals("es-MX", AzureSpeechTtsEngine.idiomaDaVoz("es-MX-DaliaNeural"))
        assertEquals("en-US", AzureSpeechTtsEngine.idiomaDaVoz("voz-desconhecida"))

        val ssmlNormal = AzureSpeechTtsEngine.montarSsml(
            "Tom & Jerry <3> \"ok\" 'sim'\u0000",
            "pt-BR-FranciscaNeural",
            100
        )
        assertTrue(ssmlNormal.contains("xml:lang='pt-BR'"))
        assertTrue(ssmlNormal.contains("name='pt-BR-FranciscaNeural'"))
        assertTrue(ssmlNormal.contains("Tom &amp; Jerry &lt;3&gt; &quot;ok&quot; &apos;sim&apos;"))
        assertFalse(ssmlNormal.contains("<prosody"))
        assertFalse(ssmlNormal.contains("\u0000"))

        val ssmlRapido = AzureSpeechTtsEngine.montarSsml("Olá", "pt-BR-AntonioNeural", 115)
        assertTrue(ssmlRapido.contains("<prosody rate='+15%'>Olá</prosody>"))
    }

    @Test
    fun catalogoRotuloEMapeamentoDeErroParaAzure() {
        val vozes = VoiceCatalog.forEngine("azure")
        assertTrue(vozes.isNotEmpty())
        assertTrue(vozes.any { it.id == "azure-pt-BR-FranciscaNeural" && it.language == "pt-BR" })
        assertEquals("azure", VoiceCatalog.effectiveEngine("azure-pt-BR-AntonioNeural", "edge"))
        assertEquals("Azure Speech", TextoDaListaDeVozes.rotuloDoMotor(vozes.first(), "Importada"))

        assertEquals(R.string.erro_tts_azure_recusada, TtsErrorMapper.toUserMessageRes("azure http 401: denied"))
        assertEquals(
            R.string.erro_tts_azure_regiao_invalida,
            TtsErrorMapper.toUserMessageRes("azure regiao invalida")
        )
        assertEquals(R.string.erro_tts_azure_invalida, TtsErrorMapper.toUserMessageRes("azure chave ausente"))
    }

    @Test
    fun ocultarSegredosMascararHeaderSubscriptionKey() {
        val chaveFicticia = "a".repeat(32)
        val limpo = ocultarSegredos("Ocp-Apim-Subscription-Key: $chaveFicticia")
        assertFalse(limpo.contains(chaveFicticia))
        assertEquals("Ocp-Apim-Subscription-Key: ***", limpo)
    }
}
