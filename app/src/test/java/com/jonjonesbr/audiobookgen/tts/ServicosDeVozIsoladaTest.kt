package com.jonjonesbr.audiobookgen.tts

import android.app.Application
import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration

private const val VOZ_INEXISTENTE = "voz_inexistente"
private const val TEXTO_TESTE = "teste"
private const val SAIDA_TESTE = "/tmp/nao_usado.wav"
private const val TEMPERATURA_TESTE = 0.7f
private const val ATRASO_TESTE_MS = 1_000L
private const val ESPERA_AVANCO_TESTE_MS = 5_000L
private const val TEXTO_PADRAO_FALSO = "erro na síntese falso"

/** Serviço de teste sobre a base: o "modelo" é um booleano e não há biblioteca nativa. */
internal class ServicoFalsoDeVoz(
    descartar: Boolean = false,
) : ServicoDeVozIsolada(NOTIF_FALSA, ATRASO_TESTE_MS, descartar, TEXTO_PADRAO_FALSO) {
    var modeloCarregado = false
    var liberacoes = 0

    override val nomeParaLog = "ServicoFalsoDeVoz"

    override fun onBind(intent: Intent?): IBinder = Binder()

    override fun temModeloCarregado(): Boolean = modeloCarregado

    override fun liberarModelo() {
        modeloCarregado = false
        liberacoes++
    }

    /** Entrada de teste para a síntese falsa. */
    fun rodar(bloco: () -> String): String = executar(false, "teste", bloco = bloco)

    /** Entrada de teste para o pré-aquecimento sem primeiro plano. */
    fun rodarPreAquecimento(bloco: () -> String): String =
        executar(false, "pre-aquecimento", entrarEmPrimeiroPlano = false, bloco = bloco)

    private companion object {
        const val NOTIF_FALSA = 2099
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ServicosDeVozIsoladaTest {

    @Test
    fun `pocket com voz desconhecida devolve texto de erro sem excecao`() {
        val servico = criar(PocketSynthService::class.java)
        val retorno = (servico.onBind(Intent()) as IPocketSynthService).synthesize(
            TEXTO_TESTE, VOZ_INEXISTENTE, SAIDA_TESTE, 1, TEMPERATURA_TESTE, 1, false
        )
        assertEquals("voz Pocket não reconhecida: $VOZ_INEXISTENTE", retorno)
        servico.onDestroy()
    }

    @Test
    fun `paradee com voz desconhecida devolve texto de erro sem excecao`() {
        val servico = criar(ParadeeSynthService::class.java)
        val retorno = (servico.onBind(Intent()) as IParadeeSynthService).synthesize(
            TEXTO_TESTE, VOZ_INEXISTENTE, SAIDA_TESTE, 1f, false
        )
        assertTrue(retorno.isNotEmpty())
        servico.onDestroy()
    }

    @Test
    fun `phonon com voz desconhecida devolve texto de erro sem excecao`() {
        val servico = criar(PhononSynthService::class.java)
        val retorno = (servico.onBind(Intent()) as IPhononSynthService).synthesize(
            TEXTO_TESTE, VOZ_INEXISTENTE, SAIDA_TESTE, false
        )
        assertTrue(retorno.isNotEmpty())
        servico.onDestroy()
    }

    @Test
    fun `zonos com voz desconhecida devolve texto de erro sem excecao`() {
        val servico = criar(ZonosSynthService::class.java)
        val retorno = (servico.onBind(Intent()) as IZonosSynthService).synthesize(
            TEXTO_TESTE, VOZ_INEXISTENTE, SAIDA_TESTE, false
        )
        assertTrue(retorno.isNotEmpty())
        servico.onDestroy()
    }

    @Test
    fun `pokka com voz desconhecida devolve texto de erro sem excecao`() {
        val servico = criar(PokkaSynthService::class.java)
        val retorno = (servico.onBind(Intent()) as IPokkaSynthService).synthesize(
            TEXTO_TESTE, VOZ_INEXISTENTE, SAIDA_TESTE, false
        )
        assertTrue(retorno.isNotEmpty())
        servico.onDestroy()
    }

    @Test
    fun `moss com voz desconhecida devolve texto de erro sem excecao`() {
        val servico = criar(MossSynthService::class.java)
        val retorno = (servico.onBind(Intent()) as IMossSynthService).synthesize(
            TEXTO_TESTE, VOZ_INEXISTENTE, SAIDA_TESTE, false
        )
        assertTrue(retorno.isNotEmpty())
        servico.onDestroy()
    }

    @Test
    fun `neutts com voz desconhecida devolve texto de erro com prefixo`() {
        val servico = criar(NeuTtsSynthService::class.java)
        val retorno = (servico.onBind(Intent()) as INeuTtsSynthService).synthesize(
            TEXTO_TESTE, VOZ_INEXISTENTE, SAIDA_TESTE, false
        )
        assertTrue(retorno.startsWith(NeuTtsSynthService.PREFIXO_ERRO))
        assertTrue(retorno.length > NeuTtsSynthService.PREFIXO_ERRO.length)
        servico.onDestroy()
    }

    @Test
    fun `tinyvoca com voz desconhecida devolve texto de erro sem excecao`() {
        val servico = criar(TinyVocaSynthService::class.java)
        val retorno = (servico.onBind(Intent()) as ITinyVocaSynthService).synthesize(
            TEXTO_TESTE, VOZ_INEXISTENTE, SAIDA_TESTE, 1f, false
        )
        assertTrue(retorno.isNotEmpty())
        servico.onDestroy()
    }

    @Test
    fun `kitten com voz desconhecida devolve texto de erro sem excecao`() {
        val servico = criar(KittenSynthService::class.java)
        val retorno = (servico.onBind(Intent()) as IKittenSynthService).synthesize(
            TEXTO_TESTE, VOZ_INEXISTENTE, SAIDA_TESTE, 1f, false
        )
        assertTrue(retorno.isNotEmpty())
        servico.onDestroy()
    }

    @Test
    fun `onTimeout sai do primeiro plano nos servicos de voz`() {
        val servico = criar(PocketSynthService::class.java)
        servico.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertTrue(shadowOf(servico).isForegroundStopped)
        servico.onDestroy()
    }

    @Test
    fun `pressao de memoria e onDestroy sem modelo nao lancam em nenhum servico`() {
        val classes: List<Class<out Service>> = listOf(
            PocketSynthService::class.java,
            ParadeeSynthService::class.java,
            PhononSynthService::class.java,
            MossSynthService::class.java,
            ZonosSynthService::class.java,
            PokkaSynthService::class.java,
            NeuTtsSynthService::class.java,
            TinyVocaSynthService::class.java,
            KittenSynthService::class.java,
        )
        for (classe in classes) {
            val servico = criar(classe)
            servico.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            servico.onLowMemory()
            servico.onDestroy()
        }
    }

    @Test
    fun `erro inesperado com descarte ligado libera o modelo`() {
        val servico = servicoFalso(descartar = true)
        servico.modeloCarregado = true

        val retorno = servico.rodar { throw IllegalStateException("falhou") }

        assertEquals("falhou", retorno)
        assertEquals(1, servico.liberacoes)
    }

    @Test
    fun `erro inesperado com descarte desligado nao libera o modelo`() {
        val servico = servicoFalso(descartar = false)
        servico.modeloCarregado = true

        val retorno = servico.rodar { throw IllegalStateException("falhou") }

        assertEquals("falhou", retorno)
        assertEquals(0, servico.liberacoes)
        assertTrue(servico.modeloCarregado)
    }

    @Test
    fun `erro esperado com mensagem vazia ou nula nunca vira texto vazio`() {
        val servico = servicoFalso()

        assertEquals(TEXTO_PADRAO_FALSO, servico.rodar { throw ErroDeSintese("") })
        assertNotEquals("", servico.rodar { throw IllegalStateException() })
    }

    @Test
    fun `sucesso devolve vazio e so agenda o alivio com modelo carregado`() {
        val semModelo = servicoFalso()
        assertEquals("", semModelo.rodar { "" })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ESPERA_AVANCO_TESTE_MS))
        assertEquals(0, semModelo.liberacoes)

        val comModelo = servicoFalso()
        comModelo.modeloCarregado = true
        assertEquals("", comModelo.rodar { "" })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ESPERA_AVANCO_TESTE_MS))
        assertEquals(1, comModelo.liberacoes)
    }

    @Test
    fun `pressao de memoria durante uma sintese nao libera o modelo`() {
        val servico = servicoFalso()
        servico.modeloCarregado = true
        var liberacoesDurante = -1

        val retorno = servico.rodar {
            servico.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            servico.onLowMemory()
            liberacoesDurante = servico.liberacoes
            ""
        }

        assertEquals("", retorno)
        assertEquals(0, liberacoesDurante)
        assertEquals(0, servico.liberacoes)
    }

    @Test
    fun `preAquecer com voz desconhecida devolve erro sem primeiro plano em todos os servicos`() {
        val chamadas: List<Pair<Service, () -> String>> = listOf(
            criar(SherpaSynthService::class.java).let { s ->
                s to { (s.onBind(Intent()) as ISherpaSynthService).preAquecer(VOZ_INEXISTENTE) }
            },
            criar(PocketSynthService::class.java).let { s ->
                s to {
                    (s.onBind(Intent()) as IPocketSynthService).preAquecer(VOZ_INEXISTENTE, 1, TEMPERATURA_TESTE, 1)
                }
            },
            criar(ParadeeSynthService::class.java).let { s ->
                s to { (s.onBind(Intent()) as IParadeeSynthService).preAquecer(VOZ_INEXISTENTE) }
            },
            criar(PhononSynthService::class.java).let { s ->
                s to { (s.onBind(Intent()) as IPhononSynthService).preAquecer(VOZ_INEXISTENTE) }
            },
            criar(MossSynthService::class.java).let { s ->
                s to { (s.onBind(Intent()) as IMossSynthService).preAquecer(VOZ_INEXISTENTE) }
            },
            criar(ZonosSynthService::class.java).let { s ->
                s to { (s.onBind(Intent()) as IZonosSynthService).preAquecer(VOZ_INEXISTENTE) }
            },
            criar(PokkaSynthService::class.java).let { s ->
                s to { (s.onBind(Intent()) as IPokkaSynthService).preAquecer(VOZ_INEXISTENTE) }
            },
            criar(NeuTtsSynthService::class.java).let { s ->
                s to { (s.onBind(Intent()) as INeuTtsSynthService).preAquecer(VOZ_INEXISTENTE) }
            },
            criar(TinyVocaSynthService::class.java).let { s ->
                s to { (s.onBind(Intent()) as ITinyVocaSynthService).preAquecer(VOZ_INEXISTENTE) }
            },
            criar(KittenSynthService::class.java).let { s ->
                s to { (s.onBind(Intent()) as IKittenSynthService).preAquecer(VOZ_INEXISTENTE) }
            },
        )
        for ((servico, chamar) in chamadas) {
            val retorno = chamar()
            assertTrue("${servico.javaClass.simpleName} deveria devolver erro", retorno.isNotEmpty())
            if (servico is NeuTtsSynthService) {
                assertTrue(retorno.startsWith(NeuTtsSynthService.PREFIXO_ERRO))
            }
            assertNull(
                "${servico.javaClass.simpleName} não deve entrar em primeiro plano no pré-aquecimento",
                shadowOf(servico).lastForegroundNotification,
            )
            servico.onDestroy()
        }
    }

    @Test
    fun `preAquecimento nao entra em primeiro plano e agenda alivio com modelo carregado`() {
        val servico = servicoFalso()
        servico.modeloCarregado = true

        assertEquals("", servico.rodarPreAquecimento { "" })
        assertNull(shadowOf(servico).lastForegroundNotification)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ESPERA_AVANCO_TESTE_MS))
        assertEquals(1, servico.liberacoes)
    }

    /** O serviço falso ligado a um contexto, como o sistema faz com os de verdade. */
    private fun servicoFalso(descartar: Boolean = false): ServicoFalsoDeVoz =
        ServiceController.of(ServicoFalsoDeVoz(descartar), null).create().get()

    private fun <T : Service> criar(classe: Class<T>): T = Robolectric.buildService(classe).create().get()
}
