package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.R as MaterialR
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BlacklistStore
import com.jonjonesbr.audiobookgen.data.CacheDeTextoDoLivro
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.util.PythonInicio
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Convite "Ouvir daqui" do modo silencioso, pelo [ReaderRetornoController] (sem tocar na tela de paragrafos):
 * cancelar mantém o silêncio, confirmar abre a guiada no parágrafo tocado, edição pendente bloqueia a troca,
 * girar não inicia player, e a posição de cada livro fica separada. O toque real no parágrafo fica nos
 * instrumentados.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class ConviteOuvirDaquiNoSilencioTest {

    private companion object {
        const val TEMPO_LIMITE_MS = 10_000L
        const val NOME = "livro_convite"

        /** Dez parágrafos em dois capítulos, como em TrocaDeModoNoLeitorTest. */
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
        // Sem Python na JVM: nenhum caminho do Python é necessário para o convite.
        iniciarPythonOriginal = PythonInicio.iniciar
        PythonInicio.iniciar = { throw IllegalStateException("Sem Python na JVM (convite)") }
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
        GuidedPlaybackBridge.manager?.let { it.release(); GuidedPlaybackBridge.deactivate(it) }
        zerarFabricaDeViewModel()
    }

    @Test
    fun toqueSilenciosoMostraOConviteSemIniciarANarracao() {
        val livro = gravarLivroNoCache()
        ActivityScenario.launch<ReaderActivity>(intencaoSilenciosa(livro)).use { scenario ->
            esperarTextoCarregado(scenario)
            scenario.onActivity { controladorDo(it, livro).toqueSilencioso(3) }
            // Snackbar.show() só enfileira: a view aparece depois que a fila da main looper roda.
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { a ->
                val convite = a.findViewById<TextView>(MaterialR.id.snackbar_text)
                assertEquals(a.getString(R.string.leitor_ouvir_aqui), convite?.text?.toString())
                assertNull(shadowOf(a).nextStartedActivity)
                assertNull(GuidedPlaybackBridge.manager)
            }
        }
        verificarSemFalhas()
    }

    @Test
    fun conviteSemAcaoMantemOSilencio() {
        val livro = gravarLivroNoCache()
        ActivityScenario.launch<ReaderActivity>(intencaoSilenciosa(livro)).use { scenario ->
            esperarTextoCarregado(scenario)
            scenario.onActivity { controladorDo(it, livro).toqueSilencioso(3) }
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { a ->
                // Antes do tempo: o convite está na tela.
                assertTrue(a.findViewById<TextView>(MaterialR.id.snackbar_text) != null)
            }
            // LENGTH_LONG do Snackbar: o convite some sozinho, sem ação do usuário.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
            scenario.onActivity { a ->
                // Depois do tempo: o texto saiu da tela (removido ou escondido).
                assertFalse(a.findViewById<TextView>(MaterialR.id.snackbar_text)?.isShown == true)
                assertNull(shadowOf(a).nextStartedActivity)
                assertNull(ShadowToast.getLatestToast())
                assertNull(GuidedPlaybackBridge.manager)
                assertFalse(a.isFinishing)
            }
        }
        verificarSemFalhas()
    }

    @Test
    fun confirmarOConviteAbreAGuiadaNoParagrafoTocado() {
        val livro = gravarLivroNoCache()
        ActivityScenario.launch<ReaderActivity>(intencaoSilenciosa(livro)).use { scenario ->
            esperarTextoCarregado(scenario)
            scenario.onActivity { controladorDo(it, livro).toqueSilencioso(4) }
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { it.findViewById<View>(MaterialR.id.snackbar_action).performClick() }
            scenario.onActivity { a ->
                val pedido = requireNotNull(shadowOf(a).nextStartedActivity) { "A troca devia abrir o Leitor" }
                assertEquals(4, pedido.getIntExtra(EXTRA_INICIO_EXPLICITO, -1))
                assertFalse(pedido.getBooleanExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true))
                assertTrue(pedido.getBooleanExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, false))
                assertTrue(a.isFinishing)
            }
        }
        verificarSemFalhas()
    }

    @Test
    fun edicaoPendenteBloqueiaATrocaComAviso() {
        val livro = gravarLivroNoCache()
        ActivityScenario.launch<ReaderActivity>(intencaoSilenciosa(livro)).use { scenario ->
            esperarTextoCarregado(scenario)
            scenario.onActivity { a ->
                modeloDe(a).atualizarParagrafoEditado(2, "Parágrafo editado antes de trocar de modo.")
                controladorDo(a, livro).toqueSilencioso(4)
            }
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { a ->
                a.findViewById<View>(MaterialR.id.snackbar_action).performClick()
            }
            scenario.onActivity { a ->
                assertNull(shadowOf(a).nextStartedActivity)
                assertFalse(a.isFinishing)
                assertEquals(a.getString(R.string.guia_edicoes_pendentes), ShadowToast.getTextOfLatestToast())
                // A edição continua no ViewModel: nada foi descartado para trocar de modo.
                assertTrue(modeloDe(a).uiState.value.temEdicoes)
            }
        }
        verificarSemFalhas()
    }

    @Test
    fun girarNoSilencioNaoIniciaPlayerNemDuplicaATela() {
        val livro = gravarLivroNoCache()
        ActivityScenario.launch<ReaderActivity>(intencaoSilenciosa(livro)).use { scenario ->
            esperarTextoCarregado(scenario)
            scenario.recreate()
            esperarTextoCarregado(scenario)
            scenario.onActivity { a ->
                assertNull(GuidedPlaybackBridge.manager)
                assertNull(shadowOf(a).nextStartedActivity)
                assertFalse(a.isFinishing)
            }
        }
        verificarSemFalhas()
    }

    private fun intencaoSilenciosa(livro: File): Intent =
        Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

    /**
     * Controlador do convite criado à mão, com os mesmos ViewModel e Activity da tela. Só as lambdas que o convite
     * usa recebem valor; as demais ficam vazias, porque a troca de modo não as chama.
     */
    private fun controladorDo(a: ReaderActivity, livro: File): ReaderRetornoController =
        ReaderRetornoController(
            activity = a,
            viewModel = modeloDe(a),
            somenteLeitura = true,
            callbacks = ReaderRetornoController.Callbacks(
                obterCaminhoArquivo = { livro.absolutePath },
                obterCapitulosSelecionados = { emptySet() },
                consumirEdicoesAdapter = { emptyMap() },
                onRegistrarTrechoTemp = {},
                onExportarTextoLimpo = {},
                onExportarCapitulosPasta = {},
                onCompartilharTrecho = {},
                onBaixarCapitulo = {},
                onBaixarLivro = {},
                onOuvirAudiobook = {},
                onConfigurarVozesPersonagens = {},
                onAbrirMarcacoes = {},
                manager = { null },
                primeiroVisivel = { null },
                total = { TEXTOS.size },
                onAbrirPronuncia = {},
                onAbrirAparencia = {},
                onAbrirSleepTimer = {},
            ),
        )

    /** Espera o texto do livro carregar no ViewModel (a troca de modo precisa dele para editar e confirmar). */
    private fun esperarTextoCarregado(scenario: ActivityScenario<ReaderActivity>) {
        val fim = System.nanoTime() + TEMPO_LIMITE_MS * 1_000_000L
        while (System.nanoTime() < fim) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            var pronto = false
            scenario.onActivity { pronto = modeloDe(it).uiState.value.texto != null }
            if (pronto) return
            Thread.sleep(10)
        }
        fail("Tempo esgotado esperando o texto do livro")
    }

    private fun verificarSemFalhas() {
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /** Grava o livro de teste no cache de texto (sem Python), com as mesmas chaves que o app usa. */
    private fun gravarLivroNoCache(): File {
        // Pasta própria por teste: as chaves de cache e as travas são estáticas.
        val f = File(app.filesDir, "convite/${UUID.randomUUID()}/$NOME.txt")
        f.parentFile?.mkdirs()
        f.writeText(TEXTOS.joinToString("\n\n"))
        val bruto = requireNotNull(CacheDeTextoDoLivro.chaveBruto(app, f.absolutePath)) { "Arquivo do teste ausente" }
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

    private fun modeloDe(a: ReaderActivity): ReaderViewModel = ViewModelProvider(a)[ReaderViewModel::class.java]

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
