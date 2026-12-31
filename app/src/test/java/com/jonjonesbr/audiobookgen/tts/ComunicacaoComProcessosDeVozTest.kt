package com.jonjonesbr.audiobookgen.tts

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Conversa do app com cada processo isolado de voz, pela API pública dos clientes.
 * Roda por motor (laço) para o mesmo teste valer para todos; a mensagem de falha diz qual motor.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ComunicacaoComProcessosDeVozTest {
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

    @Test
    fun `duas sinteses seguidas com sucesso usam um unico vinculo`() {
        for (motor in motoresDeTeste()) {
            servico.resposta = { "" }
            val antes = contexto.vinculosFeitos
            assertNull("[${motor.nome}] primeira síntese deveria dar sucesso", sintetizarNoTeste(contexto, motor))
            assertNull("[${motor.nome}] segunda síntese deveria dar sucesso", sintetizarNoTeste(contexto, motor))
            assertEquals("[${motor.nome}] vinculou mais de uma vez", 1, contexto.vinculosFeitos - antes)
            assertEquals("[${motor.nome}] vínculo não ficou vivo", 1, contexto.vivosDe(motor.classe))
            soltarNoTeste(contexto, motor)
        }
    }

    @Test
    fun `erro do servico chega sem prefixo e o vinculo e mantido`() {
        for (motor in motoresDeTeste()) {
            servico.resposta = { prefixoDeErroDo(motor) + "falhou aqui" }
            assertEquals("[${motor.nome}] erro saiu diferente", "falhou aqui", sintetizarNoTeste(contexto, motor))
            assertEquals("[${motor.nome}] erro derrubou o vínculo", 1, contexto.vivosDe(motor.classe))
            soltarNoTeste(contexto, motor)
        }
    }

    @Test
    fun `morte no meio da sintese devolve a mensagem, desfaz o vinculo e religa com binder novo`() {
        for (motor in motoresDeTeste()) {
            servico.resposta = { morrerNoMeio() }
            val antes = contexto.vinculosFeitos
            val mensagem = sintetizarNoTeste(contexto, motor)
            assertEquals("[${motor.nome}] mensagem de morte errada", motor.mensagemMorte, mensagem)
            assertEquals("[${motor.nome}] vínculo morto não foi desfeito", 0, contexto.vivosDe(motor.classe))

            servico.resposta = { "" }
            assertNull("[${motor.nome}] não religou depois da morte", sintetizarNoTeste(contexto, motor))
            assertEquals("[${motor.nome}] não religou com binder novo", 2, contexto.vinculosFeitos - antes)
            assertEquals("[${motor.nome}] acumulou vínculos", 1, contexto.vivosDe(motor.classe))
            soltarNoTeste(contexto, motor)
        }
    }

    @Test
    fun `queda do processo desfaz o vinculo e a proxima sintese religa`() {
        for (motor in motoresDeTeste()) {
            servico.resposta = { "" }
            assertNull("[${motor.nome}] primeira síntese falhou", sintetizarNoTeste(contexto, motor))
            contexto.simularQueda(motor.classe, morrendoVinculo = false)
            assertEquals("[${motor.nome}] queda não desfez o vínculo", 0, contexto.vivosDe(motor.classe))
            assertNull("[${motor.nome}] não religou depois da queda", sintetizarNoTeste(contexto, motor))
            assertEquals("[${motor.nome}] acumulou vínculos depois da queda", 1, contexto.vivosDe(motor.classe))
            soltarNoTeste(contexto, motor)
        }
    }

    @Test
    fun `vinculo morto por binding died e desfeito e a proxima sintese religa`() {
        for (motor in motoresDeTeste()) {
            servico.resposta = { "" }
            assertNull("[${motor.nome}] primeira síntese falhou", sintetizarNoTeste(contexto, motor))
            contexto.simularQueda(motor.classe, morrendoVinculo = true)
            assertEquals("[${motor.nome}] binding died não desfez o vínculo", 0, contexto.vivosDe(motor.classe))
            assertNull("[${motor.nome}] não religou depois do binding died", sintetizarNoTeste(contexto, motor))
            assertEquals("[${motor.nome}] acumulou vínculos depois do binding died", 1, contexto.vivosDe(motor.classe))
            soltarNoTeste(contexto, motor)
        }
    }

    @Test
    fun `bind recusado devolve erro e a tentativa seguinte funciona`() {
        for (motor in motoresDeTeste()) {
            servico.resposta = { "" }
            contexto.recusarBind = true
            val erro = sintetizarNoTeste(contexto, motor)
            assertTrue("[${motor.nome}] bind recusado deveria devolver erro", !erro.isNullOrBlank())
            assertEquals("[${motor.nome}] bind recusado deixou vínculo", 0, contexto.vivosDe(motor.classe))

            contexto.recusarBind = false
            assertNull("[${motor.nome}] tentativa seguinte falhou", sintetizarNoTeste(contexto, motor))
            assertEquals("[${motor.nome}] vínculo não ficou vivo", 1, contexto.vivosDe(motor.classe))
            soltarNoTeste(contexto, motor)
        }
    }

    @Test
    fun `desconectar com sintese em andamento nao desfaz o vinculo e depois da sintese desfaz`() {
        for (motor in motoresDeTeste()) {
            val entrou = CountDownLatch(1)
            val liberar = CountDownLatch(1)
            servico.resposta = {
                entrou.countDown()
                liberar.await(TIMEOUT_DE_TESTE_MS, TimeUnit.MILLISECONDS)
                ""
            }
            runBlocking {
                val emAndamento = async(Dispatchers.IO) { motor.sintetizar(contexto, ARQUIVO_DE_TESTE) }
                val comecou = entrou.await(TIMEOUT_DE_TESTE_MS, TimeUnit.MILLISECONDS)
                assertTrue("[${motor.nome}] síntese não começou", comecou)

                motor.cliente.desconectarSeOcioso(contexto)
                assertEquals("[${motor.nome}] soltou vínculo em uso", 1, contexto.vivosDe(motor.classe))

                liberar.countDown()
                val resultado = withTimeout(TIMEOUT_DE_TESTE_MS) { emAndamento.await() }
                assertNull("[${motor.nome}] síntese em andamento falhou", resultado)
            }
            motor.cliente.desconectarSeOcioso(contexto)
            assertEquals("[${motor.nome}] não desfez depois da síntese", 0, contexto.vivosDe(motor.classe))
        }
    }
}
