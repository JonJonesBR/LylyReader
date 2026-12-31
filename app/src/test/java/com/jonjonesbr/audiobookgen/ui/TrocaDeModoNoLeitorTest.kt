package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BlacklistStore
import com.jonjonesbr.audiobookgen.data.CacheDeTextoDoLivro
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PlayerState
import com.jonjonesbr.audiobookgen.domain.ReaderUiState
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.service.GuidedPlayerManager
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import com.jonjonesbr.audiobookgen.util.PythonInicio
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Troca do modo silencioso para a guiada (toque em "Ouvir daqui"): o parágrafo pedido vale só quando existe no texto;
 * se não existir, a leitura volta ao ponto salvo. Abre o Leitor direto com as extras que o [ReaderRetornoController]
 * manda, sem tocar na Snackbar. Os cenários de silêncio, rotação e foco ficam nos instrumentados.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class TrocaDeModoNoLeitorTest {

    private companion object {
        const val TEMPO_LIMITE_MS = 10_000L
        const val NOME = "livro_troca"

        /** Dez parágrafos em dois capítulos (0 a 4 e 5 a 9), para testar o início pedido nas bordas. */
        val TEXTOS: List<String> = (0 until 10).map { i ->
            "Parágrafo ${i + 1} do livro de teste. A chuva caiu sobre a vila " +
                "e os barcos voltaram ao porto antes do fim da tarde."
        }
    }

    private lateinit var app: Application
    private lateinit var iniciarPythonOriginal: (Context) -> Unit
    private var handlerOriginal: Thread.UncaughtExceptionHandler? = null
    private val falhas = CopyOnWriteArrayList<Throwable>()

    @Before
    fun setUp() {
        // Antes de qualquer Activity: a fábrica de ViewModels guarda o Application do teste anterior.
        zerarFabricaDeViewModel()
        app = ApplicationProvider.getApplicationContext()
        // Sem Python na JVM: todo caminho do Python desiste sozinho.
        iniciarPythonOriginal = PythonInicio.iniciar
        PythonInicio.iniciar = { throw IllegalStateException("Sem Python na JVM (troca de modo)") }
        shadowOf(app).declareComponentUnbindable(ComponentName(app, AudioPlayerService::class.java))
        handlerOriginal = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> falhas.add(e) }
        AppPrefs(app).readerBarraDeCima = "SEMPRE"
        AppPrefs(app).readerBarraDeBaixo = "SEMPRE"
    }

    @After
    fun tearDown() {
        PythonInicio.iniciar = iniciarPythonOriginal
        Thread.setDefaultUncaughtExceptionHandler(handlerOriginal)
        // A costura e a ponte da guiada são estáticas: não podem vazar para o próximo teste.
        TtsSynthesizer.substitutoParaTestes = null
        PlayerStateHolder.update(PlayerState())
        GuidedPlaybackBridge.manager?.let { it.release(); GuidedPlaybackBridge.deactivate(it) }
        zerarFabricaDeViewModel()
    }

    @Test
    fun ouvirDaquiComecaNoParagrafoPedidoENaoNoSalvo() {
        val livro = gravarLivroNoCache()
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, TEXTOS.size)
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera() }
        val intent = intencaoDaTroca(livro, pedido = 5)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "guiada no parágrafo pedido (5)") { _ ->
                GuidedPlaybackBridge.manager?.state?.value?.index == 5
            }
        }
        verificarSemFalhas()
    }

    @Test
    fun ultimoParagrafoEAceitoComoPedido() {
        val livro = gravarLivroNoCache()
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, TEXTOS.size)
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera() }
        val intent = intencaoDaTroca(livro, pedido = TEXTOS.lastIndex)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "guiada no último parágrafo") { _ ->
                GuidedPlaybackBridge.manager?.state?.value?.index == TEXTOS.lastIndex
            }
        }
        verificarSemFalhas()
    }

    @Test
    fun pedidoForaDoTextoCaiNoPontoSalvo() {
        // Índice que não existe neste texto (ex.: a tela de origem tinha outro livro): a leitura não é invertida nem
        // começa em posição inventada; volta ao salvo.
        val livro = gravarLivroNoCache()
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, TEXTOS.size)
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera() }
        val intent = intencaoDaTroca(livro, pedido = TEXTOS.size + 30)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "guiada no parágrafo salvo (2)") { _ ->
                GuidedPlaybackBridge.manager?.state?.value?.index == 2
            }
        }
        verificarSemFalhas()
    }

    @Test
    fun girarAntesDoPrimeiroSomMantemOInicioNoParagrafoPedido() {
        val livro = gravarLivroNoCache()
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, TEXTOS.size)
        val controle = abrirComInicioDecidido(livro, pedido = 5)
        val managerAntigo = managerDe(controle.get())

        controle.recreate()

        esperarNaTela(controle, "guiada no parágrafo pedido (5) depois do giro") {
            GuidedPlaybackBridge.manager?.state?.value?.index == 5
        }
        assertEquals("a leitura começou antes do giro", -1, managerAntigo?.state?.value?.index)
        // Já começou: outro giro não repete o início.
        controle.recreate()
        esperarNaTela(controle, "guiada segue no mesmo parágrafo") {
            GuidedPlaybackBridge.manager?.state?.value?.index == 5
        }
        assertFalse(controle.get().intent.hasExtra(EXTRA_INICIO_EXPLICITO))
        // Leitura fechada pela pessoa: girar não a traz de volta.
        managerDe(controle.get())?.stop()
        controle.recreate()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals("o giro reabriu a leitura fechada", -1, managerDe(controle.get())?.state?.value?.index)
        controle.pause().stop().destroy()
        verificarSemFalhas()
    }

    @Test
    fun sairAntesDoPrimeiroSomGuardaAPosicaoEComecaAoVoltar() {
        val livro = gravarLivroNoCache()
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, TEXTOS.size)
        val controle = abrirComInicioDecidido(livro, pedido = null)

        controle.pause().stop()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals("a leitura começou em segundo plano", -1, managerDe(controle.get())?.state?.value?.index)
        assertEquals("a posição salva se perdeu", 2, AppPrefs(app).posicaoLeitura(livro.absolutePath, -1))

        controle.start().resume()
        esperarNaTela(controle, "guiada no parágrafo salvo (2) ao voltar") {
            GuidedPlaybackBridge.manager?.state?.value?.index == 2
        }
        controle.pause().stop().destroy()
        verificarSemFalhas()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // com a altura real do texto, os dez parágrafos não cabem na tela
    fun audioTrocadoAntesDeVoltarNaoComecaMasGuardaAPosicao() {
        val livro = gravarLivroNoCache()
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, TEXTOS.size)
        val controle = abrirComInicioDecidido(livro, pedido = null)

        controle.pause().stop()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        PlayerStateHolder.update(PlayerState(caminho = "/outro.mp3"))
        controle.start().resume()
        esperarNaTela(controle, "lista no parágrafo salvo (2)") { a ->
            (listaDe(a).layoutManager as LinearLayoutManager).findFirstVisibleItemPosition() == 2
        }
        assertEquals("a leitura começou", -1, managerDe(controle.get())?.state?.value?.index)

        controle.pause().stop()
        assertEquals("a posição salva se perdeu", 2, AppPrefs(app).posicaoLeitura(livro.absolutePath, -1))
        controle.destroy()
        verificarSemFalhas()
    }

    /**
     * Leitor com o texto na tela, a lista no topo e o "Continuar" já decidido, mas sem a leitura ter começado: a main
     * looper não anda depois da decisão, então o começo segue na fila dela.
     */
    private fun abrirComInicioDecidido(livro: File, pedido: Int?): ActivityController<ReaderActivity> {
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera() }
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
        val controle = Robolectric.buildActivity(ReaderActivity::class.java, intent).setup()
        esperarNaTela(controle, "texto limpo na tela") { a ->
            modeloDe(a).uiState.value.textoLimpo != null && listaDe(a).childCount > 0
        }
        listaDe(controle.get()).scrollToPosition(0)
        shadowOf(Looper.getMainLooper()).idle()

        val tela = controle.get()
        tela.intent.putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, true)
        pedido?.let { tela.intent.putExtra(EXTRA_INICIO_EXPLICITO, it) }
        ReaderActivity::class.java.getDeclaredMethod("atualizarUI", ReaderUiState::class.java)
            .apply { isAccessible = true }
            .invoke(tela, modeloDe(tela).uiState.value)
        val decidido = ReaderActivity::class.java.getDeclaredField("continuarGuiadaTriggered")
            .apply { isAccessible = true }
            .getBoolean(tela)
        assertTrue("o Continuar não foi decidido", decidido)
        assertEquals("a leitura já começou", -1, managerDe(tela)?.state?.value?.index)
        return controle
    }

    private fun listaDe(a: ReaderActivity): RecyclerView = a.findViewById(R.id.recyclerViewParagrafos)

    private fun modeloDe(a: ReaderActivity): ReaderViewModel = ViewModelProvider(a)[ReaderViewModel::class.java]

    private fun managerDe(a: ReaderActivity): GuidedPlayerManager? =
        // A sessão foi para o ReaderSessaoGuiadaController; a Activity só tem o getter.
        ReaderActivity::class.java.getDeclaredMethod("getGuidedPlayerManager")
            .apply { isAccessible = true }
            .invoke(a) as GuidedPlayerManager?

    private fun esperarNaTela(
        controle: ActivityController<ReaderActivity>,
        descricao: String,
        condicao: (ReaderActivity) -> Boolean,
    ) {
        val fim = System.nanoTime() + TEMPO_LIMITE_MS * 1_000_000L
        while (System.nanoTime() < fim) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            if (condicao(controle.get())) return
            Thread.sleep(10)
        }
        fail("Tempo esgotado esperando: $descricao")
    }

    private fun intencaoDaTroca(livro: File, pedido: Int): Intent =
        Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, true)
            .putExtra(EXTRA_INICIO_EXPLICITO, pedido)

    /** Voz que nunca termina: a guiada fica parada no parágrafo narrado, sem avançar. */
    private fun vozQueEspera(): TtsSynthesizer = object : TtsSynthesizer {
        override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
            awaitCancellation()
        }
    }

    private fun verificarSemFalhas() {
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /**
     * Espera a condição deixando a main looper andar.
      * Falha logo se o Leitor mostrar erro, e ao estourar o tempo limite.
     */
    private fun esperarAte(
        scenario: ActivityScenario<ReaderActivity>,
        descricao: String,
        condicao: (ReaderActivity) -> Boolean,
    ) {
        val fim = System.nanoTime() + TEMPO_LIMITE_MS * 1_000_000L
        while (System.nanoTime() < fim) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            var pronto = false
            scenario.onActivity { a ->
                if (a.findViewById<View>(R.id.layoutReaderErro).visibility == View.VISIBLE) {
                    fail("Leitor mostrou erro: ${a.findViewById<TextView>(R.id.tvReaderErro).text}")
                }
                pronto = condicao(a)
            }
            if (pronto) return
            Thread.sleep(10)
        }
        fail("Tempo esgotado esperando: $descricao")
    }

    /** Grava o livro de teste no cache de texto (sem Python), com as mesmas chaves que o app usa. */
    private fun gravarLivroNoCache(): File {
        // Pasta própria por teste: as chaves de cache e as travas são estáticas.
        val f = File(app.filesDir, "troca/${UUID.randomUUID()}/$NOME.txt")
        f.parentFile?.mkdirs()
        f.writeText(TEXTOS.joinToString("\n\n"))
        val bruto = requireNotNull(CacheDeTextoDoLivro.chaveBruto(f.absolutePath)) { "Arquivo do teste ausente" }
        val limpo = CacheDeTextoDoLivro.chaveLimpo(
            bruto,
            "txt",
            Locale.getDefault().language,
            BlacklistStore(app).load(),
        )
        val texto = livroDeTeste()
        CacheDeTextoDoLivro.gravar(app, bruto, texto)
        CacheDeTextoDoLivro.gravar(app, limpo, texto, removidas = 0)
        assertEquals(texto, CacheDeTextoDoLivro.ler(app, bruto))
        return f
    }

    /** Dois capítulos: o primeiro com os cinco primeiros parágrafos, o segundo com o resto. */
    private fun livroDeTeste(): TextoExtraido {
        val metade = TEXTOS.size / 2
        var offset = 0
        val paragrafos = TEXTOS.mapIndexed { indice, texto ->
            Paragrafo(texto = texto, charOffset = offset, indiceCapitulo = if (indice < metade) 0 else 1)
                .also { offset += texto.length + 2 }
        }
        return TextoExtraido(
            capitulos = listOf(
                Capitulo("Capítulo 1", 0, metade - 1),
                Capitulo("Capítulo 2", metade, TEXTOS.size - 1),
            ),
            paragrafos = paragrafos,
            totalChars = offset,
        )
    }

    /** Zera o singleton estático de `AndroidViewModelFactory` (ver ReaderActivitySmokeTest). */
    private fun zerarFabricaDeViewModel() {
        val tipo = ViewModelProvider.AndroidViewModelFactory::class.java
        tipo.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == tipo }
            .forEach { campo ->
                campo.isAccessible = true
                campo.set(null, null)
            }
    }
}
