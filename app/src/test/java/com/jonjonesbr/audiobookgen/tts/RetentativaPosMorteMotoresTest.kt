package com.jonjonesbr.audiobookgen.tts

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RetentativaPosMorteMotoresTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `Zonos tenta mais uma vez apos morte do processo e falha apos duas mortes`() = runBlocking {
        verificarRetentativa(
            vozId = ZonosVozes.todas.first().voiceId,
            msgMorte = ZonosProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
            criar = { ctx, fn ->
                val engine = ZonosTtsEngine(ctx, validarOverride = { null }, sintetizarNoProcesso = fn, 0L)
                MotorEmTeste(engine::synthesize, engine::ultimoErro)
            },
        )
    }

    @Test
    fun `Pokka tenta mais uma vez apos morte do processo e nao repete em erro comum`() = runBlocking {
        verificarRetentativa(
            vozId = PokkaVozes.todas.first().voiceId,
            msgMorte = PokkaProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
            criar = { ctx, fn ->
                val engine = PokkaTtsEngine(ctx, validarOverride = { null }, sintetizarNoProcesso = fn, 0L)
                MotorEmTeste(engine::synthesize, engine::ultimoErro)
            },
        )
    }

    @Test
    fun `Phonon tenta mais uma vez apos morte do processo e gera silencio sem chamar processo`() = runBlocking {
        verificarRetentativa(
            vozId = PhononVozes.doPacote(PhononVozes.PACOTE_ID).first().voiceId,
            msgMorte = PhononProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
            criar = { ctx, fn ->
                val engine = PhononTtsEngine(ctx, validarOverride = { null }, sintetizarNoProcesso = fn, 0L)
                MotorEmTeste(engine::synthesize, engine::ultimoErro)
            },
        )
    }

    private suspend fun verificarRetentativa(
        vozId: String,
        msgMorte: String,
        criar: (Context, suspend (Context, String, String, File) -> String?) -> MotorEmTeste,
    ) {
        val ctx = ApplicationProvider.getApplicationContext<Context>()

        // 1) Primeira chamada morre, segunda recupera com sucesso.
        val tentativasRecuperacao = AtomicInteger(0)
        val motorRecupera = criar(ctx) { _, _, _, out ->
            if (tentativasRecuperacao.incrementAndGet() == 1) {
                msgMorte
            } else {
                out.writeBytes(SilentWav.bytes(SILENCIO_TESTE_MS))
                null
            }
        }
        val saidaOk = temp.newFile("ok-$vozId.wav")
        val resOk = motorRecupera.sintetizar("Ola mundo", vozId, saidaOk)
        assertTrue(resOk.isSuccess)
        assertNull(motorRecupera.ultimoErro())
        assertEquals(2, tentativasRecuperacao.get())

        // 2) Duas mortes seguidas encerram em falha apos exatamente 2 tentativas.
        val tentativasDuplaMorte = AtomicInteger(0)
        val motorMorreSempre = criar(ctx) { _, _, _, _ ->
            tentativasDuplaMorte.incrementAndGet()
            msgMorte
        }
        val resFalha = motorMorreSempre.sintetizar("Ola mundo", vozId, temp.newFile("morre-$vozId.wav"))
        assertTrue(resFalha.isFailure)
        assertEquals(msgMorte, motorMorreSempre.ultimoErro())
        assertEquals(2, tentativasDuplaMorte.get())

        // 3) Erro comum nao dispara retentativa.
        val tentativasErroComum = AtomicInteger(0)
        val motorErroComum = criar(ctx) { _, _, _, _ ->
            tentativasErroComum.incrementAndGet()
            "falha de entrada"
        }
        val resComum = motorErroComum.sintetizar("Ola mundo", vozId, temp.newFile("erro-$vozId.wav"))
        assertTrue(resComum.isFailure)
        assertEquals("falha de entrada", motorErroComum.ultimoErro())
        assertEquals(1, tentativasErroComum.get())

        // 4) Texto sem fala grava silencio valido sem acionar o processo isolado.
        val chamadasSilencio = AtomicInteger(0)
        val motorSilencio = criar(ctx) { _, _, _, _ ->
            chamadasSilencio.incrementAndGet()
            null
        }
        val saidaSilencio = temp.newFile("silencio-$vozId.wav")
        val resSilencio = motorSilencio.sintetizar("***", vozId, saidaSilencio)
        assertTrue(resSilencio.isSuccess)
        assertEquals(0, chamadasSilencio.get())
        assertTrue(saidaSilencio.length() > CABECALHO_WAV_BYTES)
    }

    private class MotorEmTeste(
        val sintetizar: suspend (String, String, File) -> Result<File>,
        val ultimoErro: () -> String?,
    )

    private companion object {
        const val SILENCIO_TESTE_MS = 100
        const val CABECALHO_WAV_BYTES = 44L
    }
}
