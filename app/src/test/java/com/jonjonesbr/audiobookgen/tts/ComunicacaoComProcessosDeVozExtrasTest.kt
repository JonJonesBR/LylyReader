package com.jonjonesbr.audiobookgen.tts

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

private const val CHAMADAS_SIMULTANEAS = 3
private const val DURACAO_FALSA_MS = 30L

/**
 * Casos do processo isolado que dependem de mais de um motor ou só do NeuTTS (criação de voz).
 * Mesmo contexto falso do teste principal, com as mesmas regras de limpeza.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ComunicacaoComProcessosDeVozExtrasTest {
    private lateinit var servico: ServicoFalso
    private lateinit var contexto: ContextoDeVozFalso

    @Before
    fun preparar() {
        servico = ServicoFalso()
        contexto = ContextoDeVozFalso(
            ApplicationProvider.getApplicationContext<Application>(),
            fabricasDeTodosOsMotores(servico)
        )
    }

    @After
    fun limpar() {
        for (motor in motoresDeTeste()) motor.cliente.desconectarSeOcioso(contexto)
        assertEquals("sobrou vínculo vivo depois do teste", 0, contexto.vivos)
    }

    /** Uma síntese em um motor solta o vínculo ocioso de outro (par Paradee e Phonon). */
    @Test
    fun `sintese em um motor solta o vinculo ocioso de outro`() {
        val paradee = motoresDeTeste().first { it.nome == "Paradee" }
        val phonon = motoresDeTeste().first { it.nome == "Phonon" }
        servico.resposta = { "" }

        assertNull("[Paradee] síntese falhou", sintetizarNoTeste(contexto, paradee))
        assertEquals("[Paradee] vínculo não ficou vivo", 1, contexto.vivosDe(paradee.classe))

        assertNull("[Phonon] síntese falhou", sintetizarNoTeste(contexto, phonon))
        assertEquals("[Paradee] vínculo ocioso não foi solto", 0, contexto.vivosDe(paradee.classe))
        assertEquals("[Phonon] vínculo não ficou vivo", 1, contexto.vivosDe(phonon.classe))
        soltarNoTeste(contexto, phonon)
    }

    /** Duas chamadas ao mesmo tempo no mesmo motor: a segunda espera a primeira terminar. */
    @Test
    fun `chamadas simultaneas no mesmo motor sintetizam uma por vez`() {
        for (motor in motoresDeTeste()) {
            val emCurso = AtomicInteger(0)
            val maximo = AtomicInteger(0)
            servico.resposta = {
                val agora = emCurso.incrementAndGet()
                maximo.accumulateAndGet(agora) { a, b -> maxOf(a, b) }
                Thread.sleep(DURACAO_FALSA_MS)
                emCurso.decrementAndGet()
                ""
            }
            val antes = contexto.vinculosFeitos
            val erros = runBlocking {
                withTimeout(TIMEOUT_DE_TESTE_MS) {
                    List(CHAMADAS_SIMULTANEAS) {
                        async(Dispatchers.IO) { motor.sintetizar(contexto, ARQUIVO_DE_TESTE) }
                    }.awaitAll()
                }
            }
            assertEquals("[${motor.nome}] alguma síntese falhou", emptyList<String>(), erros.filterNotNull())
            assertEquals("[${motor.nome}] sintetizou em paralelo", 1, maximo.get())
            assertEquals("[${motor.nome}] vinculou mais de uma vez", 1, contexto.vinculosFeitos - antes)
            soltarNoTeste(contexto, motor)
        }
    }

    /** Criação de voz é exclusiva do NeuTTS: morte, prefixos WARN/ERR e religação. */
    @Test
    fun `criar voz com morte devolve erro e religa depois`() {
        val motor = motoresDeTeste().first { it.nome == "NeuTTS" }
        servico.respostaVoz = { morrerNoMeio() }
        assertEquals("[NeuTTS] mensagem de morte errada", motor.mensagemMorte, criarVoz().erro)
        assertEquals("[NeuTTS] criação com morte deixou vínculo", 0, contexto.vivosDe(motor.classe))

        servico.respostaVoz = { "" }
        val ok = criarVoz()
        assertNull("[NeuTTS] não religou depois da morte", ok.erro)
        assertEquals("[NeuTTS] acumulou vínculos", 1, contexto.vivosDe(motor.classe))
        soltarNoTeste(contexto, motor)
    }

    @Test
    fun `WARN vira bitmask e ERR vira erro sem prefixo na criacao de voz`() {
        val motor = motoresDeTeste().first { it.nome == "NeuTTS" }
        servico.respostaVoz = { NeuTtsSynthService.PREFIXO_AVISO + "3" }
        val aviso = criarVoz()
        assertNull("[NeuTTS] WARN não é erro", aviso.erro)
        assertEquals("[NeuTTS] bitmask de avisos errada", 3, aviso.avisosBitmask)

        servico.respostaVoz = { NeuTtsSynthService.PREFIXO_ERRO + "falhou aqui" }
        assertEquals("[NeuTTS] ERR saiu com prefixo", "falhou aqui", criarVoz().erro)
        soltarNoTeste(contexto, motor)
    }

    private fun criarVoz(): NeuTtsProcessClient.ResultadoClonagemIpc = runBlocking {
        withTimeout(TIMEOUT_DE_TESTE_MS) {
            NeuTtsProcessClient.createVoice(contexto, File("referencia.wav"), "transcrição", "pt", File("voz.mtv"))
        }
    }
}
