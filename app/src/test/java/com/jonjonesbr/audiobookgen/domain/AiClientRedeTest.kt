package com.jonjonesbr.audiobookgen.domain

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.apoio.ServidorHttpLocal
import com.jonjonesbr.audiobookgen.apoio.ServidorHttpLocal.Resposta
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.system.measureTimeMillis

/**
 * Cliente de IA (formato OpenAI, o do Pollinations e dos serviços próprios) contra um servidor HTTP local.
 * Cobre no CI o passo "cancelar a análise de IA no meio" do teste manual: com o serviço respondendo
 * "limite de uso", o cliente espera 5 s antes de tentar de novo, e cancelar tem de parar essa espera na hora.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AiClientRedeTest {

    private lateinit var contexto: Context
    private lateinit var servidor: ServidorHttpLocal

    @Before
    fun preparar() {
        contexto = ApplicationProvider.getApplicationContext()
        servidor = ServidorHttpLocal()
    }

    @After
    fun encerrar() = servidor.close()

    private fun cliente(chave: String = "") = OpenAiStyleClient(
        endpoint = "${servidor.base}/v1/chat/completions",
        model = "modelo-teste",
        apiKey = chave,
        rotulo = "IA de teste",
        pauseBetweenRequestsMs = 0L,
        context = contexto,
    )

    private fun respostaOpenAi(conteudo: String): Resposta {
        val mensagem = JSONObject().put("role", "assistant").put("content", conteudo)
        val json = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", mensagem)))
        return Resposta(200, json.toString().toByteArray(), mapOf("Content-Type" to "application/json"))
    }

    @Test
    fun `resposta valida devolve o conteudo e manda modelo, prompt e chave`() {
        servidor.rota("/v1/chat/completions") { respostaOpenAi("""{"Ana": "feminino"}""") }

        val texto = runBlocking { cliente(chave = "sk-teste").generate("Quem fala?") }

        assertEquals("""{"Ana": "feminino"}""", texto)
        val pedido = servidor.requisicoes.single()
        assertEquals("POST", pedido.metodo)
        assertEquals("Bearer sk-teste", pedido.cabecalhos["authorization"])
        val corpo = JSONObject(pedido.corpo)
        assertEquals("modelo-teste", corpo.getString("model"))
        assertEquals("Quem fala?", corpo.getJSONArray("messages").getJSONObject(0).getString("content"))
    }

    @Test
    fun `cancelar durante a espera entre tentativas para na hora`() {
        servidor.rota("/v1/chat/completions") { Resposta(429, "limite".toByteArray()) }

        runBlocking {
            val analise = CoroutineScope(Dispatchers.IO).async { cliente().generate("prompt") }
            esperarAte { servidor.vezes("/v1/chat/completions") >= 1 }
            Thread.sleep(PAUSA_PARA_ENTRAR_NA_ESPERA_MS)

            val tempo = measureTimeMillis {
                analise.cancel()
                analise.join()
            }

            assertTrue("cancelar levou $tempo ms; a espera entre tentativas é de 5 s", tempo < LIMITE_CANCELAMENTO_MS)
            assertTrue(analise.isCancelled)
        }
        assertEquals("nenhuma tentativa depois do cancelamento", 1, servidor.vezes("/v1/chat/completions"))
    }

    @Test
    fun `chave recusada falha na hora sem repetir`() {
        servidor.rota("/v1/chat/completions") { Resposta(401, "nao autorizado".toByteArray()) }

        val erro = assertThrows(AiApiException::class.java) { runBlocking { cliente().generate("prompt") } }

        assertTrue(erro.fatal)
        assertEquals(1, servidor.vezes("/v1/chat/completions"))
    }

    @Test
    fun `modelo inexistente falha na hora sem repetir`() {
        servidor.rota("/v1/chat/completions") { Resposta(404, "sem modelo".toByteArray()) }

        val erro = assertThrows(AiApiException::class.java) { runBlocking { cliente().generate("prompt") } }

        assertTrue(erro.fatal)
        assertEquals(1, servidor.vezes("/v1/chat/completions"))
    }

    private fun esperarAte(condicao: () -> Boolean) {
        val limite = System.currentTimeMillis() + ESPERA_MAXIMA_MS
        while (!condicao()) {
            check(System.currentTimeMillis() < limite) { "o cliente não chegou a fazer a requisição" }
            Thread.sleep(PASSO_DA_ESPERA_MS)
        }
    }

    private companion object {
        const val PAUSA_PARA_ENTRAR_NA_ESPERA_MS = 300L
        const val LIMITE_CANCELAMENTO_MS = 2_000L
        const val ESPERA_MAXIMA_MS = 10_000L
        const val PASSO_DA_ESPERA_MS = 20L
    }
}
