package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.domain.DetectedSpeaker
import com.jonjonesbr.audiobookgen.domain.ParagraphSpeakerSegments
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionResult
import com.jonjonesbr.audiobookgen.domain.SpeakerSegment
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ReproducaoPorFalantesTest {

    private val vozNarrador = "phonon-f1-pt"
    private val vozPersonagem = "phonon-m1-pt"

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun criarAtribuicao(): SpeakerAttributionResult = SpeakerAttributionResult(
        speakers = listOf(
            DetectedSpeaker(id = "joao", name = "João", utteranceCount = 2, voiceId = vozPersonagem)
        ),
        paragraphs = listOf(
            ParagraphSpeakerSegments(
                paragraphIndex = 0,
                segments = listOf(SpeakerSegment("joao", "— Não vou embora!"))
            ),
            ParagraphSpeakerSegments(
                paragraphIndex = 1,
                segments = listOf(
                    SpeakerSegment("joao", "“Eu volto”"),
                    SpeakerSegment("narrator", ", disse João.")
                )
            )
        )
    )

    @Test
    fun reconheceFalaUnicaEMultiSegmentoComVozesAtivas() = runTest {
        val reproducao = criarReproducao(backgroundScope)
        reproducao.definirAtribuicao(criarAtribuicao())

        assertEquals(vozPersonagem, reproducao.vozUnicaDePersonagem(0, vozNarrador))
        assertNull(reproducao.planoMultiVoz(0, vozNarrador))
        assertTrue(reproducao.temFalasDeOutraVoz(0, vozNarrador))

        assertNull(reproducao.vozUnicaDePersonagem(1, vozNarrador))
        assertEquals(2, reproducao.planoMultiVoz(1, vozNarrador)?.size)
        assertTrue(reproducao.temFalasDeOutraVoz(1, vozNarrador))
    }

    @Test
    fun desativarVozesPreservaAtribuicaoEVoltaParaNarrador() = runTest {
        val reproducao = criarReproducao(backgroundScope)
        reproducao.definirAtribuicao(criarAtribuicao())

        reproducao.definirVozesAtivas(false)
        assertFalse(reproducao.vozesEstaoAtivas())
        assertNull(reproducao.planoDoParagrafo(0, vozNarrador))
        assertNull(reproducao.vozUnicaDePersonagem(0, vozNarrador))
        assertNull(reproducao.planoMultiVoz(1, vozNarrador))
        assertFalse(reproducao.temFalasDeOutraVoz(0, vozNarrador))

        reproducao.definirVozesAtivas(true)
        assertTrue(reproducao.vozesEstaoAtivas())
        assertEquals(vozPersonagem, reproducao.vozUnicaDePersonagem(0, vozNarrador))
        assertNotNull(reproducao.planoMultiVoz(1, vozNarrador))
    }

    @Test
    fun consomePrimeiroSegmentoAntecipadoEDisparaUltimoSegmento() = runTest {
        val arquivoPrimeiro = File.createTempFile("seg-0-", ".wav")
        val arquivoSegundo = File.createTempFile("seg-1-", ".wav")
        val synth = mockk<TtsSynthesizer>()
        coEvery { synth.synthesize(", disse João.", vozNarrador, 100) } returns arquivoSegundo.absolutePath

        var ultimoSegmentoRitmo: Int? = null
        var concluiu = false
        val reproducao = criarReproducao(
            scope = backgroundScope,
            criarSintetizador = { synth },
            consumirPrimeiro = { indice, voz, ritmo, texto ->
                if (indice == 1 && voz == vozPersonagem && ritmo == 100 && texto == "“Eu volto”") {
                    PrefetchedAudio(arquivoPrimeiro.absolutePath, voz, ritmo, texto.hashCode())
                } else {
                    null
                }
            },
            aoIniciarUltimo = { ritmo -> ultimoSegmentoRitmo = ritmo },
            aoConcluir = { concluiu = true }
        )
        reproducao.definirAtribuicao(criarAtribuicao())
        val plano = reproducao.planoMultiVoz(1, vozNarrador)!!

        try {
            reproducao.tocar(
                PedidoPorFalantes(
                    segments = plano,
                    paragraphText = "“Eu volto”, disse João.",
                    narratorVoice = vozNarrador,
                    fallbackEngine = "phonon",
                    ritmo = 100,
                    speedVal = 1.0f,
                    paragraphIndex = 1
                )
            )
            coVerify(exactly = 0) { synth.synthesize("“Eu volto”", any(), any()) }
            coVerify(exactly = 1) { synth.synthesize(", disse João.", vozNarrador, 100) }
            assertEquals(100, ultimoSegmentoRitmo)
            assertTrue(concluiu)
        } finally {
            arquivoPrimeiro.delete()
            arquivoSegundo.delete()
        }
    }

    private fun criarReproducao(
        scope: kotlinx.coroutines.CoroutineScope,
        criarSintetizador: (String) -> TtsSynthesizer = { mockk(relaxed = true) },
        consumirPrimeiro: (Int, String, Int, String) -> PrefetchedAudio? = { _, _, _, _ -> null },
        aoIniciarUltimo: (Int) -> Unit = {},
        aoConcluir: () -> Unit = {}
    ): ReproducaoPorFalantes = ReproducaoPorFalantes(
        context = mockk<Context>(relaxed = true),
        coroutineScope = scope,
        callbacks = ReproducaoPorFalantes.Callbacks(
            geracaoAtual = { 1 },
            entrarModoOracoes = {},
            sairModoOracoes = {},
            criarSintetizador = criarSintetizador,
            reproduzirSegmento = { _, aoIniciar ->
                aoIniciar()
                true
            },
            aoIniciarPrimeiroSegmento = {},
            pausaDepoisDoSegmento = { _, _, _, _ -> 0 },
            aoPlanejarPausaFinal = {},
            publicarErro = {},
            aoConcluirParagrafo = aoConcluir,
            consumirPrimeiroSegmento = consumirPrimeiro,
            aoIniciarUltimoSegmento = aoIniciarUltimo
        )
    )
}
