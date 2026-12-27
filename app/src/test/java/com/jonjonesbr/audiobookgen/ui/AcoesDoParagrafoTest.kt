package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.descendants
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BlacklistStore
import com.jonjonesbr.audiobookgen.data.BookmarkStore
import com.jonjonesbr.audiobookgen.data.CacheDeTextoDoLivro
import com.jonjonesbr.audiobookgen.data.HighlightStore
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.util.PythonInicio
import com.jonjonesbr.audiobookgen.util.palavrasDoTexto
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Folha de ações do parágrafo no "Ler sem áudio": cada ação vale para o parágrafo tocado, e só abrir ou cancelar
 * não muda nada. O "Ouvir daqui" fica em [ConviteOuvirDaquiNoSilencioTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class AcoesDoParagrafoTest {

    private companion object {
        const val TEMPO_LIMITE_MS = 10_000L
        const val NOME = "livro_acoes"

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
    private val palavrasEscolhidas = mutableListOf<String>()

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
    fun marcadorVaiSoNoParagrafoTocadoMesmoComOutroNoTopo() = comLeitor { scenario, livro, controlador ->
        tocar(scenario, controlador, 4, R.id.itemParagrafoMarcador)
        assertEquals(listOf(4), marcadores(livro))

        scenario.onActivity { controlador.toqueSilencioso(4) }
        ocioso()
        scenario.onActivity { a ->
            assertEquals(a.getString(R.string.leitor_remover_marcador), rotulo(R.id.itemParagrafoMarcador))
        }
        clicar(scenario, R.id.itemParagrafoMarcador)
        assertEquals(emptyList<Int>(), marcadores(livro))
    }

    @Test
    fun copiarLevaOTextoExatoDoParagrafo() = comLeitor { scenario, _, controlador ->
        tocar(scenario, controlador, 4, R.id.itemParagrafoCopiar)
        scenario.onActivity { a ->
            val area = a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(TEXTOS[4], area.primaryClip?.getItemAt(0)?.text?.toString())
        }
    }

    @Test
    fun destacarGravaOParagrafoInteiro() = comLeitor { scenario, livro, controlador ->
        tocar(scenario, controlador, 4, R.id.itemParagrafoDestacar)
        scenario.onActivity {
            val dialogo = ShadowDialog.getLatestDialog() as AlertDialog
            dialogo.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
        ocioso()
        val destaque = HighlightStore.listarPara(app, livro.absolutePath).single()
        assertEquals(4, destaque.indiceParagrafo)
        assertEquals(0, destaque.inicio)
        assertEquals(TEXTOS[4].length, destaque.fim)
    }

    @Test
    fun pronunciaMostraAsPalavrasDoParagrafoECancelarNaoGeraAudio() = comLeitor { scenario, _, controlador ->
        tocar(scenario, controlador, 4, R.id.itemParagrafoPronuncia)
        scenario.onActivity { a ->
            // Mesmo nome da barra de seleção: a folha não toca nada, abre o ajuste de pronúncia.
            assertEquals(a.getString(R.string.menu_pronuncia), rotulo(R.id.itemParagrafoPronuncia))
            val dialogo = dialogoAberto()
            val palavras = chips(dialogo).map { chip -> chip.text.toString() }
            assertEquals(palavrasDoTexto(TEXTOS[4]), palavras)
            dialogo.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        }
        ocioso()
        assertTrue(palavrasEscolhidas.isEmpty())
        assertNull(GuidedPlaybackBridge.manager)
    }

    @Test
    fun tocarNumaPalavraFechaEAbreAPronunciaDela() = comLeitor { scenario, _, controlador ->
        tocar(scenario, controlador, 4, R.id.itemParagrafoPronuncia)
        lateinit var dialogo: AlertDialog
        scenario.onActivity {
            dialogo = dialogoAberto()
            chips(dialogo).first { chip -> chip.text.toString() == "chuva" }.performClick()
        }
        ocioso()
        assertFalse(dialogo.isShowing)
        assertEquals(listOf("chuva"), palavrasEscolhidas)
        assertNull(GuidedPlaybackBridge.manager)
    }

    @Test
    fun ouvirNaFraseUsaEdicaoAtualSemFecharNemSalvar() = comLeitor { scenario, livro, _ ->
        scenario.onActivity { a ->
            val ouvidos = mutableListOf<String>()
            val fluxo = OuvirNoFluxo({ ouvidos.add(it) }, {}, "A chuva caiu.")
            PronunciationDialog.show(a, "chuva", livro.absolutePath, onOuvir = fluxo)
            val dialogo = dialogoAberto()
            val views = (requireNotNull(dialogo.window).decorView as ViewGroup).descendants
            val campo = views.filterIsInstance<EditText>().last()
            campo.setText("xuva")
            views.filterIsInstance<TextView>().first {
                it.text.toString() == a.getString(R.string.pron_listen_sentence)
            }.performClick()
            dialogo.getButton(DialogInterface.BUTTON_NEUTRAL).performClick()
            assertEquals(listOf("A xuva caiu.", "xuva"), ouvidos)
            assertTrue(dialogo.isShowing)
            dialogo.cancel()
            assertNull(PronunciationDialog.dicionarioEfetivo(a, livro.absolutePath).find("chuva"))
        }
    }

    @Test
    fun revisaoOuveFraseOriginalEDepoisORascunhoSemGravarAoCancelar() = comLeitor { scenario, livro, _ ->
        scenario.onActivity { a ->
            val ouvidos = mutableListOf<String>()
            val fluxo = OuvirNoFluxo({ ouvidos.add(it) }, {}, "A chuva caiu.", revisao = true)
            PronunciationDialog.show(a, "chuva", livro.absolutePath, onOuvir = fluxo)
            val dialogo = dialogoAberto()
            val views = (requireNotNull(dialogo.window).decorView as ViewGroup).descendants
            val ouvir = dialogo.getButton(DialogInterface.BUTTON_NEUTRAL)
            ouvir.performClick()
            views.filterIsInstance<EditText>().last().setText("xuva")
            ouvir.performClick()
            assertEquals(listOf("A chuva caiu.", "A xuva caiu."), ouvidos)
            dialogo.cancel()
            assertNull(PronunciationDialog.dicionarioEfetivo(a, livro.absolutePath).find("chuva"))
        }
    }

    @Test
    fun botaoDoDialogoDePalavrasAbreODicionario() = comLeitor { scenario, _, controlador ->
        tocar(scenario, controlador, 4, R.id.itemParagrafoPronuncia)
        lateinit var palavras: AlertDialog
        scenario.onActivity {
            palavras = dialogoAberto()
            palavras.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
        ocioso()
        scenario.onActivity {
            val dicionario = dialogoAberto()
            assertTrue(dicionario !== palavras)
            dicionario.cancel()
        }
        ocioso()
        assertNull(GuidedPlaybackBridge.manager)
    }

    @Test
    fun entrarEmEdicaoFechaODialogoDePalavras() = comLeitor { scenario, _, controlador ->
        tocar(scenario, controlador, 4, R.id.itemParagrafoPronuncia)
        lateinit var dialogo: AlertDialog
        scenario.onActivity {
            dialogo = dialogoAberto()
            modeloDe(it).ativarModoEdicao()
        }
        ocioso()
        assertFalse(dialogo.isShowing)
    }

    @Test
    fun abrirECancelarNaoMudaNada() = comLeitor { scenario, livro, controlador ->
        scenario.onActivity { a ->
            (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).clearPrimaryClip()
            controlador.toqueSilencioso(4)
        }
        ocioso()
        scenario.onActivity { folha().cancel() }
        ocioso()
        scenario.onActivity { a ->
            assertFalse(folha().isShowing)
            assertNull((a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip)
            assertNull(shadowOf(a).nextStartedActivity)
        }
        assertEquals(emptyList<Int>(), marcadores(livro))
        assertTrue(HighlightStore.listarPara(app, livro.absolutePath).isEmpty())
        assertNull(GuidedPlaybackBridge.manager)
    }

    @Test
    fun toqueDuploAbreUmaFolhaSo() = comLeitor { scenario, _, controlador ->
        scenario.onActivity {
            controlador.toqueSilencioso(4)
            controlador.toqueSilencioso(5)
        }
        ocioso()
        assertEquals(1, folhasAbertas())
    }

    @Test
    fun selecaoEEdicaoNaoAbremAFolha() = comLeitor { scenario, _, controlador ->
        scenario.onActivity { a ->
            modeloDe(a).onParagrafoLongPress(1)
            controlador.toqueSilencioso(3)
            modeloDe(a).limparSelecao()
            modeloDe(a).ativarModoEdicao()
            controlador.toqueSilencioso(3)
        }
        ocioso()
        assertEquals(0, folhasAbertas())
    }

    @Test
    fun entrarEmEdicaoFechaAFolha() = comLeitor { scenario, _, controlador ->
        scenario.onActivity { controlador.toqueSilencioso(4) }
        ocioso()
        scenario.onActivity { modeloDe(it).ativarModoEdicao() }
        ocioso()
        assertEquals(0, folhasAbertas())
    }

    private fun comLeitor(teste: (ActivityScenario<ReaderActivity>, File, ReaderRetornoController) -> Unit) {
        val livro = gravarLivroNoCache()
        ActivityScenario.launch<ReaderActivity>(intencaoSilenciosa(livro)).use { scenario ->
            esperarTextoCarregado(scenario)
            lateinit var controlador: ReaderRetornoController
            scenario.onActivity { controlador = controladorDo(it, livro) }
            teste(scenario, livro, controlador)
        }
        verificarSemFalhas()
    }

    private fun tocar(
        scenario: ActivityScenario<ReaderActivity>, controlador: ReaderRetornoController, indice: Int, item: Int,
    ) {
        scenario.onActivity { controlador.toqueSilencioso(indice) }
        ocioso()
        clicar(scenario, item)
    }

    private fun clicar(scenario: ActivityScenario<ReaderActivity>, item: Int) {
        scenario.onActivity { requireNotNull(folha().findViewById<View>(item)).performClick() }
        ocioso()
    }

    private fun ocioso() = shadowOf(Looper.getMainLooper()).idle()

    private fun dialogoAberto(): AlertDialog =
        (ShadowDialog.getLatestDialog() as AlertDialog).also { assertTrue(it.isShowing) }

    private fun chips(dialogo: AlertDialog): List<Chip> {
        fun buscar(view: View): List<Chip> = when (view) {
            is Chip -> listOf(view)
            is ViewGroup -> (0 until view.childCount).flatMap { buscar(view.getChildAt(it)) }
            else -> emptyList()
        }
        return buscar(requireNotNull(dialogo.window).decorView)
    }

    private fun rotulo(item: Int) = folha().findViewById<TextView>(item)?.text?.toString()

    private fun folhasAbertas() =
        ShadowDialog.getShownDialogs().count { it is BottomSheetDialog && it.isShowing }

    private fun marcadores(livro: File) =
        BookmarkStore.listarPara(app, livro.absolutePath).map { it.indiceParagrafo }

    private fun folha(): BottomSheetDialog =
        ShadowDialog.getShownDialogs().filterIsInstance<BottomSheetDialog>().last()

    private fun intencaoSilenciosa(livro: File): Intent =
        Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

    /** Controlador criado à mão, com marcações de verdade; o parágrafo visível é sempre o primeiro. */
    private fun controladorDo(a: ReaderActivity, livro: File): ReaderRetornoController {
        val marcacoes = ReaderMarcacoesController(
            a,
            modeloDe(a),
            ReaderMarcacoesController.Callbacks(
                obterCaminhoArquivo = { livro.absolutePath },
                obterParagrafoAtual = { 0 },
                rolarParaParagrafo = {},
                atualizarIconeBookmarkView = { _, _ -> },
                atualizarDestaquesAdapter = {},
            ),
        )
        return ReaderRetornoController(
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
                onAbrirPronuncia = { PronunciationDialog.showManager(a, livro.absolutePath) },
                onAbrirPronunciaDaPalavra = { palavra, frase ->
                    assertEquals(TEXTOS[4].substringAfter(". "), frase)
                    palavrasEscolhidas.add(palavra)
                },
                onAbrirAparencia = {},
                onAbrirSleepTimer = {},
                marcacoes = { marcacoes.acoesPorIndice() },
            ),
        )
    }

    /** Espera o texto do livro carregar no ViewModel (a troca de modo precisa dele para editar e confirmar). */
    private fun esperarTextoCarregado(scenario: ActivityScenario<ReaderActivity>) {
        val fim = System.nanoTime() + TEMPO_LIMITE_MS * 1_000_000L
        while (System.nanoTime() < fim) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            var pronto = false
            scenario.onActivity {
                val estado = modeloDe(it).uiState.value
                pronto = estado.texto != null && !estado.limpandoTexto
            }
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
