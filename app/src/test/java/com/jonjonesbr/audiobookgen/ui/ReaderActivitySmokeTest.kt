package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Looper
import android.text.Selection
import android.text.Spannable
import android.view.ActionMode
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.ContextThemeWrapper
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BlacklistStore
import com.jonjonesbr.audiobookgen.data.BookmarkStore
import com.jonjonesbr.audiobookgen.data.CacheDeTextoDoLivro
import com.jonjonesbr.audiobookgen.data.HighlightStore
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.NavegacaoCapitulos
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.RegraDasPaginasDoLeitor
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.domain.passoDaTeclaDePagina
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.service.GuidedPlayerManager
import com.jonjonesbr.audiobookgen.service.GuidedState
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.PythonInicio
import com.jonjonesbr.audiobookgen.util.dpToPx
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * rb-1: rede de proteção da divisão da ReaderActivity (rb-3 a rb-9). Abre o Leitor no modo "Ler sem áudio" com um
 * livro de 2 capítulos posto no cache de texto (sem Python), rola, gira a tela e fecha, sem crash. Rodar em todo lote
 * que mexer no Leitor.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class ReaderActivitySmokeTest {

    private companion object {
        const val NOME = "livro_fumaca"
        const val TEMPO_LIMITE_MS = 10_000L
        /** Índices dos parágrafos 8 e 9 do livro: os dois únicos com "estrangeiro". */
        val INDICES_ESTRANGEIRO = listOf(7, 8)

        /** Parágrafo que não cabe na altura de uma página (rolagem horizontal, rb-26a). */
        val PARAGRAFO_LONGO: String = "Capítulo um, parágrafo 2, longo. " +
            (1..80).joinToString(" ") { "Frase $it do parágrafo que não cabe numa página só." }

        val PARAGRAFOS: List<String> = listOf(
            "Capítulo um, parágrafo 1. A chuva começou cedo naquela manhã e ninguém na vila " +
                "parecia ter pressa de sair de casa. Os pescadores ficaram olhando o céu cinzento, " +
                "à espera de uma trégua que só chegou perto do meio-dia.",
            "Capítulo um, parágrafo 2. Dona Irene abriu a janela da cozinha e deixou o cheiro de café " +
                "invadir o corredor. Na mesa, o menino desenhava barcos num caderno velho, enquanto o pai " +
                "conferia as redes na varanda.",
            "Capítulo um, parágrafo 3. O mercado da praça abriu com atraso, e os feirantes reclamavam " +
                "do barro espalhado pelas bancas. Ainda assim, as frutas chegaram frescas, e a fila de " +
                "compradores dobrou a esquina.",
            "Capítulo um, parágrafo 4. Ao fim da tarde, o padre passou pela escola para buscar as " +
                "cadeiras emprestadas. Ele contou que o rio tinha subido três palmos e que a ponte velha " +
                "ainda aguentava o peso dos caminhões.",
            "Capítulo um, parágrafo 5. A noite caiu sem estrelas, e a luz do farol piscava devagar " +
                "sobre a baía. Quem tinha lamparina acendeu, e as conversas na calçada seguiram até a " +
                "madrugada, sempre voltando ao mar.",
            "Capítulo dois, parágrafo 6. Na manhã seguinte, o mar estava calmo como vidro e os barcos " +
                "voltaram todos ao porto. A notícia de que a cidade vizinha tinha recebido uma carga de sal " +
                "correu de boca em boca até o almoço.",
            "Capítulo dois, parágrafo 7. A professora levou a turma até o antigo armazém, onde ainda " +
                "havia caixas de madeira com cartas antigas. Cada aluno escolheu uma carta e tentou " +
                "adivinhar quem a tinha escrito e por quê.",
            "Capítulo dois, parágrafo 8. Um estrangeiro desceu do ônibus das cinco com uma mala de couro " +
                "e um mapa dobrado. Perguntou pelo hotel da praça, mas o único hotel da vila tinha fechado " +
                "havia mais de dez anos.",
            "Capítulo dois, parágrafo 9. O estrangeiro acabou dormindo na casa da viúva Lúcia, que cobrou " +
                "pouco e serviu um prato de peixe com farinha. Pela manhã, ele já tinha uma lista de nomes " +
                "escrita a lápis.",
            "Capítulo dois, parágrafo 10. Quando o sol apareceu de novo, a vila inteira tinha uma história " +
                "nova para contar, e o livro de visitas da prefeitura ganhou a primeira página escrita em " +
                "letra miúda e apressada."
        )
    }

    private lateinit var app: Application
    private lateinit var arquivo: File
    private lateinit var iniciarPythonOriginal: (Context) -> Unit
    private var handlerOriginal: Thread.UncaughtExceptionHandler? = null
    private val falhas = CopyOnWriteArrayList<Throwable>()
    // Estado do livro gravado no @Before, para comparar com o que o Leitor procura quando a falha acontece.
    private lateinit var chaveBrutaInicial: String
    private lateinit var chaveLimpaInicial: String
    private var tamanhoInicial = 0L
    private var modificadoInicial = 0L

    @Before
    fun setUp() {
        // Antes de qualquer Activity: a fábrica de ViewModels guarda o Application do teste anterior.
        zerarFabricaDeViewModel()
        app = ApplicationProvider.getApplicationContext()
        // Sem Python na JVM: a costura faz o motor "indisponível", e todo caminho do Python desiste sozinho.
        iniciarPythonOriginal = PythonInicio.iniciar
        PythonInicio.iniciar = { throw IllegalStateException("Sem Python na JVM (teste de fumaça)") }
        // O BasePlayerActivity faz bindService no onStart; o serviço de áudio não deve ser vinculado aqui.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, AudioPlayerService::class.java))
        // Exceções de corrotina que não chegam ao teste vão para o handler da thread.
        handlerOriginal = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> falhas.add(e) }
        arquivo = gravarLivroNoCache(livroDeTeste())
        // rb-66 (passo 3): os testes antigos seguem com o cabeçalho à mostra (a geometria de hoje). Os testes das
        // barras recolhíveis gravam o modo deles no corpo, depois deste @Before.
        AppPrefs(app).readerBarraDeCima = "SEMPRE"
        AppPrefs(app).readerBarraDeBaixo = "SEMPRE"
    }

    @After
    fun tearDown() {
        PythonInicio.iniciar = iniciarPythonOriginal
        Thread.setDefaultUncaughtExceptionHandler(handlerOriginal)
        // A costura e a ponte da guiada são estáticas: não podem vazar para o próximo teste (rb-15).
        TtsSynthesizer.substitutoParaTestes = null
        GuidedPlaybackBridge.manager?.let { it.release(); GuidedPlaybackBridge.deactivate(it) }
        RuntimeEnvironment.setFontScale(1f)
        zerarFabricaDeViewModel()
    }

    @Test
    fun abreRolaGiraEFechaSemCrash() {
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            // (a) Abre: os parágrafos aparecem e o título é o nome do arquivo (o livro não está na biblioteca).
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { a ->
                val rv = lista(a)
                assertEquals(PARAGRAFOS[0], textoEm(rv, 0))
                assertEquals(View.VISIBLE, rv.visibility)
                assertEquals(NOME, a.findViewById<TextView>(R.id.tvReaderTitulo).text.toString())
            }

            // (b) Rola até o último parágrafo.
            scenario.onActivity { lista(it).scrollToPosition(PARAGRAFOS.size - 1) }
            esperarAte(scenario, "rolagem até o último parágrafo") { a ->
                textoEm(lista(a), PARAGRAFOS.size - 1) == PARAGRAFOS.last()
            }

            // (c) Gira: a Activity é recriada e o texto volta. A posição pode ser a salva, não a zero.
            var antes = 0
            scenario.onActivity { antes = System.identityHashCode(it) }
            scenario.recreate()
            esperarAte(scenario, "tela recriada com os parágrafos") { a ->
                val p = primeiroVisivel(a)
                System.identityHashCode(a) != antes &&
                    lista(a).adapter?.itemCount == PARAGRAFOS.size &&
                    p >= 0 && textoEm(lista(a), p) != null
            }
            var p = -1
            var textoP: String? = null
            scenario.onActivity { a ->
                p = primeiroVisivel(a)
                textoP = textoEm(lista(a), p)
            }
            assertTrue("Nenhum parágrafo visível depois de girar", p >= 0)
            assertEquals(PARAGRAFOS[p], textoP)

            // (d) Fecha.
            scenario.moveToState(Lifecycle.State.DESTROYED)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Lifecycle.State.DESTROYED, scenario.state)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun abreSemCaminhoFechaSemCrash() {
        // Sem EXTRA_CAMINHO, o onCreate chama finish() logo depois do setContentView: a tela tem de fechar sozinha.
        val intent = Intent(app, ReaderActivity::class.java)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            scenario.moveToState(Lifecycle.State.DESTROYED)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Lifecycle.State.DESTROYED, scenario.state)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun semLivroNaoApagaAAparenciaGravada() {
        // Sair sem abrir o livro (rb-16) não pode gravar os padrões do ViewModel por cima da Aparência do usuário.
        val prefs = AppPrefs(app)
        prefs.readerFonte = 22f
        prefs.readerMargemNivel = 2
        prefs.readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(Intent(app, ReaderActivity::class.java)).use { scenario ->
            scenario.moveToState(Lifecycle.State.DESTROYED)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(22f, prefs.readerFonte, 0f)
        assertEquals(2, prefs.readerMargemNivel)
        assertTrue(prefs.readerRolagemHorizontal)
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun buscaAchaContaENavega() {
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }

            // (a) Abre a busca: a barra aparece.
            scenario.onActivity { it.findViewById<View>(R.id.btnBuscarReader).performClick() }
            scenario.onActivity { a ->
                assertEquals(View.VISIBLE, a.findViewById<View>(R.id.layoutBuscaReader).visibility)
            }

            // (b) "estrangeiro" acha dois parágrafos: o contador mostra 1 de 2 e o primeiro achado fica na tela.
            scenario.onActivity { it.findViewById<EditText>(R.id.etBuscaReader).setText("estrangeiro") }
            esperarAte(scenario, "contador 1 de 2 e primeiro achado na tela") { a ->
                contadorEm(a) == a.getString(R.string.busca_contador, 1, 2) &&
                    estaVisivel(a, INDICES_ESTRANGEIRO[0])
            }

            escolherSegundoResultado(scenario)
            scenario.onActivity { it.findViewById<View>(R.id.btnBuscaAnterior).performClick() }
            esperarAte(scenario, "anterior a partir da escolha na lista") { a ->
                contadorEm(a) == a.getString(R.string.busca_contador, 1, 2)
            }

            // (c) Próximo: 2 de 2, com o segundo achado na tela.
            scenario.onActivity { it.findViewById<View>(R.id.btnBuscaProximo).performClick() }
            esperarAte(scenario, "contador 2 de 2 e segundo achado na tela") { a ->
                contadorEm(a) == a.getString(R.string.busca_contador, 2, 2) &&
                    estaVisivel(a, INDICES_ESTRANGEIRO[1])
            }

            // (d) Fecha: a barra some e a consulta sai do campo.
            scenario.onActivity { it.findViewById<View>(R.id.btnBuscaFechar).performClick() }
            scenario.onActivity { a ->
                assertEquals(View.GONE, a.findViewById<View>(R.id.layoutBuscaReader).visibility)
                assertEquals("", a.findViewById<EditText>(R.id.etBuscaReader).text.toString())
            }

            // Uma consulta inteira gera um só retorno, mesmo passando pelo segundo resultado.
            scenario.onActivity { a ->
                val voltar = a.findViewById<View>(R.id.btnVoltarTrecho)
                assertEquals(View.VISIBLE, voltar.visibility)
                voltar.performClick()
                assertEquals(View.GONE, voltar.visibility)
            }
            esperarAte(scenario, "retorno ao início após a busca") { a -> primeiroVisivel(a) == 0 }

            // (e) Voltar com a busca aberta fecha só a busca: o leitor continua aberto.
            scenario.onActivity { it.findViewById<View>(R.id.btnBuscarReader).performClick() }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            scenario.onActivity { a ->
                assertEquals(View.GONE, a.findViewById<View>(R.id.layoutBuscaReader).visibility)
                assertFalse(a.isFinishing)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun barraDeCapituloNavegaEAbrePainel() {
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }

            // (a) Começa no capítulo 1 de 2: a seta anterior fica apagada e desligada.
            esperarAte(scenario, "rótulo do capítulo 1 na barra") { a ->
                rotuloDaBarra(a) == rotuloDoCapitulo(a, 1, "Capítulo 1")
            }
            scenario.onActivity { a ->
                val anterior = a.findViewById<View>(R.id.btnCapituloAnterior)
                assertEquals(0.3f, anterior.alpha, 0.001f)
                assertFalse(anterior.isEnabled)
            }

            // Começa no meio do parágrafo para distinguir o retorno de um salto para o topo.
            var origem: Pair<Int, Int>? = null
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                rv.scrollBy(0, 30)
                origem = posicaoEOffsetDaPrimeiraLinha(rv)
                assertEquals(View.GONE, a.findViewById<View>(R.id.btnVoltarTrecho).visibility)
            }

            // (b) Próximo: vai ao capítulo 2 (a partir do parágrafo 5). A barra mostra 2 de 2 e o progresso aparece.
            // "Pelo menos o 5" e não "igual a 5": a lista pode acomodar um pouco diferente conforme o tamanho da tela.
            scenario.onActivity { it.findViewById<View>(R.id.btnCapituloProximo).performClick() }
            esperarAte(scenario, "primeiro visível no capítulo 2, rótulo 2 de 2 e progresso visível") { a ->
                primeiroVisivel(a) >= 5 &&
                    rotuloDaBarra(a) == rotuloDoCapitulo(a, 2, "Capítulo 2") &&
                    a.findViewById<View>(R.id.tvProgressoLeitura).visibility == View.VISIBLE
            }

            // (c) Toque na área do capítulo: o painel de capítulos abre num BottomSheetDialog.
            scenario.onActivity { it.findViewById<View>(R.id.areaCapituloAtual).performClick() }
            val painel = ShadowDialog.getLatestDialog()
            assertTrue("Painel de capítulos não abriu", painel is BottomSheetDialog && painel.isShowing)
            painel?.dismiss()

            scenario.onActivity { it.findViewById<View>(R.id.btnVoltarTrecho).performClick() }
            esperarAte(scenario, "mesma linha do capítulo 1") { a ->
                primeiroVisivel(a) >= 0 && posicaoEOffsetDaPrimeiraLinha(listaDoLeitor(a)) == origem
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun personagensPedidosPelaTelaDoLivroEsperamALimpeza() {
        // A ação inicial roda com o texto ainda em limpeza: a lista tem de esperar a análise, e não abrir vazia.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = "“Eu volto amanhã”, disse Marina." }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_ACAO_INICIAL, ReaderActivity.ACAO_INICIAL_PERSONAGENS)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            var folha: com.google.android.material.bottomsheet.BottomSheetDialog? = null
            esperarAte(scenario, "painel de personagens aberto") { _ ->
                folha = ShadowDialog.getShownDialogs()
                    .filterIsInstance<com.google.android.material.bottomsheet.BottomSheetDialog>()
                    .firstOrNull { it.isShowing && it.findViewById<View>(R.id.rvElencoPersonagens) != null }
                folha != null
            }
            val rv = folha?.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvElencoPersonagens)
            assertTrue((rv?.adapter?.itemCount ?: 0) >= 1)
            folha?.dismiss()
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun marcacoesCombinamBuscaETipoEAcompanhamEdicaoDaNota() {
        val caminho = arquivo.absolutePath
        BookmarkStore.adicionar(app, caminho, "Barcos", 1)
        val inicio = PARAGRAFOS.first().indexOf("chuva")
        HighlightStore.adicionar(app, caminho, HighlightStore.NovoDestaque(0, inicio until inicio + 5, "Revisão"))
        val janela = PARAGRAFOS[1].indexOf("janela")
        HighlightStore.adicionar(app, caminho, HighlightStore.NovoDestaque(1, janela until janela + 6, "  "))
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, caminho)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)
        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarParagrafosNaTela(scenario)
            scenario.onActivity { it.findViewById<View>(R.id.btnReaderOpcoes).performClick() }
            scenario.onActivity {
                ShadowDialog.getLatestDialog().findViewById<View>(R.id.itemAcaoMarcacoes).performClick()
            }
            val painel = requireNotNull(ShadowDialog.getLatestDialog() as? BottomSheetDialog)
            val busca = requireNotNull(painel.findViewById<EditText>(R.id.buscaMarcacoes))
            val exportar = requireNotNull(painel.findViewById<TextView>(R.id.acaoExportarMarcacoes))
            scenario.onActivity { a ->
                assertEquals(a.getString(R.string.marcacoes_exportar_qtd, 3), exportar.text.toString())
                busca.setText("REVISAO chuva capitulo 1")
                assertEquals(a.getString(R.string.marcacoes_exportar_qtd, 1), exportar.text.toString())
                requireNotNull(painel.findViewById<View>(R.id.filtroMarcadores)).performClick()
                assertEquals(View.GONE, exportar.visibility)
                requireNotNull(painel.findViewById<View>(R.id.filtroDestaques)).performClick()
                assertEquals(View.VISIBLE, exportar.visibility)
                requireNotNull(painel.findViewById<View>(R.id.filtroComNotas)).performClick()
                assertEquals(View.VISIBLE, exportar.visibility)
                val destaques = requireNotNull(painel.findViewById<View>(R.id.listaDestaques))
                destaques.findViewById<View>(R.id.editarNotaMarcacao).performClick()
            }
            val editor = requireNotNull(ShadowDialog.getLatestDialog() as? AlertDialog)
            scenario.onActivity {
                val campo = requireNotNull(editor.findViewById<EditText>(R.id.campoNotaDestaque))
                assertEquals("Revisão", campo.text.toString())
                campo.setText("Reler")
                editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            esperarAte(scenario, "nota salva") { !editor.isShowing }
            scenario.onActivity { a ->
                assertEquals(View.GONE, exportar.visibility)
                assertEquals("Reler", HighlightStore.listarPara(a, caminho).single { it.indiceParagrafo == 0 }.nota)
                busca.setText("")
                assertEquals(a.getString(R.string.marcacoes_exportar_qtd, 1), exportar.text.toString())
                exportar.performClick()
                val chooser = requireNotNull(shadowOf(a).nextStartedActivity)
                val envio = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
                val texto = requireNotNull(envio.getStringExtra(Intent.EXTRA_TEXT))
                assertTrue("Reler" in texto && "chuva" in texto)
                assertFalse("Barcos" in texto)
                assertFalse("janela" in texto)
                painel.dismiss()
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun painelDeCapitulosNaoVazaAoGirar() {
        // rb-18: o painel aberto fecha junto com a Activity; a folha antiga não fica como janela vazada.
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { it.findViewById<View>(R.id.areaCapituloAtual).performClick() }
            val painel = requireNotNull(ShadowDialog.getLatestDialog() as? BottomSheetDialog) {
                "Painel de capítulos não abriu"
            }
            assertTrue("Painel de capítulos não abriu", painel.isShowing)

            scenario.recreate()
            esperarAte(scenario, "tela recriada com os parágrafos") { a ->
                val p = primeiroVisivel(a)
                p >= 0 && textoEm(lista(a), p) != null
            }
            assertFalse("Painel antigo ficou aberto depois de girar (janela vazada)", painel.isShowing)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun intervaloUsaSumarioCompletoEMantemMarcadosForaDaBusca() {
        val textos = PARAGRAFOS + PARAGRAFOS
        val livro = livroDeTeste(textos)
        val completo = livro.copy(
            capitulos = textos.indices.map { Capitulo("Capítulo ${it + 1}", it, it) },
            paragrafos = livro.paragrafos.mapIndexed { i, p -> p.copy(indiceCapitulo = i) }
        )
        arquivo = gravarLivroNoCache(completo, textos)
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == textos.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { a ->
                modeloDe(a).capitulosSelecionados.add(0)
                a.findViewById<View>(R.id.areaCapituloAtual).performClick()
            }
            val painel = requireNotNull(ShadowDialog.getLatestDialog() as? BottomSheetDialog)
            val busca = requireNotNull(painel.findViewById<EditText>(R.id.etBuscaCapitulos))
            val resumo = requireNotNull(painel.findViewById<TextView>(R.id.tvCapitulosDicaConverter))
            scenario.onActivity {
                busca.setText("20")
                requireNotNull(painel.findViewById<View>(R.id.btnCapitulosIntervalo)).performClick()
            }
            val intervalo = requireNotNull(ShadowDialog.getLatestDialog() as? AlertDialog)
            scenario.onActivity {
                val confirmar = intervalo.getButton(AlertDialog.BUTTON_POSITIVE)
                val ate = requireNotNull(intervalo.findViewById<EditText>(R.id.etIntervaloAte))
                requireNotNull(intervalo.findViewById<EditText>(R.id.etIntervaloDe)).setText("5")
                ate.setText("4")
                assertFalse(confirmar.isEnabled)
                ate.setText("20")
                assertTrue(confirmar.isEnabled)
                confirmar.performClick()
            }
            esperarAte(scenario, "intervalo aplicado") { !intervalo.isShowing }
            scenario.onActivity { a ->
                assertEquals(setOf(0) + (4..19), modeloDe(a).capitulosSelecionados)
                assertEquals(a.getString(R.string.capitulos_contagem_ocultos, 17, 20, 16), resumo.text.toString())
                val acao = requireNotNull(painel.findViewById<View>(R.id.tvCapitulosMarcarTodos))
                acao.performClick()
                assertEquals(setOf(0) + (4..18), modeloDe(a).capitulosSelecionados)
                busca.setText("inexistente")
                assertFalse(acao.isEnabled)
                busca.setText("")
                assertEquals(a.getString(R.string.capitulos_contagem, 16, 20), resumo.text.toString())
                painel.dismiss()
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun painelDeCapitulosReabreAoGirarComOsMarcados() {
        // rb-18: girar a tela com o painel aberto reabre o painel, com os capítulos marcados ainda marcados.
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { modeloDe(it).capitulosSelecionados.add(1) }
            // Vai ao capítulo 2 antes de girar: o painel reaberto precisa manter o capítulo atual, não o 1.
            scenario.onActivity { it.findViewById<View>(R.id.btnCapituloProximo).performClick() }
            esperarAte(scenario, "barra no capítulo 2") { a ->
                primeiroVisivel(a) >= 5 && rotuloDaBarra(a) == rotuloDoCapitulo(a, 2, "Capítulo 2")
            }
            scenario.onActivity { it.findViewById<View>(R.id.areaCapituloAtual).performClick() }
            val antes = requireNotNull(ShadowDialog.getLatestDialog() as? BottomSheetDialog) {
                "Painel de capítulos não abriu"
            }
            assertTrue("Painel de capítulos não abriu", antes.isShowing)

            scenario.recreate()
            esperarAte(scenario, "painel reaberto depois de girar") { _ ->
                val painel = ShadowDialog.getLatestDialog()
                painel !== antes && painel is BottomSheetDialog && painel.isShowing
            }
            val painel = requireNotNull(ShadowDialog.getLatestDialog() as? BottomSheetDialog)
            val rvCapitulos = painel.findViewById<RecyclerView>(R.id.rvCapitulosToc)
            assertEquals(2, rvCapitulos?.adapter?.itemCount)
            assertEquals(
                "Capítulo atual do painel reaberto não é o 2",
                1,
                (rvCapitulos?.adapter as? CapituloTocAdapter)?.posicaoDoAtual()
            )
            assertEquals(
                View.VISIBLE,
                requireNotNull(painel.findViewById<View>(R.id.linhaCapitulosConverter)).visibility
            )
            scenario.onActivity { a -> assertEquals(setOf(1), modeloDe(a).capitulosSelecionados) }
            painel.dismiss()
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun painelFechadoPeloUsuarioNaoReabreAoGirar() {
        // rb-18: o painel que o usuário fechou não volta depois de girar a tela.
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { it.findViewById<View>(R.id.areaCapituloAtual).performClick() }
            val painel = requireNotNull(ShadowDialog.getLatestDialog() as? BottomSheetDialog) {
                "Painel de capítulos não abriu"
            }
            painel.dismiss()

            scenario.recreate()
            esperarAte(scenario, "tela recriada com os parágrafos") { a ->
                val p = primeiroVisivel(a)
                p >= 0 && textoEm(lista(a), p) != null
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            val ultimo = ShadowDialog.getLatestDialog()
            assertFalse(
                "Painel fechado pelo usuário reabriu depois de girar",
                ultimo is BottomSheetDialog && ultimo.isShowing
            )
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun pilulaDaLimpezaNaoVoltaAoGirar() {
        // rb-18: a pílula aparece uma vez por abertura; girar a tela não a traz de volta.
        arquivo = gravarLivroNoCache(livroDeTeste(), removidas = 3)
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "pílula da limpeza visível") { a -> pilulaVisivel(a) }

            scenario.recreate()
            esperarAte(scenario, "tela recriada com os parágrafos") { a ->
                val p = primeiroVisivel(a)
                p >= 0 && textoEm(lista(a), p) != null
            }
            scenario.onActivity { a -> assertFalse("A pílula voltou depois de girar", pilulaVisivel(a)) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun capitulosMarcadosFicamAoGirar() {
        // rb-18: a seleção de capítulos vive no ViewModel; o FAB de conversão depende dela.
        // Fora do "Ler sem áudio", porque lá não há marcação de capítulos nem FAB de conversão.
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { modeloDe(it).capitulosSelecionados.add(1) }

            scenario.recreate()
            esperarAte(scenario, "tela recriada com os parágrafos") { a ->
                val p = primeiroVisivel(a)
                p >= 0 && textoEm(lista(a), p) != null
            }
            scenario.onActivity { a ->
                assertEquals(setOf(1), modeloDe(a).capitulosSelecionados)
                assertEquals(View.VISIBLE, a.findViewById<View>(R.id.fabConverterPrincipal).visibility)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun barraDaSelecaoTemCompararNasDuasOrientacoes() {
        // Retrato, paisagem estreita (duas linhas) e paisagem larga (uma linha).
        listOf("w360dp-h640dp-port", "w640dp-h360dp-land", "w800dp-h360dp-land").forEach { tela ->
            RuntimeEnvironment.setQualifiers(tela)
            val tema = ContextThemeWrapper(ApplicationProvider.getApplicationContext<Context>(), R.style.AppTheme)
            val barra = LayoutInflater.from(tema).inflate(R.layout.barra_selecao_texto, FrameLayout(tema), false)
            assertNotNull("sem Comparar em $tela", barra.findViewById<View?>(R.id.btnSelecaoTextoComparar))
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pageDownRolaUmaTela() {
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            esperarAte(scenario, "lista que ainda pode rolar para baixo") { a -> lista(a).canScrollVertically(1) }

            // PAGE_DOWN rola pelo teclado (rb-6: o controller de rolagem trata a tecla): anda a altura útil menos
            // uma linha (rb-67/13). Soma o que a lista de fato rolou, pelo onScrolled, e confere a distância exata.
            var passo = -1
            var rolado = 0
            scenario.onActivity {
                val rv = listaDoLeitor(it)
                val linha = rv.linhasNaTela().firstOrNull()
                passo = passoDaTeclaDePagina(
                    rv.height, rv.paddingTop, rv.paddingBottom, linha?.let { l -> l.base - l.topo } ?: 0,
                )
                rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                        rolado += dy
                    }
                })
                // Com passo 0, a asserção final passaria sem rolar nada: confere que há um passo de verdade.
                assertTrue("passo da tecla de página sem linhas medidas: $passo", passo > 0)
                assertTrue(it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)))
            }
            esperarAte(scenario, "uma tela abaixo") { rolado >= passo }
            scenario.onActivity { assertEquals(passo, rolado) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun fimDoLivroGravaUltimoParagrafo() {
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            // Ainda na tela, nada foi gravado: quem grava a posição é o onStop.
            assertEquals(-1, AppPrefs(app).posicaoLeitura(arquivo.absolutePath, -1))

            scenario.onActivity { lista(it).scrollToPosition(PARAGRAFOS.lastIndex) }
            esperarAte(scenario, "fim do livro na tela") { a ->
                !lista(a).canScrollVertically(1) && textoEm(lista(a), PARAGRAFOS.lastIndex) != null
            }

            // Sai da tela: o fim do livro grava o último parágrafo, para a biblioteca mostrar o livro como lido.
            scenario.moveToState(Lifecycle.State.CREATED)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(PARAGRAFOS.lastIndex, AppPrefs(app).posicaoLeitura(arquivo.absolutePath, -1))
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun telaDoLerSemAudio() {
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            // A limpeza pode ainda mostrar o "Preparando" quando o adapter já enche com o texto bruto: espera a tela
            // assentar antes de conferir o carregando e a pílula (um assert direto pegaria essa janela).
            esperarAte(scenario, "carregando e pílula fora") { a ->
                a.findViewById<View>(R.id.layoutCarregandoReader).visibility == View.GONE &&
                    a.findViewById<View>(R.id.bannerTextoOtimizado).visibility == View.GONE
            }
            scenario.onActivity { a ->
                assertEquals(View.GONE, a.findViewById<View>(R.id.layoutReaderErro).visibility)
                assertEquals(View.GONE, a.findViewById<View>(R.id.layoutBarraModo).visibility)
                assertEquals(View.GONE, a.findViewById<View>(R.id.layoutBarraSelecao).visibility)
                assertEquals(View.GONE, a.findViewById<View>(R.id.fabConverterPrincipal).visibility)
                assertEquals(View.GONE, a.findViewById<View>(R.id.fabVoltarNarracao).visibility)
                assertEquals(View.GONE, a.findViewById<View>(R.id.layoutGuidedPlayer).visibility)
                // O XML deixa o "Converter assim mesmo" VISIBLE: só o configurar() da tela o esconde.
                assertEquals(View.GONE, a.findViewById<View>(R.id.btnConverterAssim).visibility)
                assertEquals(View.VISIBLE, lista(a).visibility)
                // Tema claro e margem média (nível padrão, 20dp).
                val fundo = a.findViewById<View>(R.id.readerRoot).background as ColorDrawable
                assertEquals(paletaDoLeitor(TemaLeitura.CLARO).fundo, fundo.color)
                assertEquals(a.dpToPx(20), lista(a).paddingLeft)
                assertEquals(a.dpToPx(20), lista(a).paddingRight)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun barraDeSelecaoApareceECancela() {
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }

            // (a) "Selecionar vários parágrafos" no menu: a seleção começa no parágrafo 1 e a barra aparece.
            scenario.onActivity { modeloDe(it).onParagrafoLongPress(1) }
            esperarAte(scenario, "barra com 1 parágrafo") { a ->
                barraDeSelecaoVisivel(a) && textoDaBarra(a) == plural(a, 1)
            }

            // (b) Toque em outro parágrafo amplia a seleção: a barra passa a contar 3.
            scenario.onActivity { modeloDe(it).onParagrafoToque(3) }
            esperarAte(scenario, "barra com 3 parágrafos") { a -> textoDaBarra(a) == plural(a, 3) }

            // (c) Cancelar: a barra some e a seleção sai do ViewModel.
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoCancelar).performClick() }
            esperarAte(scenario, "barra escondida e sem seleção") { a ->
                !barraDeSelecaoVisivel(a) && modeloDe(a).uiState.value.selecaoInicio == null
            }

            // (d) Voltar com a seleção ativa só limpa a seleção: o leitor continua aberto.
            scenario.onActivity { modeloDe(it).onParagrafoLongPress(1) }
            esperarAte(scenario, "barra de novo") { a -> barraDeSelecaoVisivel(a) }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            scenario.onActivity { a ->
                assertNull(modeloDe(a).uiState.value.selecaoInicio)
                assertFalse(a.isFinishing)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun paragrafoReaproveitadoAceitaSelecao() {
        // Sessenta parágrafos: a lista desce e volta, e as views são reaproveitadas e religadas a outros textos.
        val textos = List(6) { PARAGRAFOS }.flatten()
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)

        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == textos.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { lista(it).scrollToPosition(textos.lastIndex) }
            esperarAte(scenario, "último parágrafo na tela") { a -> textoEm(lista(a), textos.lastIndex) != null }
            scenario.onActivity { lista(it).scrollToPosition(0) }
            esperarAte(scenario, "primeiro parágrafo de volta") { a -> textoEm(lista(a), 0) != null }

            // Cada parágrafo visível aceita seleção: o rearme acontece quando a view volta à janela (rb-38).
            scenario.onActivity { a ->
                val lm = lista(a).layoutManager as LinearLayoutManager
                for (pos in lm.findFirstVisibleItemPosition()..lm.findLastVisibleItemPosition()) {
                    val tv = lista(a).findViewHolderForAdapterPosition(pos)?.itemView as? TextView ?: continue
                    assertTrue("parágrafo $pos não aceita seleção", podeSelecionar(tv))
                }
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun toqueNaListaSeguraRepinturaDaSincronia() {
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }

            // Dedo sobre o parágrafo 2 e a sincronia chega a ele: a repintura espera o dedo (rb-38).
            val t0 = 10_000L
            evento(scenario, 2, MotionEvent.ACTION_DOWN, t0, t0)
            scenario.onActivity { modeloDe(it).setParagrafoSyncAtual(2) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> assertFalse(fundoDoParagrafo(lista(a), 2) is LayerDrawable) }

            // Soltou (CANCEL, como quando a lista rola): a repintura segurada aplica e o parágrafo ganha a barra.
            evento(scenario, 2, MotionEvent.ACTION_CANCEL, t0, t0 + 50L)
            esperarAte(scenario, "barra de sincronia no parágrafo 2") { a ->
                fundoDoParagrafo(lista(a), 2) is LayerDrawable
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun barraDaSelecaoDeTextoNoLerSemAudio() {
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }

            // "Capítulo" selecionado no parágrafo 0, com o menu da seleção aberto (como o toque longo faria).
            scenario.onActivity { a ->
                val tv = lista(a).findViewHolderForAdapterPosition(0)!!.itemView as TextView
                // TextView com textIsSelectable guarda o texto como Spannable (setTextIsSelectable usa BufferType.SPANNABLE).
                Selection.setSelection(tv.text as Spannable, 0, 5)
                val cb = tv.customSelectionActionModeCallback
                val menu = PopupMenu(a, tv).menu
                cb.onCreateActionMode(ModoFalso(cb, menu), menu)
                // rb-49: sem áudio, o ⋮ só tem Apagar frase; Destacar e Definir já estão na barra.
                assertEquals(1, menu.size())
                assertEquals(a.getString(R.string.btn_excluir_ocorrencias), menu.getItem(0).title.toString())
            }
            esperarAte(scenario, "barra própria da seleção aparece") { a -> barraDaSelecaoTextoVisivel(a) }
            // rb-48: o parágrafo 0 começa a 12 dp do topo, sob a barra; a lista desce por translação para a linha sair dela.
            esperarAte(scenario, "lista desce para a seleção sair de baixo da barra") { a -> lista(a).translationY > 0f }
            scenario.onActivity { a ->
                // Só ler: sem o que toca o texto (áudio, pronúncia, vários parágrafos); Destacar e Definir ficam.
                assertTrue(botaoVisivel(a, R.id.btnSelecaoTextoDestacar))
                assertTrue(botaoVisivel(a, R.id.btnSelecaoTextoDefinir))
                assertFalse(botaoVisivel(a, R.id.btnSelecaoTextoGerar))
                assertFalse(botaoVisivel(a, R.id.btnSelecaoTextoPronuncia))
                assertFalse(botaoVisivel(a, R.id.btnSelecaoTextoVarios))
                assertFalse(botaoVisivel(a, R.id.btnSelecaoTextoComparar))
            }

            // Destacar: o menu fecha, a barra some e o diálogo de destaque abre.
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "barra escondida depois de destacar") { a -> !barraDaSelecaoTextoVisivel(a) }
            esperarAte(scenario, "lista volta ao lugar") { a -> lista(a).translationY == 0f }
            scenario.onActivity { assertTrue(ShadowDialog.getLatestDialog()?.isShowing == true) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun soltarAAlcaRefazADescidaParaOInicioNovo() {
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            // Seleção que começa na 3ª linha do parágrafo 0: a barra cobre a linha e a lista desce.
            var tv: TextView? = null
            var l2 = 0
            scenario.onActivity { a ->
                val rv = lista(a)
                val alvo = requireNotNull(tvEm(rv, 0))
                assertTrue("O parágrafo 0 precisa de 3 linhas (linhas: ${alvo.layout.lineCount})", alvo.layout.lineCount >= 3)
                l2 = alvo.layout.getLineStart(2)
                tv = selecionarComFoco(rv, 0, l2, l2 + 5)
            }
            val texto = requireNotNull(tv)
            lateinit var modo: ModoFalso
            scenario.onActivity { a -> modo = abrirModoFalso(a, texto) }
            esperarAte(scenario, "barra própria da seleção aparece") { a -> barraDaSelecaoTextoVisivel(a) }
            esperarAte(scenario, "lista desce para a seleção") { a -> lista(a).translationY > 0f }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            var t0 = 0f
            scenario.onActivity { a -> t0 = lista(a).translationY }

            // Preparo inicial: registra a seleção. Passo de arraste da alça para o início (0): não desce nada.
            scenario.onActivity { texto.customSelectionActionModeCallback.onPrepareActionMode(modo, modo.menu) }
            scenario.onActivity { _ ->
                Selection.setSelection(texto.text as Spannable, 0, l2 + 5)
                texto.customSelectionActionModeCallback.onPrepareActionMode(modo, modo.menu)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            scenario.onActivity { a -> assertEquals(t0, lista(a).translationY, 0.5f) }

            // Soltou: o preparo do UP repete a seleção. Agora a descida se refaz para o início novo (0).
            scenario.onActivity { texto.customSelectionActionModeCallback.onPrepareActionMode(modo, modo.menu) }
            esperarAte(scenario, "lista desce de novo para o início novo") { a -> lista(a).translationY > t0 }

            // Fecha com Destacar: a barra some e a lista volta ao lugar.
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "lista volta ao lugar") { a -> lista(a).translationY == 0f }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun preparoQueRepeteASelecaoDepoisDaDescidaNaoRefazADescida() {
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            // Seleção que começa na 3ª linha do parágrafo 0 e já desceu a lista (como no teste acima).
            var tv: TextView? = null
            var l2 = 0
            scenario.onActivity { a ->
                val rv = lista(a)
                val alvo = requireNotNull(tvEm(rv, 0))
                assertTrue("O parágrafo 0 precisa de 3 linhas (linhas: ${alvo.layout.lineCount})", alvo.layout.lineCount >= 3)
                l2 = alvo.layout.getLineStart(2)
                tv = selecionarComFoco(rv, 0, l2, l2 + 5)
            }
            val texto = requireNotNull(tv)
            lateinit var modo: ModoFalso
            scenario.onActivity { a -> modo = abrirModoFalso(a, texto) }
            esperarAte(scenario, "barra própria da seleção aparece") { a -> barraDaSelecaoTextoVisivel(a) }
            esperarAte(scenario, "lista desce para a seleção") { a -> lista(a).translationY > 0f }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            var t0 = 0f
            scenario.onActivity { a -> t0 = lista(a).translationY }

            // rb-50: dois preparos seguidos com a seleção que já desceu, sem passo de arraste: a descida não se refaz.
            scenario.onActivity { texto.customSelectionActionModeCallback.onPrepareActionMode(modo, modo.menu) }
            scenario.onActivity { texto.customSelectionActionModeCallback.onPrepareActionMode(modo, modo.menu) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            scenario.onActivity { a -> assertEquals(t0, lista(a).translationY, 0.5f) }

            // Rolagem que começa sobre o parágrafo selecionado: a linha sobe para baixo da barra, e o UP repete a
            // seleção sem mudá-la. Antes da correção, o preparo refazia a descida e a lista descia de novo.
            val rolagemPx = 60
            scenario.onActivity { lista(it).scrollBy(0, rolagemPx) }
            scenario.onActivity { texto.customSelectionActionModeCallback.onPrepareActionMode(modo, modo.menu) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            scenario.onActivity { a -> assertEquals(t0, lista(a).translationY, 0.5f) }

            // Fecha com Destacar: a barra some e a lista volta ao lugar.
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "lista volta ao lugar") { a -> lista(a).translationY == 0f }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun descidaVaiParaOEspacoDepoisDoUltimoParagrafo() {
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            // rb-51: a descida vira espaço depois do último parágrafo, e o padding não muda. Por isso o fim da lista
            // precisa estar na tela para medir o espaço.
            scenario.onActivity { lista(it).scrollToPosition(PARAGRAFOS.lastIndex) }
            esperarAte(scenario, "fim da lista na tela") { a ->
                !lista(a).canScrollVertically(1) && textoEm(lista(a), PARAGRAFOS.lastIndex) != null
            }
            var p0 = -1
            var primeiro = -1
            scenario.onActivity { a ->
                p0 = lista(a).paddingBottom
                primeiro = (lista(a).layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()
            }
            // Seleção no primeiro parágrafo visível, com o menu aberto: a barra cobre o início e a lista desce.
            scenario.onActivity { a ->
                val tv = lista(a).findViewHolderForAdapterPosition(primeiro)!!.itemView as TextView
                Selection.setSelection(tv.text as Spannable, 0, 5)
                abrirModoFalso(a, tv)
            }
            esperarAte(scenario, "lista desce para a seleção") { a -> lista(a).translationY > 0f }
            esperarAte(scenario, "espaço depois do último parágrafo leva a descida") { a ->
                val descida = listaDoLeitor(a).descidaDaSelecao
                descida > 0 && decoracaoDoUltimo(a) == descida && lista(a).paddingBottom == p0
            }
            // Destacar fecha o menu: a lista e o espaço do fim voltam ao de antes.
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "espaço do fim volta ao de antes da seleção") { a ->
                lista(a).translationY == 0f && decoracaoDoUltimo(a) == 0 && lista(a).paddingBottom == p0 &&
                    listaDoLeitor(a).descidaDaSelecao == 0
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /**
     * Dá o foco ao último parágrafo e rola até o fim de novo, porque o foco pode rolar a lista (rb-67/10). Espera a
     * lista parar no fim.
     */
    private fun focarNoFimDaLista(scenario: ActivityScenario<ReaderActivity>) {
        scenario.onActivity { a ->
            val rv = lista(a)
            checkNotNull(tvEm(rv, PARAGRAFOS.lastIndex)).requestFocus()
            // O foco pede smoothScrollBy até o topo do parágrafo (até 2 s): para antes de voltar ao fim.
            rv.stopScroll()
            rolarAteOFim(rv)
        }
        esperarAte(scenario, "fim da lista depois do foco") { a ->
            !lista(a).canScrollVertically(1) && lista(a).scrollState == RecyclerView.SCROLL_STATE_IDLE
        }
    }

    /** Diagnóstico da descida para a seleção: barra e linha medidas na tela, como em descerSePreciso. */
    private fun diagnosticoDaDescida(a: ReaderActivity): String {
        val rv = lista(a)
        val barra = a.findViewById<View>(R.id.barraSelecaoTexto)
        val posLista = IntArray(2).also { rv.getLocationOnScreen(it) }
        val posBarra = IntArray(2).also { barra.getLocationOnScreen(it) }
        val topoDaLinha = linhasNaLista(rv).firstOrNull {
            it.pos == PARAGRAFOS.lastIndex && it.topo >= rv.paddingTop
        }?.let { posLista[1] + it.topo }
        return "translationY ${rv.translationY}, base da barra ${posBarra[1] + barra.height}, " +
            "topo da linha selecionada $topoDaLinha"
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun selecaoNoUltimoParagrafoDesceOEspacoEOTopoAndaSoComATranslacao() {
        // rb-67/10: o último parágrafo com a seleção de uma linha inteira que começa no topo da lista, sob a barra
        // quando ela abre no topo. Na vertical a barra fica no topo da área, então a lista desce até a linha ficar
        // abaixo dela (a descida é zero se a linha já está abaixo da barra, como a última linha da tela). A
        // decoração do fim leva a descida, e o topo do último parágrafo na tela anda só com a translação (o
        // LinearLayoutManager não reancora o foco). Fechar a seleção devolve tudo ao de antes. O último parágrafo é
        // longo, então a linha escolhida existe mesmo com a lista no fim.
        AppPrefs(app).readerRolagemHorizontal = false
        val textos = PARAGRAFOS.toMutableList().apply { this[PARAGRAFOS.lastIndex] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            // Rola até o fim da lista, e a lista não rola mais para a frente.
            scenario.onActivity { lista(it).scrollToPosition(PARAGRAFOS.lastIndex) }
            scenario.onActivity { rolarAteOFim(lista(it)) }
            esperarAte(scenario, "fim da lista com o último parágrafo na tela") { a ->
                !lista(a).canScrollVertically(1) && textoEm(lista(a), PARAGRAFOS.lastIndex) != null
            }
            focarNoFimDaLista(scenario)
            var topoAntes = 0f
            scenario.onActivity { a -> topoAntes = topoNaTelaDoUltimo(a) }
            // Seleção da 1ª linha inteira do último parágrafo que começa no topo da lista, com o menu aberto.
            scenario.onActivity { a ->
                val rv = lista(a)
                val linha = checkNotNull(linhasNaLista(rv).firstOrNull {
                    it.pos == PARAGRAFOS.lastIndex && it.topo >= rv.paddingTop
                }) { "sem linha inteira no topo do último parágrafo" }
                val layout = checkNotNull(tvEm(rv, PARAGRAFOS.lastIndex)?.layout)
                val tv = selecionarComFoco(
                    rv,
                    PARAGRAFOS.lastIndex,
                    layout.getLineStart(linha.linha),
                    layout.getLineEnd(linha.linha),
                )
                abrirModoFalso(a, tv)
            }
            esperarAte(
                scenario,
                "lista desce para a seleção",
                diagnostico = { diagnosticoDaDescida(it) },
            ) { a -> lista(a).translationY > 0f }
            esperarAte(scenario, "espaço do fim leva a descida") { a ->
                val descida = listaDoLeitor(a).descidaDaSelecao
                descida > 0 && decoracaoDoUltimo(a) == descida
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            scenario.onActivity { a ->
                assertEquals(topoAntes + lista(a).translationY, topoNaTelaDoUltimo(a), 1f)
            }
            // Fechar com Destacar: a lista e o espaço do fim voltam ao de antes.
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "lista e espaço do fim voltam ao lugar") { a ->
                lista(a).translationY == 0f && decoracaoDoUltimo(a) == 0 && listaDoLeitor(a).descidaDaSelecao == 0
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun selecaoFocadaNoParagrafoQueComecaAbaixoDoTopoNaoSobeOTexto() {
        // rb-51: o parágrafo começa abaixo do topo e passa da base, e tem o foco (a seleção nativa). A descida não pode
        // subir o texto depois do post: o topo dele na tela segue só a translação da lista.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = false
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "parágrafo longo na tela") { a ->
                lista(a).adapter?.itemCount == textos.size && textoEm(lista(a), 1) != null
            }
            // O parágrafo 1 começa 12 dp abaixo do topo, sob a barra da seleção quando ela abrir.
            scenario.onActivity { a ->
                val recuo = (12 * a.resources.displayMetrics.density).toInt()
                (lista(a).layoutManager as LinearLayoutManager).scrollToPositionWithOffset(1, recuo)
            }
            esperarAte(scenario, "parágrafo longo começa abaixo do topo") { a ->
                (lista(a).layoutManager as LinearLayoutManager).findViewByPosition(1) != null
            }
            // Foco no parágrafo antes de abrir a seleção: a conferência do foco não pode rolar a lista.
            scenario.onActivity { a ->
                (lista(a).findViewHolderForAdapterPosition(1)!!.itemView as TextView).requestFocus()
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            var topoAntes = 0f
            scenario.onActivity { a ->
                val tv = lista(a).findViewHolderForAdapterPosition(1)!!.itemView as TextView
                val posTela = IntArray(2)
                tv.getLocationOnScreen(posTela)
                topoAntes = posTela[1].toFloat()
                // Seleção na 1ª linha do parágrafo longo, com o menu aberto: a barra cobre a linha e a lista desce.
                Selection.setSelection(tv.text as Spannable, 0, 5)
                abrirModoFalso(a, tv)
            }
            esperarAte(scenario, "lista desce para a seleção") { a -> lista(a).translationY > 0f }
            // Depois dos posts da descida (o espaço do fim e a conferência), o topo do texto anda só com a translação.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            scenario.onActivity { a ->
                val tv = lista(a).findViewHolderForAdapterPosition(1)!!.itemView as TextView
                val posTela = IntArray(2)
                tv.getLocationOnScreen(posTela)
                assertEquals(topoAntes + lista(a).translationY, posTela[1].toFloat(), 1f)
            }
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "lista volta ao lugar") { a -> lista(a).translationY == 0f }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun alcaLevadaAlemDoCorteViraAPaginaAoSoltar() {
        // rb-67/3: a alça do fim levada para fora da página vira a página ao soltar (o preparo do UP). Com a seleção da
        // última linha inteira até a linha escondida, a página nova mostra a ponta do fim.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            var inicioS0 = 0
            var fimS0 = 0
            var fimS1 = 0
            var linhaEscondida = -1
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val corte = checkNotNull(rv.paginacao).corte()
                val linhas = linhasNaLista(rv).filter { it.pos == 1 }
                val inteira = checkNotNull(linhas.lastOrNull { it.base <= corte }) { "sem linha inteira" }
                val escondida = checkNotNull(linhas.firstOrNull { it.base > corte }) { "sem linha escondida" }
                val layout = checkNotNull(tvEm(rv, 1)?.layout)
                linhaEscondida = escondida.linha
                inicioS0 = layout.getLineStart(inteira.linha)
                fimS0 = inicioS0 + 5
                fimS1 = layout.getLineStart(escondida.linha) + 3
            }
            // Seleção inicial (na última linha inteira) com o menu aberto: a descida fica registrada.
            lateinit var modo: ModoFalso
            lateinit var texto: TextView
            scenario.onActivity { a ->
                texto = selecionarComFoco(listaDoLeitor(a), 1, inicioS0, fimS0)
                modo = abrirModoFalso(a, texto)
            }
            esperarAte(scenario, "barra da seleção embaixo") { a ->
                barraDaSelecaoTextoVisivel(a) && listaDoLeitor(a).baseCedidaASelecao
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            var scrollAntes = 0
            scenario.onActivity { a ->
                scrollAntes = listaDoLeitor(a).computeVerticalScrollOffset()
                // A alça levada até a linha escondida, e os dois preparos do UP (o segundo repete a seleção).
                Selection.setSelection(texto.text as Spannable, inicioS0, fimS1)
                val cb = texto.customSelectionActionModeCallback
                cb.onPrepareActionMode(modo, modo.menu)
                cb.onPrepareActionMode(modo, modo.menu)
            }
            esperarAte(scenario, "a página virou para a ponta do fim") { a ->
                listaDoLeitor(a).computeVerticalScrollOffset() > scrollAntes
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val corte = checkNotNull(rv.paginacao).corte()
                val fim = linhasNaLista(rv).first { it.pos == 1 && it.linha == linhaEscondida }
                assertTrue(
                    "a ponta do fim deveria estar na página nova: base ${fim.base} > corte $corte",
                    fim.base <= corte,
                )
                assertTrue("a seleção deveria continuar viva", texto.hasSelection())
                assertEquals(fimS1, texto.selectionEnd)
            }
            scenario.onActivity { modo.finish() }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun selecionarTudoNoModoPaginasNaoViraAPagina() {
        // rb-67/3: "Selecionar tudo" muda as duas pontas, e só a alça arrastada vira a página. A seleção começa na
        // última linha inteira de um parágrafo que passa do corte; o sistema estende o início e o fim ao texto inteiro.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            var inicioS0 = 0
            var fimS0 = 0
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val corte = checkNotNull(rv.paginacao).corte()
                val linhas = linhasNaLista(rv).filter { it.pos == 1 }
                val inteira = checkNotNull(linhas.lastOrNull { it.base <= corte }) { "sem linha inteira" }
                checkNotNull(linhas.firstOrNull { it.base > corte }) { "sem linha escondida" }
                val layout = checkNotNull(tvEm(rv, 1)?.layout)
                inicioS0 = layout.getLineStart(inteira.linha)
                fimS0 = layout.getLineEnd(inteira.linha)
            }
            lateinit var modo: ModoFalso
            lateinit var texto: TextView
            scenario.onActivity { a ->
                texto = selecionarComFoco(listaDoLeitor(a), 1, inicioS0, fimS0)
                modo = abrirModoFalso(a, texto)
            }
            esperarAte(scenario, "barra da seleção embaixo") { a ->
                barraDaSelecaoTextoVisivel(a) && listaDoLeitor(a).baseCedidaASelecao
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            var scrollAntes = 0
            scenario.onActivity { a ->
                scrollAntes = listaDoLeitor(a).computeVerticalScrollOffset()
                // Clique em "Selecionar tudo": o item devolve falso e o sistema seleciona o texto inteiro depois.
                val item = modo.menu.add(0, android.R.id.selectAll, 0, "Selecionar tudo")
                assertFalse(texto.customSelectionActionModeCallback.onActionItemClicked(modo, item))
                Selection.setSelection(texto.text as Spannable, 0, texto.text.length)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            scenario.onActivity { a ->
                assertEquals(
                    "Selecionar tudo não pode virar a página",
                    scrollAntes,
                    listaDoLeitor(a).computeVerticalScrollOffset(),
                )
                assertTrue("a seleção deveria continuar viva", texto.hasSelection())
                assertEquals(texto.text.length, texto.selectionEnd)
            }
            scenario.onActivity { modo.finish() }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun selecionarTudoRefazADescidaParaOInicio() {
        // rb-67/9: "Selecionar tudo" leva o início da seleção ao 1º parágrafo, que pode ficar sob a barra. O sistema
        // seleciona depois que o clique devolve falso, e o pedido da descida vai no post, com a seleção nova.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            var tv: TextView? = null
            scenario.onActivity { a ->
                val rv = lista(a)
                val alvo = requireNotNull(tvEm(rv, 0))
                assertTrue(
                    "O parágrafo 0 precisa de 3 linhas (linhas: ${alvo.layout.lineCount})",
                    alvo.layout.lineCount >= 3,
                )
                // Seleção no meio do 1º parágrafo: a barra cobre a linha e a lista desce.
                tv = selecionarComFoco(rv, 0, alvo.layout.getLineStart(2), alvo.layout.getLineStart(2) + 5)
            }
            val texto = requireNotNull(tv)
            lateinit var modo: ModoFalso
            scenario.onActivity { a -> modo = abrirModoFalso(a, texto) }
            esperarAte(scenario, "lista desce para a seleção") { a -> lista(a).translationY > 0f }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            var t0 = 0f
            scenario.onActivity { a -> t0 = lista(a).translationY }
            val cb = texto.customSelectionActionModeCallback
            // Clique em "Selecionar tudo": o item devolve falso e o sistema seleciona o texto inteiro depois.
            scenario.onActivity { _ ->
                val item = modo.menu.add(0, android.R.id.selectAll, 0, "Selecionar tudo")
                assertFalse(cb.onActionItemClicked(modo, item))
                Selection.setSelection(texto.text as Spannable, 0, texto.text.length)
            }
            esperarAte(scenario, "selecionar tudo desce a lista") { a -> lista(a).translationY > t0 }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            scenario.onActivity { a ->
                val barra = a.findViewById<View>(R.id.barraSelecaoTexto)
                val posBarra = IntArray(2)
                barra.getLocationOnScreen(posBarra)
                val fundoDaBarra = posBarra[1] + barra.height
                val posTela = IntArray(2)
                texto.getLocationOnScreen(posTela)
                val topoDaPrimeiraLinha = posTela[1] + texto.totalPaddingTop + checkNotNull(texto.layout).getLineTop(0)
                assertTrue(
                    "1ª linha sob a barra: $topoDaPrimeiraLinha < $fundoDaBarra",
                    topoDaPrimeiraLinha >= fundoDaBarra,
                )
            }
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "lista volta ao lugar") { a -> lista(a).translationY == 0f }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun passoDeArrasteCancelaOReajusteQueEstaEsperando() {
        // rb-67/8: o reajuste pedido ao soltar a alça espera 120 ms. Um passo de arraste (outra seleção) antes disso o
        // cancela, e a lista fica onde está. Sem arraste, o mesmo reajuste desce a lista depois da espera.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            var tv: TextView? = null
            var l2 = 0
            scenario.onActivity { a ->
                val rv = lista(a)
                val alvo = requireNotNull(tvEm(rv, 0))
                assertTrue(
                    "O parágrafo 0 precisa de 3 linhas (linhas: ${alvo.layout.lineCount})",
                    alvo.layout.lineCount >= 3,
                )
                l2 = alvo.layout.getLineStart(2)
                tv = selecionarComFoco(rv, 0, l2, l2 + 5)
            }
            val texto = requireNotNull(tv)
            lateinit var modo: ModoFalso
            scenario.onActivity { a -> modo = abrirModoFalso(a, texto) }
            esperarAte(scenario, "lista desce para a seleção") { a -> lista(a).translationY > 0f }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            var t0 = 0f
            scenario.onActivity { a -> t0 = lista(a).translationY }
            val cb = texto.customSelectionActionModeCallback
            // Passo de arraste até o início (0) e o preparo do UP que repete a seleção: pede o reajuste (120 ms).
            scenario.onActivity { _ ->
                cb.onPrepareActionMode(modo, modo.menu)
                Selection.setSelection(texto.text as Spannable, 0, l2 + 5)
                cb.onPrepareActionMode(modo, modo.menu)
                cb.onPrepareActionMode(modo, modo.menu)
            }
            // Novo arraste antes dos 120 ms: a seleção muda e o reajuste pedido é cancelado.
            scenario.onActivity { _ ->
                Selection.setSelection(texto.text as Spannable, 0, l2 + 4)
                cb.onPrepareActionMode(modo, modo.menu)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            scenario.onActivity { a -> assertEquals(t0, lista(a).translationY, 0.5f) }
            // Sem novo arraste: o reajuste pedido pelo UP desce a lista depois da espera.
            scenario.onActivity { _ ->
                Selection.setSelection(texto.text as Spannable, 0, l2 + 5)
                cb.onPrepareActionMode(modo, modo.menu)
                cb.onPrepareActionMode(modo, modo.menu)
            }
            esperarAte(scenario, "sem novo arraste, o reajuste desce a lista") { a -> lista(a).translationY > t0 }
            // Fecha com Destacar: a barra some e a lista volta ao lugar.
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "lista volta ao lugar") { a -> lista(a).translationY == 0f }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun subirAFolgaDoFimNaoQuicaOTexto() {
        // rb-67/7: a descida vira espaço depois do último parágrafo (rb-51). Uma seleção nova que não precisa de
        // descida faz a lista subir, e o fim da lista não pode empurrar o texto para baixo no meio da subida.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { lista(it).scrollToPosition(PARAGRAFOS.lastIndex) }
            esperarAte(scenario, "fim da lista na tela") { a ->
                !lista(a).canScrollVertically(1) && textoEm(lista(a), PARAGRAFOS.lastIndex) != null
            }
            var primeiro = -1
            scenario.onActivity { a ->
                primeiro = (lista(a).layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()
            }
            // Seleção no primeiro parágrafo visível: a lista desce, e o espaço do fim leva a descida.
            lateinit var primeiroMenu: ModoFalso
            scenario.onActivity { a ->
                primeiroMenu = abrirModoFalso(a, selecionarComFoco(lista(a), primeiro, 0, 5))
            }
            esperarAte(scenario, "lista desce para a seleção") { a -> lista(a).translationY > 0f }
            esperarAte(scenario, "espaço do fim leva a descida") { a -> listaDoLeitor(a).descidaDaSelecao > 0 }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            var inicial = 0f
            scenario.onActivity { a -> inicial = topoNaTelaDoUltimo(a) }
            // Seleção nova no último parágrafo, abaixo da barra: sessão nova, sem descida. A lista sobe ao início.
            scenario.onActivity { a ->
                primeiroMenu.finish()
                abrirModoFalso(a, selecionarComFoco(lista(a), PARAGRAFOS.lastIndex, 0, 5))
            }
            val quadros = mutableListOf<Float>()
            repeat(40) {
                scenario.onActivity { a -> quadros += topoNaTelaDoUltimo(a) }
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            }
            esperarAte(scenario, "lista sobe para a nova seleção") { a -> lista(a).translationY == 0f }
            scenario.onActivity { a -> quadros += topoNaTelaDoUltimo(a) }
            // Quadro a quadro, o texto não desce acima do valor de antes e não volta a descer depois de ter subido.
            assertTrue("Quadros: $quadros", quadros.all { it <= inicial + 0.5f })
            assertTrue("Quadros: $quadros", quadros.zipWithNext().all { (antes, depois) -> depois <= antes + 0.5f })
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /** Topo na tela do último parágrafo (o item é o próprio TextView), com a translação da lista (rb-67/7). */
    private fun topoNaTelaDoUltimo(a: ReaderActivity): Float {
        val posTela = IntArray(2)
        checkNotNull(tvEm(lista(a), PARAGRAFOS.lastIndex)).getLocationOnScreen(posTela)
        return posTela[1].toFloat()
    }

    @Test
    fun repinturaQueChegaComODedoNoParagrafoNaoReescreveOTexto() {
        // rb-53: a sincronia repinta o parágrafo que está sendo lido. Se a repintura chega com o dedo já sobre ele,
        // o texto fica como está (o toque longo precisa da posição do texto) e a repintura sai quando o toque acaba.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { a ->
                modeloDe(a).setParagrafoSyncAtual(2)
                modeloDe(a).setProgressPct(0.5f)
            }
            // A barra de sincronia (LayerDrawable no fundo) mostra que a repintura já chegou ao parágrafo 2.
            esperarAte(scenario, "parágrafo 2 com a sincronia e o progresso") { a ->
                fundoDoParagrafo(lista(a), 2) is LayerDrawable && tvEm(lista(a), 2)?.text is Spannable
            }

            // Tudo num único onActivity: em chamadas separadas, o Robolectric roda o layout pendente antes do DOWN,
            // e a repintura chega antes do toque (o caso que este teste não quer).
            var antes: CharSequence? = null
            val t0 = 10_000L
            scenario.onActivity { a ->
                val rv = lista(a)
                antes = requireNotNull(tvEm(rv, 2)).text
                // Repintura emitida antes do DOWN: fica pendente até o layout, que roda depois do toque.
                rv.adapter?.notifyItemChanged(2)
                assertTrue("A repintura deveria estar pendente antes do toque", rv.hasPendingAdapterUpdates())
                despacharToque(rv, 2, MotionEvent.ACTION_DOWN, t0, t0)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> assertSame(antes, tvEm(lista(a), 2)?.text) }

            // Dedo solto (CANCEL, como no outro teste de sincronia): a repintura adiada aplica o texto de novo.
            evento(scenario, 2, MotionEvent.ACTION_CANCEL, t0, t0 + 50L)
            esperarAte(scenario, "repintura adiada aplicada ao soltar o dedo") { a ->
                val agora = tvEm(lista(a), 2)?.text
                agora != null && agora !== antes
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun toqueLongoNaoAmpliaSelecaoDeParagrafos() {
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { modeloDe(it).onParagrafoLongPress(1) }
            esperarAte(scenario, "barra com 1 parágrafo") { a ->
                barraDeSelecaoVisivel(a) && textoDaBarra(a) == plural(a, 1)
            }

            // Toque longo sobre o parágrafo 3: não vale como "ampliar" (o toque que falhou em selecionar não é clique).
            val limite = ViewConfiguration.getLongPressTimeout().toLong()
            val inicioLongo = 10_000L
            evento(scenario, 3, MotionEvent.ACTION_DOWN, inicioLongo, inicioLongo)
            evento(scenario, 3, MotionEvent.ACTION_UP, inicioLongo, inicioLongo + 2 * limite)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { assertEquals(plural(it, 1), textoDaBarra(it)) }

            // Toque curto, cinco segundos depois: amplia a seleção até o parágrafo 3.
            val inicioCurto = inicioLongo + 5_000L
            evento(scenario, 3, MotionEvent.ACTION_DOWN, inicioCurto, inicioCurto)
            evento(scenario, 3, MotionEvent.ACTION_UP, inicioCurto, inicioCurto + 50L)
            esperarAte(scenario, "toque curto amplia a seleção até o parágrafo 3") { a ->
                textoDaBarra(a) == plural(a, 3)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun toqueCurtoUnicoAgeNoParagrafoSemFoco() {
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { modeloDe(it).onParagrafoLongPress(1) }
            esperarAte(scenario, "barra com 1 parágrafo") { a ->
                barraDeSelecaoVisivel(a) && textoDaBarra(a) == plural(a, 1)
            }

            // O parágrafo 3 começa sem foco. Antes, o 1º toque só pegava o foco
            // e o clique vinha no 2º (rb-42).
            scenario.onActivity { a ->
                val tv3 = (lista(a).findViewHolderForAdapterPosition(3) as ParagrafoAdapter.VHLeitura).tv
                assertFalse(tv3.isFocused)
            }

            // Um toque só, curto: já amplia a seleção até o parágrafo 3.
            val t0 = 10_000L
            evento(scenario, 3, MotionEvent.ACTION_DOWN, t0, t0)
            evento(scenario, 3, MotionEvent.ACTION_UP, t0, t0 + 50L)
            esperarAte(scenario, "um toque curto já amplia até o parágrafo 3") { a ->
                textoDaBarra(a) == plural(a, 3)
            }

            // Segundo toque, agora com foco: também gera o performClick, que não pode disparar de novo.
            // O 3 era o fim, então tocar nele encolhe a seleção para o início. Se o clique duplicasse, ficaria em 3.
            val t1 = t0 + 5_000L
            evento(scenario, 3, MotionEvent.ACTION_DOWN, t1, t1)
            evento(scenario, 3, MotionEvent.ACTION_UP, t1, t1 + 50L)
            esperarAte(scenario, "segundo toque encolhe a seleção para 1") { a ->
                textoDaBarra(a) == plural(a, 1)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            scenario.onActivity { assertEquals(plural(it, 1), textoDaBarra(it)) }

            // Arraste curto no parágrafo 4, acima do slop: não é toque, então a seleção não muda.
            val t2 = t1 + 5_000L
            val slop = ViewConfiguration.get(app).scaledTouchSlop.toFloat()
            evento(scenario, 4, MotionEvent.ACTION_DOWN, t2, t2)
            evento(scenario, 4, MotionEvent.ACTION_MOVE, t2, t2 + 20L, dx = 3 * slop)
            evento(scenario, 4, MotionEvent.ACTION_UP, t2, t2 + 50L, dx = 3 * slop)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { assertEquals(plural(it, 1), textoDaBarra(it)) }

            // Fora de qualquer toque, o clique de acessibilidade (TalkBack, Switch) lê dali, sem toque.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            scenario.onActivity { a ->
                val tv4 = (lista(a).findViewHolderForAdapterPosition(4) as ParagrafoAdapter.VHLeitura).tv
                tv4.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
            }
            esperarAte(scenario, "clique de acessibilidade amplia até o parágrafo 4") { a ->
                textoDaBarra(a) == plural(a, 4)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun paragrafoComFocoNaoPuxaAListaNaRolagemManual() {
        // rb-55: com o dedo, o parágrafo tocado tem foco. O setText da guiada não pode puxar a lista de volta a ele.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            // O modo de toque é do ViewRootImpl: sem ele, o pedido não é ignorado. Se o Robolectric não entrar nele
            // mesmo forçando, o teste é pulado (Assume), e a regra fica coberta pelos testes da JVM.
            var noModoDeToque = false
            scenario.onActivity { a -> noModoDeToque = lista(a).isInTouchMode }
            if (!noModoDeToque) {
                scenario.onActivity { a -> entrarNoModoDeToque(a) }
                scenario.onActivity { a -> noModoDeToque = lista(a).isInTouchMode }
            }
            assumeTrue("Robolectric não entrou no modo de toque", noModoDeToque)

            // O foco antes de rolar: é ele que faz o LayoutManager mostrar o parágrafo 3 inteiro.
            scenario.onActivity { a ->
                (lista(a).layoutManager as LinearLayoutManager).scrollToPositionWithOffset(3, 0)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> tvEm(lista(a), 3)!!.requestFocus() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            // Meia altura do parágrafo para cima: a 1ª linha dele sai por cima, com o foco ainda nele.
            scenario.onActivity { a -> lista(a).scrollBy(0, tvEm(lista(a), 3)!!.height / 2) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            var topoAntes = 0
            scenario.onActivity { a ->
                val tv3 = tvEm(lista(a), 3)!!
                topoAntes = tv3.top
                assertTrue("o parágrafo 3 deveria estar cortado por cima", topoAntes < 0)
                assertTrue(tv3.isFocused)
            }

            // (a) Pedido direto de mostrar o topo do parágrafo, sem seleção: a lista não rola. É a prova deste teste.
            scenario.onActivity { a -> tvEm(lista(a), 3)!!.requestRectangleOnScreen(Rect(0, 0, 1, 1), true) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> assertEquals(topoAntes, tvEm(lista(a), 3)!!.top) }

            // (b) Ponta a ponta: a sincronia repinta o parágrafo 3 com setText. Depende de o Robolectric despachar o
            // onPreDraw; por isso a prova certa é a (a).
            scenario.onActivity { a ->
                modeloDe(a).setParagrafoSyncAtual(3)
                modeloDe(a).setProgressPct(0.5f)
            }
            esperarAte(scenario, "sincronia no parágrafo 3") { a -> fundoDoParagrafo(lista(a), 3) is LayerDrawable }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            scenario.onActivity { a -> assertEquals(topoAntes, tvEm(lista(a), 3)!!.top) }

            // (c) Com seleção, o pedido das alças vale: a lista rola para mostrar o topo do trecho.
            scenario.onActivity { a ->
                val tv3 = tvEm(lista(a), 3)!!
                Selection.setSelection(tv3.text as Spannable, 0, 5)
                tv3.requestRectangleOnScreen(Rect(0, 0, 1, 1), true)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> assertTrue(tvEm(lista(a), 3)!!.top > topoAntes) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun selecaoSemDonoSomeERepinturaSai() {
        // rb-54: seleção sem foco é órfã e some; nada fica preso (repintura de sincronia, textoEmUso).
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }

            // R1: o foco que sai do parágrafo 1 desfaz a seleção dele, sem menu.
            scenario.onActivity { a -> selecionarComFoco(lista(a), 1, 0, 5) }
            scenario.onActivity { a -> tvEm(lista(a), 3)!!.requestFocus() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> assertFalse(tvEm(lista(a), 1)!!.hasSelection()) }

            // R2: seleção sem foco no parágrafo 1 (órfã) não sobrevive ao rebind.
            scenario.onActivity { a ->
                Selection.setSelection(tvEm(lista(a), 1)!!.text as Spannable, 0, 5)
                lista(a).adapter?.notifyItemChanged(1)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> assertFalse(tvEm(lista(a), 1)!!.hasSelection()) }

            // R4: a seleção com foco segura a sincronia; quando o foco sai, a sincronia é aplicada e nada fica preso.
            scenario.onActivity { a -> selecionarComFoco(lista(a), 2, 0, 5) }
            scenario.onActivity { a ->
                modeloDe(a).setParagrafoSyncAtual(2)
                modeloDe(a).setProgressPct(0.5f)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a ->
                assertFalse(fundoDoParagrafo(lista(a), 2) is LayerDrawable)
                assertTrue(listaDoLeitor(a).textoEmUso)
            }
            scenario.onActivity { a -> tvEm(lista(a), 0)!!.requestFocus() }
            esperarAte(scenario, "sincronia aplicada e nada preso depois de soltar a seleção") { a ->
                val rv = listaDoLeitor(a)
                fundoDoParagrafo(rv, 2) is LayerDrawable && !rv.textoEmUso && tvEm(rv, 2)?.hasSelection() != true
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun barraVoltaComASelecaoVivaSemOModo() {
        // rb-54: o Editor para o modo do sistema preservando a seleção, e a barra segue a seleção viva.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            val esperaDoDuploToque = Duration.ofMillis(ViewConfiguration.getDoubleTapTimeout().toLong() + 200L)

            // R3: o modo fecha com a seleção no parágrafo 2: a barra continua, sem o menu, e a seleção fica.
            var modo: ModoFalso? = null
            scenario.onActivity { a -> modo = abrirModoFalso(a, selecionarComFoco(lista(a), 2, 0, 5)) }
            esperarAte(scenario, "barra própria com o modo aberto") { a -> barraDaSelecaoTextoVisivel(a) }
            scenario.onActivity { modo!!.finish() }
            shadowOf(Looper.getMainLooper()).idleFor(esperaDoDuploToque)
            scenario.onActivity { a ->
                assertTrue(barraDaSelecaoTextoVisivel(a))
                assertEquals(0, listaDoLeitor(a).selecoesAbertas)
                assertTrue(tvEm(lista(a), 2)!!.hasSelection())
            }

            // Destacar pela barra, sem o modo: abre o diálogo, desfaz a seleção e esconde a barra.
            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "destacar sem o modo esconde a barra e desfaz a seleção") { a ->
                !barraDaSelecaoTextoVisivel(a) && tvEm(lista(a), 2)?.hasSelection() != true &&
                    lista(a).translationY == 0f
            }
            scenario.onActivity { assertTrue(ShadowDialog.getLatestDialog()?.isShowing == true) }

            // Voltar com a seleção viva e sem o modo: desfaz a seleção, e o Leitor continua aberto.
            scenario.onActivity { a ->
                ShadowDialog.getLatestDialog()?.dismiss()
                modo = abrirModoFalso(a, selecionarComFoco(lista(a), 1, 0, 5))
                modo!!.finish()
            }
            shadowOf(Looper.getMainLooper()).idleFor(esperaDoDuploToque)
            scenario.onActivity { a -> assertTrue(barraDaSelecaoTextoVisivel(a)) }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a ->
                assertFalse(a.isFinishing)
                assertFalse(tvEm(lista(a), 1)!!.hasSelection())
                assertFalse(barraDaSelecaoTextoVisivel(a))
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun trechoGuardadoFicaComABarraQuandoOParagrafoSaiDaTela() {
        // rb-58 (R1, R2): o parágrafo selecionado sai da tela e o trecho fica guardado, com a barra. Voltando, pinta.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)
            scenario.onActivity { a ->
                val guardada = listaDoLeitor(a).guardada
                assertEquals(1, guardada.posicao)
                assertEquals(0, guardada.inicio)
                assertEquals(5, guardada.fim)
                assertTrue(barraDaSelecaoTextoVisivel(a))
            }
            // Nenhum TextView da tela fica com seleção nativa: a seleção saiu junto com o parágrafo.
            esperarAte(scenario, "sem seleção nativa na tela") { a ->
                (0 until lista(a).childCount).none { (lista(a).getChildAt(it) as? TextView)?.hasSelection() == true }
            }

            // R2: rolar de volta mostra o trecho pintado, e ele sobrevive a uma repintura do item.
            scenario.onActivity { lista(it).scrollToPosition(0) }
            esperarAte(scenario, "parágrafo 1 de volta com o trecho pintado") { a ->
                tvEm(lista(a), 1) != null && spansDoTrecho(tvEm(lista(a), 1)!!).size == 1
            }
            scenario.onActivity { a ->
                val tv = tvEm(lista(a), 1)!!
                val span = spansDoTrecho(tv).single()
                assertEquals(0, (tv.text as Spannable).getSpanStart(span))
                assertEquals(5, (tv.text as Spannable).getSpanEnd(span))
                assertTrue(barraDaSelecaoTextoVisivel(a))
            }
            scenario.onActivity { lista(it).adapter?.notifyItemChanged(1) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> assertEquals(1, spansDoTrecho(tvEm(lista(a), 1)!!).size) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun destacarPelaBarraUsaOTrechoGuardadoEEsconde() {
        // rb-58 (R3): a ação da barra age sobre o trecho guardado; depois dela, a barra some e nada fica pintado.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)

            scenario.onActivity { it.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "destacar esconde a barra e limpa o trecho") { a ->
                !barraDaSelecaoTextoVisivel(a) && !listaDoLeitor(a).guardada.ativa && lista(a).translationY == 0f
            }
            scenario.onActivity { a ->
                assertTrue(ShadowDialog.getLatestDialog()?.isShowing == true)
                val lista = lista(a)
                assertTrue(
                    (0 until lista.childCount).none { spansDoTrecho(lista.getChildAt(it) as TextView).isNotEmpty() },
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun focoNoBotaoDaBarraNaoDesfazASelecao() {
        // rb-57: com teclado ou D-pad, o foco que vai do parágrafo selecionado para um botão da barra não desfaz a
        // seleção: o clique ainda acha o trecho.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { a ->
                selecionarComFoco(lista(a), 1, 0, 5)
                listaDoLeitor(a).liberarDepois()
            }
            esperarAte(scenario, "barra sem menu com a seleção viva") { a -> barraDaSelecaoTextoVisivel(a) }

            // D-pad: sai do modo de toque, e o foco vai para o botão Destacar da barra.
            scenario.onActivity { a ->
                definirModoDeToque(a, toque = false)
                val botao = a.findViewById<View>(R.id.btnSelecaoTextoDestacar)
                botao.requestFocus()
                // Sem o foco no botão, o teste não prova nada (o modo de toque é por reflexão).
                assumeTrue("botão não pegou foco (modo de toque)", botao.isFocused)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a ->
                assertTrue(tvEm(lista(a), 1)!!.hasSelection())
                assertTrue(barraDaSelecaoTextoVisivel(a))
            }
            // Com o foco no botão, o clique ainda acha o trecho: abre o Destacar e a seleção sai.
            scenario.onActivity { a -> a.findViewById<View>(R.id.btnSelecaoTextoDestacar).performClick() }
            esperarAte(scenario, "destacar abre e a seleção sai") { a ->
                ShadowDialog.getLatestDialog()?.isShowing == true && tvEm(lista(a), 1)?.hasSelection() == false
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun focoNoBotaoDaBarraVoltaDesfazASelecaoSemSairDoLeitor() {
        // rb-57: com o foco num botão da barra, o Voltar desfaz a seleção viva e não sai do Leitor.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            scenario.onActivity { a ->
                selecionarComFoco(lista(a), 1, 0, 5)
                listaDoLeitor(a).liberarDepois()
            }
            esperarAte(scenario, "barra sem menu com a seleção viva") { a -> barraDaSelecaoTextoVisivel(a) }

            scenario.onActivity { a ->
                definirModoDeToque(a, toque = false)
                val botao = a.findViewById<View>(R.id.btnSelecaoTextoDestacar)
                botao.requestFocus()
                assumeTrue("botão não pegou foco (modo de toque)", botao.isFocused)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
            esperarAte(scenario, "voltar desfaz a seleção e esconde a barra") { a ->
                tvEm(lista(a), 1)?.hasSelection() == false && !barraDaSelecaoTextoVisivel(a)
            }
            scenario.onActivity { a -> assertFalse(a.isFinishing) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun voltarLimpaOTrechoGuardadoEOLeitorFica() {
        // rb-58 (R4): Voltar com o trecho guardado limpa o trecho e não fecha o Leitor.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)

            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            esperarAte(scenario, "voltar limpa o trecho e esconde a barra") { a ->
                !listaDoLeitor(a).guardada.ativa && !barraDaSelecaoTextoVisivel(a)
            }
            scenario.onActivity { a -> assertFalse(a.isFinishing) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun voltarComFocoNaBarraELTrechoGuardadoLimpaTudoDeUmaVez() {
        // rb-57 com rb-58: a seleção antiga (no TextView desanexado) e o trecho guardado saem juntos num Voltar, e a
        // barra some. Antes, o Voltar só desfazia a seleção e o trecho ficava até um segundo Voltar.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)

            scenario.onActivity { a ->
                definirModoDeToque(a, toque = false)
                val botao = a.findViewById<View>(R.id.btnSelecaoTextoDestacar)
                botao.requestFocus()
                assumeTrue("botão não pegou foco (modo de toque)", botao.isFocused)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
            esperarAte(scenario, "um voltar limpa a seleção e o trecho e esconde a barra") { a ->
                !listaDoLeitor(a).guardada.ativa && !barraDaSelecaoTextoVisivel(a) &&
                    listaDoLeitor(a).textoComSelecaoViva == null
            }
            scenario.onActivity { a -> assertFalse(a.isFinishing) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun toqueCurtoLimpaOTrechoGuardadoSemLerOParagrafo() {
        // rb-58 (R5): um toque curto limpa o trecho guardado, sem ler dali nem mexer na seleção da ViewModel.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)
            // Seleção de vários parágrafos aberta num parágrafo inteiro na tela (k). Um toque que lesse ampliaria a
            // seleção até o alvo, que é outro parágrafo inteiro na tela: é isso que o teste confere.
            var k = -1
            var alvo = -1
            scenario.onActivity { a ->
                val inteiros = paragrafosInteirosNaTela(lista(a))
                assertTrue("dois parágrafos inteiros na tela", inteiros.size >= 2)
                k = inteiros[0]
                alvo = inteiros[1]
                modeloDe(a).onParagrafoLongPress(k)
            }
            var inicioAntes: Int? = null
            var fimAntes: Int? = null
            var sincAntes = -1
            scenario.onActivity { a ->
                inicioAntes = modeloDe(a).uiState.value.selecaoInicio
                fimAntes = modeloDe(a).uiState.value.selecaoFim
                sincAntes = modeloDe(a).uiState.value.paragrafoSyncAtual
            }
            assertEquals(k, inicioAntes)
            assertEquals(k, fimAntes)

            evento(scenario, alvo, MotionEvent.ACTION_DOWN, 1_000L, 1_000L)
            evento(scenario, alvo, MotionEvent.ACTION_UP, 1_000L, 1_050L)
            esperarAte(scenario, "toque curto limpa o trecho e esconde a barra") { a ->
                !listaDoLeitor(a).guardada.ativa && !barraDaSelecaoTextoVisivel(a)
            }
            scenario.onActivity { a ->
                assertEquals(inicioAntes, modeloDe(a).uiState.value.selecaoInicio)
                assertEquals(fimAntes, modeloDe(a).uiState.value.selecaoFim)
                assertEquals(sincAntes, modeloDe(a).uiState.value.paragrafoSyncAtual)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun toqueCurtoNoTrechoGuardadoReabreASelecao() {
        // rb-60: um toque curto dentro do trecho guardado traz a seleção de volta, no mesmo trecho, com foco e com a
        // barra. O guardado sai (ele virou seleção viva).
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)
            scenario.onActivity { lista(it).scrollToPosition(0) }
            esperarAte(scenario, "parágrafo 1 de volta com o trecho pintado") { a ->
                tvEm(lista(a), 1) != null && spansDoTrecho(tvEm(lista(a), 1)!!).size == 1
            }
            var ponto = 0f to 0f
            scenario.onActivity { a -> ponto = pontoNoCaractere(tvEm(lista(a), 1)!!, 1) }
            scenario.onActivity { a -> toqueNaLista(lista(a), ponto, MotionEvent.ACTION_DOWN, 1_000L, 1_000L) }
            scenario.onActivity { a -> toqueNaLista(lista(a), ponto, MotionEvent.ACTION_UP, 1_000L, 1_050L) }
            esperarAte(scenario, "toque no trecho tira o guardado e reabre a seleção com a barra") { a ->
                !listaDoLeitor(a).guardada.ativa && barraDaSelecaoTextoVisivel(a)
            }
            scenario.onActivity { a ->
                val tv = tvEm(lista(a), 1)!!
                assertTrue("O parágrafo deveria ter o foco depois do toque", tv.isFocused)
                assertEquals("A seleção reaberta deveria ser o trecho guardado", 0, tv.selectionStart)
                assertEquals("A seleção reaberta deveria ser o trecho guardado", 5, tv.selectionEnd)
                assertEquals(0, spansDoTrecho(tv).size)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun trechoGuardadoInteiroNaTelaVoltaSozinhoQuandoAListaPara() {
        // rb-60b (1): o trecho guardado volta com o parágrafo inteiro na área útil, e a seleção nativa volta sem toque
        // quando a lista para. A lista não é rolada aqui: a conferência é disparada pelo liberarDepois (ver abaixo).
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)
            scenario.onActivity { a -> rolarParaParagrafoUmComFolga(a, folgaDp = 64) }
            esperarAte(scenario, "parágrafo 1 de volta com o trecho pintado") { a ->
                tvEm(lista(a), 1) != null && spansDoTrecho(tvEm(lista(a), 1)!!).size == 1
            }
            scenario.onActivity { a ->
                val tv = tvEm(lista(a), 1)!!
                val limite = limiteDaAreaNaTela(a)
                assertTrue(
                    "Pré-condição: a linha 0 (${linha0NaTela(tv)}) deveria ficar abaixo da barra ($limite)",
                    linha0NaTela(tv) >= limite,
                )
                // Mede como a produção mede (rb-60b): o TEXTO do trecho inteiro na área útil. A caixa da linha do fim
                // pode passar um pouco da barra sem que isso impeça a reabertura, então não é exigida aqui.
                val medidas = checkNotNull(medidasDaReabertura(a)) {
                    "Pré-condição: o trecho guardado não foi medido. ${diagnosticoDaReabertura(a)}"
                }
                assertEquals(
                    "Pré-condição: a barra deveria estar visível. ${diagnosticoDaReabertura(a)}",
                    limite,
                    medidas.limiteDaBarra,
                )
                assertTrue(
                    "Pré-condição: o trecho inteiro deveria estar na área útil. ${diagnosticoDaReabertura(a)}",
                    medidas.trechoInteiroNaTela,
                )
            }
            scenario.onActivity { a -> focarOutroParagrafoInteiro(a, 1) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> conferirFocoNaLista(a) }
            var antes = 0
            scenario.onActivity { a -> antes = lista(a).computeVerticalScrollOffset() }
            esperarAte(scenario, "lista parada") { a ->
                lista(a).scrollState == RecyclerView.SCROLL_STATE_IDLE
            }
            // A conferência roda no fim da rolagem (OnScrollListener do SelecaoSemMenu, no IDLE). No Robolectric, uma
            // rolagem de 1 px não passa por SETTLING até IDLE, e com o trecho no limite da barra ela o tiraria da área
            // útil. Por isso não há rolagem: o liberarDepois é o mesmo gatilho que o fim de uma rolagem real dispara.
            scenario.onActivity { listaDoLeitor(it).liberarDepois() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            esperarAte(
                scenario,
                "lista parada e alças de volta sem toque",
                { a -> diagnosticoDaReabertura(a) },
            ) { a ->
                lista(a).scrollState == RecyclerView.SCROLL_STATE_IDLE && !listaDoLeitor(a).guardada.ativa &&
                    tvEm(lista(a), 1)?.hasSelection() == true
            }
            scenario.onActivity { a ->
                val tv = tvEm(lista(a), 1)!!
                assertTrue("O parágrafo deveria ter o foco", tv.isFocused)
                assertEquals("A seleção deveria ser o trecho guardado", 0, tv.selectionStart)
                assertEquals("A seleção deveria ser o trecho guardado", 5, tv.selectionEnd)
                assertEquals(0, spansDoTrecho(tv).size)
                assertTrue(barraDaSelecaoTextoVisivel(a))
                assertEquals(
                    "A lista não deveria ter rolado (antes ${antes})",
                    antes,
                    lista(a).computeVerticalScrollOffset(),
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun trechoGuardadoSobABarraNaoVoltaSozinho() {
        // rb-60b (2): com a primeira linha sob a barra, o trecho fica guardado e pintado quando a lista para.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)
            scenario.onActivity { a -> rolarParaParagrafoUmComFolga(a, folgaDp = -24) }
            esperarAte(scenario, "parágrafo 1 de volta com o trecho pintado") { a ->
                tvEm(lista(a), 1) != null && spansDoTrecho(tvEm(lista(a), 1)!!).size == 1
            }
            scenario.onActivity { a ->
                val tv = tvEm(lista(a), 1)!!
                val limite = limiteDaAreaNaTela(a)
                assertTrue(
                    "Pré-condição: a linha 0 (${linha0NaTela(tv)}) deveria ficar sob a barra ($limite)",
                    linha0NaTela(tv) < limite,
                )
            }
            scenario.onActivity { a -> focarOutroParagrafoInteiro(a, 1) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> conferirFocoNaLista(a) }
            // Sem rolagem (ver o teste 1): a lista já está parada, e o liberarDepois é o gatilho do fim da rolagem.
            esperarAte(scenario, "lista parada") { lista(it).scrollState == RecyclerView.SCROLL_STATE_IDLE }
            scenario.onActivity { listaDoLeitor(it).liberarDepois() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            scenario.onActivity { a ->
                assertTrue("Sob a barra, o trecho deveria continuar guardado", listaDoLeitor(a).guardada.ativa)
                val tv = tvEm(lista(a), 1)!!
                assertFalse("Sob a barra, a seleção não deveria voltar sozinha", tv.hasSelection())
                assertEquals(1, spansDoTrecho(tv).size)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun comDedoNaTelaOTrechoNaoVoltaSozinho() {
        // rb-60b (3): com o dedo na lista, a conferência não reabre. Ao levantar o dedo (CANCEL), a seleção volta.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)
            scenario.onActivity { a -> rolarParaParagrafoUmComFolga(a, folgaDp = 64) }
            esperarAte(scenario, "parágrafo 1 de volta com o trecho pintado") { a ->
                tvEm(lista(a), 1) != null && spansDoTrecho(tvEm(lista(a), 1)!!).size == 1
            }
            // O foco vai para o outro parágrafo inteiro, e o DOWN e o CANCEL vão para ele: o toque não muda o foco.
            var outro = -1
            scenario.onActivity { a -> outro = focarOutroParagrafoInteiro(a, 1) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> conferirFocoNaLista(a) }
            // DOWN num outro parágrafo da tela, e a conferência rodando com o dedo ainda na lista.
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                despacharToque(rv, outro, MotionEvent.ACTION_DOWN, 1_000L, 1_000L)
                rv.liberarDepois()
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            scenario.onActivity { a ->
                assertTrue("Com o dedo na tela, o trecho deveria continuar guardado", listaDoLeitor(a).guardada.ativa)
                assertFalse(tvEm(lista(a), 1)?.hasSelection() == true)
            }
            scenario.onActivity { a -> despacharToque(listaDoLeitor(a), outro, MotionEvent.ACTION_CANCEL, 1_000L, 1_300L) }
            esperarAte(scenario, "sem o dedo, o trecho volta com as alças") { a ->
                !listaDoLeitor(a).guardada.ativa && tvEm(lista(a), 1)?.hasSelection() == true
            }
            scenario.onActivity { a ->
                val tv = tvEm(lista(a), 1)!!
                assertEquals(0, tv.selectionStart)
                assertEquals(5, tv.selectionEnd)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun trechoGuardadoComFocoForaDaListaNaoVoltaSozinho() {
        // rb-60b (5): a mesma posição do caso 1, mas com o foco num botão fora da lista (busca, barra, teclado).
        // Com o foco fora, a conferência não reabre: o trecho continua guardado e sem seleção, com a lista parada.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)
            scenario.onActivity { a -> rolarParaParagrafoUmComFolga(a, folgaDp = 64) }
            esperarAte(scenario, "parágrafo 1 de volta com o trecho pintado") { a ->
                tvEm(lista(a), 1) != null && spansDoTrecho(tvEm(lista(a), 1)!!).size == 1
            }
            // Com o trecho inteiro na área útil, quem impede a reabertura é só o foco fora da lista.
            scenario.onActivity { a ->
                val medidas = checkNotNull(medidasDaReabertura(a)) {
                    "Pré-condição: o trecho guardado não foi medido. ${diagnosticoDaReabertura(a)}"
                }
                assertTrue(
                    "Pré-condição: o trecho inteiro deveria estar na área útil. ${diagnosticoDaReabertura(a)}",
                    medidas.trechoInteiroNaTela,
                )
            }
            scenario.onActivity { a ->
                // Sem o foco no botão, o teste não prova nada (o modo de toque é por reflexão, como no rb-57).
                definirModoDeToque(a, toque = false)
                val botao = a.findViewById<View>(R.id.btnReaderVoltar)
                botao.requestFocus()
                assumeTrue("botão não pegou foco (modo de toque)", botao.isFocused)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a ->
                assertTrue("Pré-condição: o trecho deveria continuar guardado", listaDoLeitor(a).guardada.ativa)
            }
            // Sem rolagem (ver o teste 1): a lista já está parada, e o liberarDepois é o gatilho do fim da rolagem.
            esperarAte(scenario, "lista parada") { lista(it).scrollState == RecyclerView.SCROLL_STATE_IDLE }
            scenario.onActivity { listaDoLeitor(it).liberarDepois() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            scenario.onActivity { a ->
                assertTrue(
                    "Com o foco fora da lista, o trecho deveria continuar guardado",
                    listaDoLeitor(a).guardada.ativa,
                )
                val tv = tvEm(lista(a), 1)!!
                assertFalse("Com o foco fora da lista, a seleção não deveria voltar sozinha", tv.hasSelection())
                assertEquals(1, spansDoTrecho(tv).size)
                assertTrue(
                    "O foco deveria continuar no botão Voltar",
                    a.findViewById<View>(R.id.btnReaderVoltar).isFocused,
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun toqueQueParaOFlingNaoLimpaOTrechoGuardado() {
        // rb-60b (4): o toque que para um fling (lista rolando no DOWN) não limpa o trecho nem lê o parágrafo. Quando a
        // lista para, com o trecho inteiro na área útil, a seleção volta sozinha (rb-60 e rb-60b).
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)
            scenario.onActivity { a -> rolarParaParagrafoUmComFolga(a, folgaDp = 64) }
            esperarAte(scenario, "parágrafo 1 de volta com o trecho pintado") { a ->
                tvEm(lista(a), 1) != null && spansDoTrecho(tvEm(lista(a), 1)!!).size == 1
            }
            scenario.onActivity { a -> focarOutroParagrafoInteiro(a, 1) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            scenario.onActivity { a -> conferirFocoNaLista(a) }
            var ponto = 0f to 0f
            var sincAntes = -1
            scenario.onActivity { a ->
                ponto = pontoNoCaractere(tvEm(lista(a), 1)!!, 1)
                sincAntes = modeloDe(a).uiState.value.paragrafoSyncAtual
            }
            // Fling e DOWN no mesmo despacho: sem deixar a lista andar entre os dois.
            scenario.onActivity { a ->
                lista(a).fling(0, 8_000)
                assertEquals(
                    "O fling deveria deixar a lista em SETTLING antes do toque",
                    RecyclerView.SCROLL_STATE_SETTLING,
                    lista(a).scrollState,
                )
                toqueNaLista(lista(a), ponto, MotionEvent.ACTION_DOWN, 1_000L, 1_000L)
            }
            scenario.onActivity { a -> toqueNaLista(lista(a), ponto, MotionEvent.ACTION_UP, 1_000L, 1_050L) }
            esperarAte(scenario, "o fim do fling devolve as alças do trecho") { a ->
                !listaDoLeitor(a).guardada.ativa && lista(a).scrollState == RecyclerView.SCROLL_STATE_IDLE &&
                    tvEm(lista(a), 1)?.hasSelection() == true
            }
            scenario.onActivity { a ->
                val tv = tvEm(lista(a), 1)!!
                assertEquals(0, tv.selectionStart)
                assertEquals(5, tv.selectionEnd)
                assertTrue(barraDaSelecaoTextoVisivel(a))
                assertEquals(
                    "O toque que para o fling não deveria ler o parágrafo",
                    sincAntes,
                    modeloDe(a).uiState.value.paragrafoSyncAtual,
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun toqueNoMesmoParagrafoForaDoTrechoLimpaOGuardado() {
        // rb-60: o toque fora do trecho, no mesmo parágrafo, continua limpando (rb-58 R5) e não reabre a seleção.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)
            scenario.onActivity { lista(it).scrollToPosition(0) }
            esperarAte(scenario, "parágrafo 1 de volta com o trecho pintado") { a ->
                tvEm(lista(a), 1) != null && spansDoTrecho(tvEm(lista(a), 1)!!).size == 1
            }
            var ponto = 0f to 0f
            scenario.onActivity { a -> ponto = pontoNoCaractere(tvEm(lista(a), 1)!!, 10) }
            scenario.onActivity { a -> toqueNaLista(lista(a), ponto, MotionEvent.ACTION_DOWN, 1_000L, 1_000L) }
            scenario.onActivity { a -> toqueNaLista(lista(a), ponto, MotionEvent.ACTION_UP, 1_000L, 1_050L) }
            esperarAte(scenario, "toque fora do trecho limpa o guardado e esconde a barra") { a ->
                !listaDoLeitor(a).guardada.ativa && !barraDaSelecaoTextoVisivel(a)
            }
            scenario.onActivity { a -> assertFalse(tvEm(lista(a), 1)?.hasSelection() == true) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun listaNovaLimpaOTrechoGuardadoEEscondeABarra() {
        // rb-58 (R6): trocar a lista (aqui, o modo de edição) limpa o trecho guardado e esconde a barra.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarAte(scenario, "parágrafos na tela") { a ->
                lista(a).adapter?.itemCount == PARAGRAFOS.size && textoEm(lista(a), 0) != null
            }
            guardarTrechoDoParagrafo(scenario, 1)

            scenario.onActivity { modeloDe(it).ativarModoEdicao() }
            esperarAte(scenario, "modo de edição limpa o trecho e esconde a barra") { a ->
                !listaDoLeitor(a).guardada.ativa && !barraDaSelecaoTextoVisivel(a)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    fun autoInicioComUmCapituloTocaNoTextoLimpo() {
        // rb-15: com 0 ou 1 capítulo a guiada começa sozinha, e tem de usar os parágrafos limpos, não os brutos.
        val textosLimpos = listOf(
            "Primeira frase do livro.",
            "Segunda frase do livro.",
            "Terceira frase da história.",
            "Quarta frase do texto.",
            "Quinta frase do capítulo.",
            "Sexta frase final.",
        )
        // O bruto tem três linhas de lixo antes do texto limpo. O capítulo começa na 6ª linha do bruto.
        val textosDoBruto = listOf("Capa da edição.", "Sumário.", "Ficha técnica.") + textosLimpos
        val limpo = TextoExtraido(
            capitulos = listOf(Capitulo("Capítulo 1", 2, 5)),
            paragrafos = paragrafosSeguidos(textosLimpos),
            totalChars = textosLimpos.sumOf { it.length + 2 },
        )
        val bruto = TextoExtraido(
            capitulos = listOf(Capitulo("Capítulo 1", 5, 8)),
            paragrafos = paragrafosSeguidos(textosDoBruto),
            totalChars = textosDoBruto.sumOf { it.length + 2 },
        )
        val livro = gravarLivroNoCache(bruto, textosDoBruto, textoLimpo = limpo)

        // Voz falsa: guarda o texto pedido e espera para sempre, então ninguém chega ao MediaPlayer.
        val pedidos = CopyOnWriteArrayList<String>()
        val vozQueEspera = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
                pedidos.add(texto)
                awaitCancellation()
            }
        }
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera }
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_AUTO_START_GUIDED, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "guiada começou") {
                (GuidedPlaybackBridge.manager?.state?.value?.index ?: -1) >= 0
            }
            // O início é o capítulo no texto limpo (índice 2), não o índice do bruto.
            assertEquals(2, GuidedPlaybackBridge.manager!!.state.value.index)
            assertEquals(livro.absolutePath, GuidedPlaybackBridge.caminhoArquivo)
            // O marcador não pode sair do lugar depois de a limpeza entregar o texto.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            assertEquals(2, GuidedPlaybackBridge.manager!!.state.value.index)
            if (pedidos.isNotEmpty()) assertTrue(limpo.paragrafos[2].texto.contains(pedidos.first()))
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun anteriorNaGuiadaMostraOInicioDoParagrafoCortadoPorCima() {
        // rb-62: o ⏮ volta a um parágrafo cuja primeira linha já está acima do topo da lista. O acompanhamento tem de
        // subir até a linha narrada (como a horizontal faz), e não ficar parado porque a linha está fora da tela.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = false
        // Continuar lendo a partir do parágrafo 2 (posição salva).
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, textos.size)
        // Voz falsa que espera para sempre: a guiada fica parada no parágrafo narrado, sem avançar.
        val vozQueEspera = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
                awaitCancellation()
            }
        }
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera }
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            // A guiada começou no 2 e a lista assentou (sem rolagem animada em curso).
            esperarAte(scenario, "guiada no parágrafo 2 com a lista parada") { a ->
                (GuidedPlaybackBridge.manager?.state?.value?.index == 2) &&
                    lista(a).scrollState == RecyclerView.SCROLL_STATE_IDLE
            }
            // Mostra o parágrafo 1 (longo) desde o topo, para medir a altura dele.
            scenario.onActivity { lista(it).scrollToPosition(1) }
            esperarAte(scenario, "parágrafo 1 montado") { a -> tvEm(lista(a), 1) != null }
            var altura1 = 0
            scenario.onActivity { altura1 = tvEm(lista(it), 1)!!.height }
            // Pré-condição: o parágrafo 1 começa acima do topo, com só os últimos 100 px na tela. A base da primeira
            // linha dele fica acima de 0, ou seja, já saiu da lista.
            scenario.onActivity {
                (lista(it).layoutManager as LinearLayoutManager).scrollToPositionWithOffset(1, -(altura1 - 100))
            }
            esperarAte(scenario, "parágrafo 1 com a primeira linha cortada por cima") { a ->
                val tv = tvEm(lista(a), 1)
                tv != null && tv.top < 0 && pePrimeiraLinha(tv) < 0
            }
            // O ⏮ da barra da guiada volta para o parágrafo 1.
            scenario.onActivity { it.findViewById<View>(R.id.btnGuidedPrev).performClick() }
            esperarAte(scenario, "guiada voltou para o parágrafo 1") { _ ->
                GuidedPlaybackBridge.manager?.state?.value?.index == 1
            }
            // Depois: a primeira linha do parágrafo 1 volta para dentro da lista (abaixo do topo, no limite da altura).
            esperarAte(scenario, "primeira linha do parágrafo 1 de volta à lista") { a ->
                val rv = lista(a)
                val tv = tvEm(rv, 1)
                tv != null && pePrimeiraLinha(tv) > 0 && pePrimeiraLinha(tv) <= rv.height
            }
            scenario.onActivity { _ ->
                assertEquals(1, GuidedPlaybackBridge.manager!!.state.value.index)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun progressoQueVoltaNoMesmoParagrafoNaoSobeALista() {
        // rb-65: no mesmo parágrafo a lista só desce. Um progresso que volta (a frase seguinte do modo oração, um
        // getCurrentPosition antigo) fazia o acompanhamento subir e descer a lista; com a histerese, ela só anda para
        // a frente.
        val textos = PARAGRAFOS.toMutableList().apply { this[2] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, textos.size)
        // Voz falsa que espera para sempre: a guiada fica parada no parágrafo narrado, e só o progresso se move.
        val vozQueEspera = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
                awaitCancellation()
            }
        }
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera }
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "guiada no parágrafo 3 com a lista parada") { a ->
                (GuidedPlaybackBridge.manager?.state?.value?.index == 2) &&
                    lista(a).scrollState == RecyclerView.SCROLL_STATE_IDLE
            }
            // Leva o progresso a 0.6 e deixa a lista assentar: cada tique rola só uma parte da distância.
            val tops = mutableListOf<Int>()
            var anterior = Int.MIN_VALUE
            var parado = 0
            for (tique in 0 until 60) {
                val topo = emitirProgresso(scenario, 0.6f)
                parado = if (topo == anterior) parado + 1 else 0
                anterior = topo
                tops.add(topo)
                if (parado >= 2) break
            }
            // Pré-condição: com 0.3, a primeira linha do parágrafo 3 fica acima do topo (base <= 0). Sem a histerese,
            // o acompanhamento (rb-62) subiria a lista até ela, e este teste pegaria isso.
            scenario.onActivity { a ->
                val tv = checkNotNull(tvEm(lista(a), 2)) { "parágrafo 3 fora da lista" }
                assertTrue("A base da linha em 0.3 deveria ficar acima do topo", baseDaLinhaEm(tv, 0.3f) <= 0)
            }
            // Vai e volta entre 0.3 e 0.6 (quatro voltas). A lista só pode descer: o topo do parágrafo nunca cresce.
            for (pct in listOf(0.3f, 0.6f, 0.3f, 0.6f, 0.3f)) {
                tops.add(emitirProgresso(scenario, pct))
            }
            assertTrue(
                "A lista subiu com o progresso que voltou: topos $tops",
                tops.zipWithNext().all { (antes, depois) -> depois <= antes },
            )
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun trocaDeVozRecomecaOParagrafoESobeALista() {
        // rb-65: a troca de voz (e um trecho que falhou) recomeça o parágrafo que está sendo narrado, no mesmo índice.
        // A histerese não pode segurar a subida: o recomeço (progresso 0) traz a 1ª linha de volta para a lista.
        val textos = PARAGRAFOS.toMutableList().apply { this[2] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, textos.size)
        // Voz falsa que espera para sempre: a guiada fica parada no parágrafo narrado, e só o progresso se move.
        val vozQueEspera = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
                awaitCancellation()
            }
        }
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera }
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, true)

        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "guiada no parágrafo 3 com a lista parada") { a ->
                (GuidedPlaybackBridge.manager?.state?.value?.index == 2) &&
                    lista(a).scrollState == RecyclerView.SCROLL_STATE_IDLE
            }
            // Narração assentada a 0.6: o acompanhamento desce até a linha em leitura.
            emitirProgresso(scenario, 0.6f)
            // Pré-condição: a 1ª linha do parágrafo 3 já saiu por cima da lista (como depois de uma rolagem).
            scenario.onActivity { a ->
                val altura = checkNotNull(tvEm(lista(a), 2)) { "parágrafo 3 fora da lista" }.height
                (lista(a).layoutManager as LinearLayoutManager).scrollToPositionWithOffset(2, -(altura - 100))
            }
            esperarAte(scenario, "parágrafo 3 com a primeira linha cortada por cima") { a ->
                val tv = tvEm(lista(a), 2)
                tv != null && pePrimeiraLinha(tv) < 0
            }
            // A narração tocava (sem carregamento) antes da troca. Sem esse estado, o recomeço chegaria com
            // isLoading já true: o acompanhamento trataria a emissão como progresso (soProgresso), e o
            // indiceAcompanhado não zeraria (GuidedReadingBarController.atualizarGuidedPlayerUI). No app, a troca
            // sempre vem depois de tocar.
            scenario.onActivity { _ ->
                fluxoDoGuiada().value = GuidedState(index = 2, isPlaying = true, isLoading = false, progressPct = 0.6f)
            }
            // A troca de voz recomeça o parágrafo 3: progresso 0, mesmo índice, isLoading de novo (transição que
            // zera o indiceAcompanhado; a 1ª linha sobe nesse tique).
            scenario.onActivity { _ ->
                fluxoDoGuiada().value = GuidedState(index = 2, isPlaying = false, isLoading = true, progressPct = 0f)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            // Narração retomada no mesmo índice, com progresso baixo.
            scenario.onActivity { _ ->
                fluxoDoGuiada().value = GuidedState(index = 2, isPlaying = true, isLoading = false, progressPct = 0.01f)
            }
            esperarAte(scenario, "primeira linha do parágrafo 3 de volta à lista") { a ->
                val tv = tvEm(lista(a), 2)
                tv != null && pePrimeiraLinha(tv) > 0
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    // ── Modo páginas (rb-26b): páginas virtuais sobre a lista vertical ───────

    /** Uma linha de um parágrafo, com o topo e a base dela nas coordenadas da lista. */
    private data class LinhaNaLista(val pos: Int, val linha: Int, val topo: Int, val base: Int)

    /** Todas as linhas dos parágrafos presos à lista, em ordem (o topo cresce). */
    private fun linhasNaLista(rv: RecyclerView): List<LinhaNaLista> =
        (0 until (rv.adapter?.itemCount ?: 0)).flatMap { pos ->
            val tv = tvEm(rv, pos)
            val layout = tv?.layout
            if (tv == null || layout == null) {
                emptyList<LinhaNaLista>()
            } else {
                val y0 = tv.top + tv.totalPaddingTop
                (0 until layout.lineCount).map { i ->
                    LinhaNaLista(pos, i, y0 + layout.getLineTop(i), y0 + layout.getLineBottom(i))
                }
            }
        }

    private fun linhaNaLista(rv: RecyclerView, pos: Int, linha: Int): LinhaNaLista =
        checkNotNull(linhasNaLista(rv).firstOrNull { it.pos == pos && it.linha == linha }) {
            "linha $linha do parágrafo $pos fora da lista"
        }

    /** Primeira linha que começa no topo da página (rb-26b, passo 6): a 1ª linha inteira, na posição de agora. */
    private fun primeiraLinhaDaPagina(rv: RecyclerView): LinhaNaLista =
        checkNotNull(linhasNaLista(rv).firstOrNull { it.topo >= rv.paddingTop }) { "sem linha na página" }

    /** O cabeçalho do Leitor (toolbar, busca e capítulo), que a tela cheia recolhe nas páginas (rb-26b, passo 6). */
    private fun cabecalhoDo(a: ReaderActivity): View = a.findViewById(R.id.cabecalhoDoLeitor)

    /** O contêiner do texto (rb-66): o paddingTop dele é a reserva do cabeçalho sobreposto. */
    private fun conteudoDo(a: ReaderActivity): View = a.findViewById(R.id.conteudoDoLeitor)

    /** Espera o cabeçalho visível ou recolhido, com a lista assentada (rb-66, passo 3). */
    private fun esperarCabecalho(scenario: ActivityScenario<ReaderActivity>, descricao: String, visivel: Boolean) {
        val alvo = if (visivel) View.VISIBLE else View.GONE
        esperarAte(scenario, descricao) { a ->
            cabecalhoDo(a).visibility == alvo && !listaDoLeitor(a).isLayoutRequested
        }
    }

    /** Um deslize vertical de [dp] sobre a página, como um dedo: para baixo é positivo (mostra a barra de cima). */
    private fun deslizarNaPagina(scenario: ActivityScenario<ReaderActivity>, dp: Int) {
        scenario.onActivity { a ->
            val rv = listaDoLeitor(a)
            arrastar(rv, 0f, dp * rv.resources.displayMetrics.density)
        }
    }

    /**
     * Abre ou fecha a busca pelos botões. A busca aberta é obrigatória, então a reserva do cabeçalho liga (o conteúdo
     * ganha o paddingTop da altura dele) e desliga ao fechar: é a forma de mudar a reserva nos testes (rb-66, passo 3).
     * Espera o paddingTop chegar ao valor da reserva.
     */
    private fun alternarBusca(scenario: ActivityScenario<ReaderActivity>, abrir: Boolean) {
        scenario.onActivity { a ->
            a.findViewById<View>(if (abrir) R.id.btnBuscarReader else R.id.btnBuscaFechar).performClick()
        }
        esperarAte(scenario, if (abrir) "busca aberta reserva o cabeçalho" else "busca fechada solta a reserva") { a ->
            val reserva = if (abrir) cabecalhoDo(a).height else 0
            (!abrir || reserva > 0) && conteudoDo(a).paddingTop == reserva && !listaDoLeitor(a).isLayoutRequested
        }
    }

    /** Confere a 1ª linha da página (mesmo parágrafo e linha); o topo pode mudar com a reserva. */
    private fun conferirMesmaPrimeiraLinha(
        scenario: ActivityScenario<ReaderActivity>,
        esperada: LinhaNaLista,
        momento: String,
    ) {
        scenario.onActivity { a ->
            val depois = primeiraLinhaDaPagina(listaDoLeitor(a))
            assertEquals("a 1ª linha deveria ficar a mesma $momento", esperada.pos, depois.pos)
            assertEquals("a 1ª linha deveria ficar a mesma $momento", esperada.linha, depois.linha)
        }
    }

    /** Vira a página com o dedo: um arraste lateral para a frente (rb-66, passo 3). */
    private fun virarComODedo(scenario: ActivityScenario<ReaderActivity>) {
        scenario.onActivity { a ->
            val rv = listaDoLeitor(a)
            arrastar(rv, -150 * rv.resources.displayMetrics.density, 0f)
        }
    }

    /** Primeira linha que termina depois da base da página, ou seja, a escondida pelo corte. Nula se não há. */
    private fun primeiraLinhaEscondida(rv: RecyclerView): LinhaNaLista? {
        val base = rv.height - rv.paddingBottom
        return linhasNaLista(rv).firstOrNull { it.base > base }
    }

    /** Espera o modo páginas ligado, com os parágrafos 0 e 1 medidos. */
    private fun esperarModoPaginas(scenario: ActivityScenario<ReaderActivity>) {
        esperarAte(scenario, "modo páginas com os parágrafos 0 e 1 medidos") { a ->
            val rv = listaDoLeitor(a)
            rv.paginacao?.ativa == true && tvEm(rv, 0)?.layout != null && tvEm(rv, 1)?.layout != null
        }
    }

    /** Um arraste como um dedo: DOWN no meio da lista, um MOVE de [dx] e [dy] (px) em 200 ms, e o UP. */
    private fun arrastar(rv: RecyclerView, dx: Float, dy: Float) {
        val x0 = rv.width / 2f - dx / 2
        val y0 = rv.height / 2f - dy / 2
        val baixo = MotionEvent.obtain(1_000L, 1_000L, MotionEvent.ACTION_DOWN, x0, y0, 0)
        val movido = MotionEvent.obtain(1_000L, 1_200L, MotionEvent.ACTION_MOVE, x0 + dx, y0 + dy, 0)
        val solto = MotionEvent.obtain(1_000L, 1_200L, MotionEvent.ACTION_UP, x0 + dx, y0 + dy, 0)
        rv.dispatchTouchEvent(baixo)
        rv.dispatchTouchEvent(movido)
        rv.dispatchTouchEvent(solto)
        listOf(baixo, movido, solto).forEach { it.recycle() }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun modoPaginasSoLerSemBarrasEncostaNaFolgaNaoNaReserva() {
        // rb-26b (passo 7): sem painel nem FAB, a página vai até a folga de 16dp, e não até a reserva de 96dp.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        val folga = (16 * app.resources.displayMetrics.density).toInt()
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            esperarAte(scenario, "respiro do modo páginas assentado na folga") { a ->
                listaDoLeitor(a).paddingBottom == folga
            }
            scenario.onActivity { a ->
                assertEquals(folga, listaDoLeitor(a).paddingBottom)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun modoVerticalSoLerMantemAReservaDe96() {
        // rb-26b (passo 7): fora do modo páginas nada muda: o fim da lista continua com pelo menos 96dp.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = false
        val minimo = (96 * app.resources.displayMetrics.density).toInt()
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarAte(scenario, "lista vertical com o respiro assentado") { a ->
                val rv = listaDoLeitor(a)
                rv.height > 0 && rv.paginacao?.ativa != true && rv.paddingBottom >= minimo
            }
            scenario.onActivity { a ->
                assertTrue(listaDoLeitor(a).paddingBottom >= minimo)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /** Troca o modo de rolagem pelo caminho da Aparência: Opções, Aparência e o botão do grupo Rolagem (rb-26b). */
    private fun trocarRolagemPelaAparencia(scenario: ActivityScenario<ReaderActivity>, horizontal: Boolean) {
        abrirAparencia(scenario)
        scenario.onActivity {
            val botao = if (horizontal) R.id.btnRolagemHorizontal else R.id.btnRolagemVertical
            ShadowDialog.getLatestDialog().findViewById<View>(botao).performClick()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun trocarOModoNaAparenciaRefazORespiroDeBaixo() {
        // rb-26b (Codex): trocar o modo com o Leitor aberto refaz o respiro de baixo na hora, sem esperar outro layout.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = false
        val minimo = (96 * app.resources.displayMetrics.density).toInt()
        val folga = (16 * app.resources.displayMetrics.density).toInt()
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarAte(scenario, "vertical só ler com a reserva de 96dp") { a ->
                val rv = listaDoLeitor(a)
                rv.height > 0 && rv.paginacao?.ativa != true && rv.paddingBottom >= minimo
            }
            trocarRolagemPelaAparencia(scenario, horizontal = true)
            esperarAte(scenario, "modo páginas com o respiro na folga de 16dp") { a ->
                val rv = listaDoLeitor(a)
                rv.paginacao?.ativa == true && rv.paddingBottom == folga
            }
            trocarRolagemPelaAparencia(scenario, horizontal = false)
            esperarAte(scenario, "voltar ao vertical refaz a reserva de 96dp") { a ->
                val rv = listaDoLeitor(a)
                rv.paginacao?.ativa != true && rv.paddingBottom >= minimo
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun modoPaginasFicaNaListaVerticalComOMesmoTextView() {
        // rb-26b (passo 2): a opção horizontal é a lista vertical com páginas virtuais, sem o pager por parágrafo.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                assertEquals(LinearLayoutManager.VERTICAL, (rv.layoutManager as LinearLayoutManager).orientation)
                assertTrue(rv.findViewHolderForAdapterPosition(0)?.itemView is TextView)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun virarAPaginaAlinhaOTopoSemCortarLinha() {
        // rb-26b (passos 2): virar põe a primeira linha escondida no topo; voltar não perde a última linha inteira.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            var escondida: LinhaNaLista? = null
            var ultimaInteira: LinhaNaLista? = null
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                escondida = primeiraLinhaEscondida(rv)
                val base = rv.height - rv.paddingBottom
                ultimaInteira = linhasNaLista(rv).lastOrNull { it.base <= base }
            }
            val alvo = checkNotNull(escondida) { "nenhuma linha escondida: a página não corta o parágrafo longo" }
            val ultima = checkNotNull(ultimaInteira) { "nenhuma linha inteira na página" }

            // (b) Virar: a linha escondida vai ao topo, e nenhuma linha cruza o corte.
            scenario.onActivity { a -> listaDoLeitor(a).paginacao!!.virar(1) }
            esperarAte(scenario, "página virada: a linha escondida no topo") { a ->
                val rv = listaDoLeitor(a)
                !rv.isLayoutRequested && linhaNaLista(rv, alvo.pos, alvo.linha).topo == rv.paddingTop
            }
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val corte = rv.paginacao!!.corte()
                assertTrue("linha cortada pelo corte", rv.linhasNaTela().none { it.topo < corte && corte < it.base })
                assertTrue("o corte passa da base da página", corte <= rv.height - rv.paddingBottom)
            }

            // (c) Voltar: a última linha inteira da página anterior continua inteira na tela.
            scenario.onActivity { a -> listaDoLeitor(a).paginacao!!.virar(-1) }
            esperarAte(scenario, "voltou à página anterior") { a -> !listaDoLeitor(a).isLayoutRequested }
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val volta = linhaNaLista(rv, ultima.pos, ultima.linha)
                assertTrue("a linha perdida ficou acima do topo", volta.topo >= rv.paddingTop)
                assertTrue("a linha perdida ficou cortada", volta.base <= rv.paginacao!!.corte())
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun paginaFixaNaoRolaPorPedidoDeMostrarTrecho() {
        // rb-26b (passo 2): no modo páginas, o pedido de mostrar trecho (foco, TalkBack) não rola a lista.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val tv = checkNotNull(tvEm(rv, 1)) { "parágrafo 1 fora da lista" }
                val antes = rv.computeVerticalScrollOffset()
                // Um trecho bem abaixo da página: sem a trava, a lista rolaria até ele. immediate=true, para que o
                // super rolasse já (smoothScrollBy assíncrono deixaria o deslocamento antes da asserção).
                val trecho = Rect(0, 2_000, tv.width, 2_040)
                val pediu = rv.layoutManager!!.requestChildRectangleOnScreen(rv, tv, trecho, true, false)
                assertFalse("o pedido de mostrar trecho deveria ser ignorado", pediu)
                assertEquals("a página não deveria rolar", antes, rv.computeVerticalScrollOffset())
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /** Vira a página ([sentido] 1 ou -1) e espera o layout assentar. Devolve se a página andou (rb-67, item 1). */
    private fun virarEEsperarLayout(scenario: ActivityScenario<ReaderActivity>, sentido: Int): Boolean {
        var andou = false
        scenario.onActivity { a -> andou = listaDoLeitor(a).paginacao!!.virar(sentido) }
        esperarAte(scenario, "layout depois da virada") { a -> !listaDoLeitor(a).isLayoutRequested }
        return andou
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun voltarPaginaMostraAAnteriorSemRepetirLinha() {
        // rb-67 (item 1): voltar uma página mostra a anterior só até a linha antes da que estava no topo, e a virada
        // para a frente depois devolve essa linha ao topo.
        // Por que não ida e volta a partir do topo: com linhas da mesma altura, duas viradas para a frente e uma para
        // trás não repetem linha nem no código antigo (a volta cai sempre na linha que a ida acabou de passar). A
        // repetição só aparece quando o topo de onde se volta veio de um salto. Por isso a posição salva é o
        // parágrafo 1, com o parágrafo 0 (curto, cabe na página) acima dele: a volta para no início do livro, e sem
        // o limite a página repetiria a linha C (1ª do parágrafo 1) e as seguintes.
        // O parágrafo 0 vira curto (uma ou duas linhas): com o padrão (215 caracteres, várias linhas) a volta não
        // chegaria à linha C dentro da página, e a pré-condição do fim do teste não valeria.
        val textos = PARAGRAFOS.toMutableList().apply {
            this[0] = "Capítulo um, parágrafo 1, curto."
            this[1] = PARAGRAFO_LONGO
        }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 1, textos.size)
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            // O salto assenta quando o parágrafo 1 começa no topo da página (o restaurar roda por post).
            esperarAte(scenario, "posição salva no parágrafo 1") { a ->
                val rv = listaDoLeitor(a)
                val primeira = linhasNaLista(rv).firstOrNull { it.topo >= rv.paddingTop }
                primeira != null && primeira.pos == 1 && primeira.linha == 0 &&
                    !rv.isLayoutRequested && rv.scrollState == RecyclerView.SCROLL_STATE_IDLE
            }
            var noTopo: LinhaNaLista? = null
            scenario.onActivity { a -> noTopo = primeiraLinhaDaPagina(listaDoLeitor(a)) }
            val alvo = checkNotNull(noTopo) { "sem linha no topo antes de voltar" }
            assertTrue(virarEEsperarLayout(scenario, -1))
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val agora = linhaNaLista(rv, alvo.pos, alvo.linha)
                assertTrue(
                    "a volta deveria parar antes da linha do topo anterior (corte ${rv.paginacao!!.corte()}, " +
                        "topo dela ${agora.topo})",
                    rv.paginacao!!.corte() <= agora.topo,
                )
                // Pré-condição da fixture: a linha C ainda cai dentro da área visível, senão a volta não a repetiria.
                assertTrue(
                    "a fixture não discrimina: a linha C não estaria na base (base dela ${agora.base}, " +
                        "área até ${rv.height - rv.paddingBottom}, canScrollVertically(-1) " +
                        "${rv.canScrollVertically(-1)})",
                    agora.base <= rv.height - rv.paddingBottom,
                )
            }
            assertTrue(virarEEsperarLayout(scenario, 1))
            scenario.onActivity { a ->
                val topo = primeiraLinhaDaPagina(listaDoLeitor(a))
                assertEquals("a virada para a frente deveria devolver a linha ao topo", alvo.pos, topo.pos)
                assertEquals("a virada para a frente deveria devolver a linha ao topo", alvo.linha, topo.linha)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /** Espera a lista vertical com o TalkBack ligado: a paginação não está ativa e os parágrafos 0 estão medidos. */
    private fun esperarListaVerticalComTalkBack(scenario: ActivityScenario<ReaderActivity>) {
        esperarAte(scenario, "lista vertical com o TalkBack ligado") { a ->
            val rv = listaDoLeitor(a)
            rv.paginacao?.ativa == false && tvEm(rv, 0)?.layout != null
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun comTalkBackOModoPaginasViraVerticalERolaComAAcessibilidade() {
        // rb-67 (item 2): com o TalkBack ligado, a opção de páginas não vale. A lista é vertical e não corta nem vira
        // a página; a ação de rolagem da acessibilidade rola a lista (a leitura contínua lê o que está abaixo).
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarListaVerticalComTalkBack(scenario)
            var antes = 0
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                assertFalse("com o TalkBack a paginação não deveria estar ativa", rv.paginacao!!.ativa)
                antes = rv.computeVerticalScrollOffset()
                rv.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null)
            }
            esperarAte(scenario, "a rolagem da acessibilidade rola a lista") { a ->
                listaDoLeitor(a).computeVerticalScrollOffset() > antes
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ligarTalkBackComOLeitorAbertoPassaParaAListaVertical() {
        // rb-67 (item 2): o TalkBack ligado com o Leitor já aberto no modo páginas troca a lista para vertical, sem
        // fechar a tela: o cabeçalho segue à mostra e o parágrafo do topo continua o mesmo.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            var topoAntes: LinhaNaLista? = null
            scenario.onActivity { a -> topoAntes = primeiraLinhaDaPagina(listaDoLeitor(a)) }
            val antes = checkNotNull(topoAntes) { "sem linha no topo antes do TalkBack" }
            shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
            shadowOf(Looper.getMainLooper()).idle()
            esperarListaVerticalComTalkBack(scenario)
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                assertFalse("com o TalkBack ligado a paginação deveria sair", rv.paginacao!!.ativa)
                assertEquals("com o TalkBack o cabeçalho deveria ficar à mostra", View.VISIBLE,
                    cabecalhoDo(a).visibility)
                assertEquals("o parágrafo do topo deveria continuar o mesmo", antes.pos, primeiraLinhaDaPagina(rv).pos)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun fimDoLivroNaoDesenhaAMeiaLinhaDeCima() {
        // rb-67 (item 4): na última página a meia linha de cima não aparece (o desenho começa na base dela), e a última
        // linha do livro continua inteira. Com a lista ainda rolando, o desenho começa no paddingTop.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                assertEquals("com a lista rolando, o desenho começa no paddingTop", rv.paddingTop, rv.topoDaPagina())
            }
            scenario.onActivity { a ->
                val pag = listaDoLeitor(a).paginacao!!
                for (i in 0 until 100) {
                    if (!pag.virar(1)) break
                }
            }
            esperarAte(scenario, "layout do fim do livro") { a -> !listaDoLeitor(a).isLayoutRequested }
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val altura = rv.height - rv.paddingBottom - rv.paddingTop
                assertTrue(
                    "a última página deveria começar no meio de uma linha para o teste discriminar",
                    RegraDasPaginasDoLeitor.ajusteDoTopo(rv.linhasNaTela(), rv.paddingTop, altura) != 0,
                )
                assertTrue(
                    "no fim do livro o desenho deveria começar abaixo do paddingTop, veio ${rv.topoDaPagina()}",
                    rv.topoDaPagina() > rv.paddingTop,
                )
                assertTrue(
                    "a última linha do livro deveria estar inteira acima do corte",
                    rv.linhasNaTela().last().base <= rv.paginacao!!.corte(),
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun diagonalQueVirouDescartadoNaoSoltaMoveSemDown() {
        // rb-67 (item 11): um começo diagonal dentro da folga que depois o Editor pede para si não deixa passar MOVE
        // sem o DOWN da lista. O gesto segue engolido até o UP, e a lista fica parada.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val arraste = ArrasteLateralDaPagina(rv, podeVirar = { true }, aoCompletar = { })
                val folga = ViewConfiguration.get(a).scaledTouchSlop * 1.5f
                val recebidos = mutableListOf<Int>()
                val despachar: (MotionEvent) -> Boolean = { ev ->
                    recebidos += ev.actionMasked
                    true
                }
                var avisou = false
                rv.aoGestoDaPagina = { _, _ -> avisou = true }
                val x0 = rv.width / 2f
                val y0 = rv.height / 2f
                val baixo = MotionEvent.obtain(1_000L, 1_000L, MotionEvent.ACTION_DOWN, x0, y0, 0)
                val primeiroMove = MotionEvent.obtain(
                    1_000L, 1_050L, MotionEvent.ACTION_MOVE, x0 + folga, y0 + folga, 0,
                )
                val segundoMove = MotionEvent.obtain(
                    1_000L, 1_100L, MotionEvent.ACTION_MOVE, x0 + 2 * folga, y0 + 2 * folga, 0,
                )
                val solto = MotionEvent.obtain(1_000L, 1_150L, MotionEvent.ACTION_UP, x0 + 2 * folga, y0 + 2 * folga, 0)
                arraste.despachar(baixo, despachar)
                arraste.despachar(primeiroMove, despachar)
                // O Editor pede o gesto depois do começo diagonal (toque longo): é o caminho que vira DESCARTADO.
                rv.editorDonoDoGesto = true
                arraste.despachar(segundoMove, despachar)
                arraste.despachar(solto, despachar)
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse("um MOVE sem DOWN chegou à lista: $recebidos", recebidos.contains(MotionEvent.ACTION_MOVE))
                assertEquals("a lista deveria ficar parada", RecyclerView.SCROLL_STATE_IDLE, rv.scrollState)
                assertFalse("o gesto do Editor não avisa a tela cheia", avisou)
                listOf(baixo, primeiroMove, segundoMove, solto).forEach { it.recycle() }
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun paginaAlinhadaQuandoAAreaDeBaixoEncolheComFocoNoParagrafo() {
        // rb-26b (passo 2, D2): a área de baixo encolhe (paddingBottom maior) com um parágrafo focado. Depois do
        // layout, a 1ª linha da página começa no paddingTop, sem corte em cima.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val tv = checkNotNull(tvEm(rv, 1)) { "parágrafo 1 fora da lista" }
                assertTrue("o parágrafo deveria ganhar o foco", tv.requestFocus())
                // Desalinha o topo de propósito, no meio de uma linha. scrollBy não dispara layout, então o listener
                // ainda não corrige: a asserção abaixo garante que o cenário começa desalinhado.
                val layout = checkNotNull(tv.layout) { "parágrafo 1 sem layout" }
                val alturaDaLinha = layout.getLineBottom(0) - layout.getLineTop(0)
                rv.scrollBy(0, alturaDaLinha / 2)
                val altura = rv.height - rv.paddingBottom - rv.paddingTop
                assertTrue(
                    "o cenário deveria começar desalinhado",
                    RegraDasPaginasDoLeitor.ajusteDoTopo(rv.linhasNaTela(), rv.paddingTop, altura) != 0,
                )
                rv.setPadding(rv.paddingLeft, rv.paddingTop, rv.paddingRight, rv.paddingBottom + 60)
            }
            esperarAte(scenario, "página alinhada depois de a área de baixo encolher") { a ->
                val rv = listaDoLeitor(a)
                !rv.isLayoutRequested &&
                    RegraDasPaginasDoLeitor.ajusteDoTopo(
                        rv.linhasNaTela(), rv.paddingTop, rv.height - rv.paddingBottom - rv.paddingTop,
                    ) == 0
            }
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val ajuste = RegraDasPaginasDoLeitor.ajusteDoTopo(
                    rv.linhasNaTela(), rv.paddingTop, rv.height - rv.paddingBottom - rv.paddingTop,
                )
                assertEquals("a 1ª linha da página deveria começar no paddingTop", 0, ajuste)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun fimDoLivroNoModoPaginasNaoEscondeAUltimaLinha() {
        // rb-26b (passo 2): no fim do conteúdo, o realinhamento não pode esconder a última linha do livro. Vira até
        // o fim, força um layout e espera: a última linha continua inteira acima do corte, e não há mais virada.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            var chegouAoFim = false
            scenario.onActivity { a ->
                val pag = listaDoLeitor(a).paginacao!!
                for (i in 0 until 100) {
                    if (!pag.virar(1)) {
                        chegouAoFim = true
                        break
                    }
                }
            }
            assertTrue("a virada deveria chegar ao fim do livro", chegouAoFim)
            // Pré-condição: a última página começa com uma linha cruzando o topo. Sem isso, o teste passaria
            // mesmo que o alinhamento rodasse no fim (que é o que esconderia a última linha).
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val altura = rv.height - rv.paddingBottom - rv.paddingTop
                assertTrue(
                    "a última página deveria começar no meio de uma linha para o teste discriminar",
                    RegraDasPaginasDoLeitor.ajusteDoTopo(rv.linhasNaTela(), rv.paddingTop, altura) != 0,
                )
            }
            scenario.onActivity { a -> listaDoLeitor(a).requestLayout() }
            esperarAte(scenario, "layout do fim do livro") { a -> !listaDoLeitor(a).isLayoutRequested }
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val corte = rv.paginacao!!.corte()
                val ultima = rv.linhasNaTela().last()
                assertTrue("a última linha do livro deveria estar inteira acima do corte", ultima.base <= corte)
                assertFalse("não deveria haver mais virada depois do fim", rv.paginacao!!.virar(1))
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun barraDaGuiadaEncolheAPaginaSemCrash() {
        // rb-26b (passo 2): a barra da guiada aparece, a área de texto diminui e o corte acompanha, sem exceção.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            var paddingAntes = 0
            var corteAntes = 0
            scenario.onActivity { a ->
                paddingAntes = listaDoLeitor(a).paddingBottom
                corteAntes = listaDoLeitor(a).paginacao!!.corte()
            }
            scenario.onActivity { a ->
                a.findViewById<View>(R.id.layoutGuidedPlayer).visibility = View.VISIBLE
            }
            esperarAte(scenario, "barra da guiada aumenta o espaço de baixo da lista") { a ->
                listaDoLeitor(a).paddingBottom > paddingAntes
            }
            // rb-67 (item 17b): o espaço de baixo cobre o painel, a página acaba acima dele e o corte diminuiu.
            scenario.onActivity { a ->
                val lista = listaDoLeitor(a)
                val painel = a.findViewById<View>(R.id.layoutGuidedPlayer)
                val corte = lista.paginacao!!.corte()
                assertTrue(
                    "o espaço de baixo deveria cobrir o painel (${painel.height} px)",
                    lista.paddingBottom >= painel.height,
                )
                assertTrue(
                    "a página deveria acabar acima do espaço de baixo (corte $corte)",
                    corte <= lista.height - lista.paddingBottom,
                )
                assertTrue("o corte deveria diminuir com a barra", corte < corteAntes)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun arrasteLateralViraAPaginaEArrasteVerticalNaoRolaALista() {
        // rb-26b (passo 2): o lateral vira a página; o vertical é engolido, e a lista não rola com o dedo.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        // Modo MANUAL: o deslize para cima recolhe o cabeçalho que o deslize para baixo mostrou (rb-66, passo 3).
        AppPrefs(app).readerBarraDeCima = "MANUAL"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado", visivel = true)

            // (f) Arraste vertical de 120 dp: a lista e a primeira linha ficam onde estavam. O cabeçalho é sobreposto
            // (rb-66, passo 2): recolhê-lo com o deslize para cima não faz a página crescer, e a linha escondida de
            // antes continua escondida até a virada.
            var topoAntes = 0
            scenario.onActivity { a -> topoAntes = tvEm(listaDoLeitor(a), 0)!!.top }
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                arrastar(rv, 0f, -120 * rv.resources.displayMetrics.density)
            }
            esperarAte(scenario, "gesto vertical processado") { a -> !listaDoLeitor(a).isLayoutRequested }
            esperarAte(scenario, "cabeçalho recolhido pelo deslize") { a ->
                cabecalhoDo(a).visibility == View.GONE && !listaDoLeitor(a).isLayoutRequested
            }
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                assertEquals(RecyclerView.SCROLL_STATE_IDLE, rv.scrollState)
                assertEquals(topoAntes, tvEm(rv, 0)!!.top)
            }
            var escondida: LinhaNaLista? = null
            scenario.onActivity { a -> escondida = primeiraLinhaEscondida(listaDoLeitor(a)) }
            val alvo = checkNotNull(escondida)

            // (e) Arraste lateral de 150 dp, da direita para a esquerda: a página vira.
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                arrastar(rv, -150 * rv.resources.displayMetrics.density, 0f)
            }
            esperarAte(scenario, "arraste lateral virou a página") { a ->
                val rv = listaDoLeitor(a)
                linhasNaLista(rv).any { it.pos == alvo.pos && it.linha == alvo.linha && it.topo == rv.paddingTop }
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun tempoComecaRecolhidoEOdeslizeMostraSemMudarAPagina() {
        // rb-66 (passo 3): no modo TEMPO a barra de cima começa recolhida. O deslize para baixo a mostra por cima do
        // texto: a 1ª linha, a altura da lista e a reserva não mudam.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir", visivel = false)
            var antes: LinhaNaLista? = null
            var alturaAntes = -1
            scenario.onActivity { a ->
                antes = primeiraLinhaDaPagina(listaDoLeitor(a))
                alturaAntes = listaDoLeitor(a).height
            }
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o deslize para baixo", visivel = true)
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                assertEquals("a 1ª linha deveria ficar a mesma", antes, primeiraLinhaDaPagina(rv))
                assertEquals("a altura da lista não deveria mudar", alturaAntes, rv.height)
                assertEquals("o cabeçalho mostrado por cima não reserva espaço", 0, conteudoDo(a).paddingTop)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun tempoRecolheSozinhoDepoisDeCincoSegundosSemInteracao() {
        // rb-66 (passo 3): mostrado por um deslize, o cabeçalho do modo TEMPO recolhe sozinho depois de uns 4 s sem
        // interação. Cinco segundos de relógio virtual bastam.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir", visivel = false)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o deslize para baixo", visivel = true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            esperarCabecalho(scenario, "cabeçalho recolhido sozinho depois de 5 s", visivel = false)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun tempoNaoRecolheComSelecaoDeTextoAberta() {
        // rb-66 (passo 3): com um texto selecionado (menu de seleção ou foco com seleção), o tempo não recolhe.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o deslize para baixo", visivel = true)
            scenario.onActivity { a -> selecionarComFoco(listaDoLeitor(a), 0, 0, 5) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            scenario.onActivity { a ->
                assertEquals("com seleção aberta o cabeçalho não recolhe", View.VISIBLE, cabecalhoDo(a).visibility)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun tempoNaoRecolheComBuscaAbertaNemComLeitorDeTela() {
        // rb-66 (passo 3): com a busca aberta o cabeçalho fica, e com o TalkBack ligado ele fica sempre à mostra, mesmo
        // no modo TEMPO e com o tempo passando.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o deslize para baixo", visivel = true)
            scenario.onActivity { it.findViewById<View>(R.id.btnBuscarReader).performClick() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            scenario.onActivity { a ->
                assertEquals("com a busca aberta o cabeçalho não recolhe", View.VISIBLE, cabecalhoDo(a).visibility)
            }
        }
        // Com o TalkBack ligado desde a abertura, o cabeçalho começa à mostra e ocupa lugar.
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            // Com o TalkBack a lista é vertical (rb-67, item 2): a opção de páginas não vale.
            esperarListaVerticalComTalkBack(scenario)
            esperarCabecalho(scenario, "cabeçalho à mostra com o TalkBack", visivel = true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            scenario.onActivity { a ->
                assertEquals("com o TalkBack o cabeçalho não recolhe", View.VISIBLE, cabecalhoDo(a).visibility)
                assertEquals(cabecalhoDo(a).height, conteudoDo(a).paddingTop)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun tempoRecolheAoVirarPaginaComODedo() {
        // rb-66 (passo 3): no modo TEMPO, virar a página com o dedo recolhe o cabeçalho que estava aberto.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o deslize para baixo", visivel = true)
            var escondida: LinhaNaLista? = null
            scenario.onActivity { a -> escondida = primeiraLinhaEscondida(listaDoLeitor(a)) }
            val alvo = checkNotNull(escondida)
            virarComODedo(scenario)
            esperarAte(scenario, "virada com o dedo recolheu o cabeçalho") { a ->
                val rv = listaDoLeitor(a)
                linhasNaLista(rv).any { it.pos == alvo.pos && it.linha == alvo.linha && it.topo == rv.paddingTop } &&
                    cabecalhoDo(a).visibility == View.GONE
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun manualNaoRecolheNemComVirarNemComOTempo() {
        // rb-66 (passo 3): no modo MANUAL a barra começa recolhida e só muda quando a pessoa pede. Virar a página com o
        // dedo e o tempo não recolhem; o deslize para cima recolhe.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "MANUAL"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir", visivel = false)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o deslize para baixo", visivel = true)
            var offsetAntes = -1
            scenario.onActivity { a -> offsetAntes = listaDoLeitor(a).computeVerticalScrollOffset() }
            virarComODedo(scenario)
            esperarAte(scenario, "a página virou com o dedo") { a ->
                listaDoLeitor(a).computeVerticalScrollOffset() != offsetAntes
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            scenario.onActivity { a ->
                assertEquals("no modo à mão a virada não recolhe", View.VISIBLE, cabecalhoDo(a).visibility)
            }
            deslizarNaPagina(scenario, -120)
            esperarCabecalho(scenario, "deslize para cima recolhe no modo à mão", visivel = false)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sempreNuncaRecolheENaoRecolheNemComOTempo() {
        // rb-66 (passo 3): no modo SEMPRE nada recolhe, e o cabeçalho ocupa lugar no texto (reservado).
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "SEMPRE"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            esperarAte(scenario, "cabeçalho reservado no texto") { a ->
                cabecalhoDo(a).visibility == View.VISIBLE && cabecalhoDo(a).height > 0 &&
                    conteudoDo(a).paddingTop == cabecalhoDo(a).height
            }
            deslizarNaPagina(scenario, -120)
            virarComODedo(scenario)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            scenario.onActivity { a ->
                assertEquals("no modo sempre o cabeçalho fica à mostra", View.VISIBLE, cabecalhoDo(a).visibility)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun giroMantemAManualAbertaERecolheOTempo() {
        // rb-66 (passo 3): o giro guarda o aberto só do modo MANUAL. A barra à mão volta como estava; a de tempo volta
        // recolhida.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "MANUAL"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado no modo à mão", visivel = true)
            scenario.recreate()
            esperarModoPaginas(scenario)
            esperarCabecalho(scenario, "modo à mão volta aberto depois do giro", visivel = true)
        }
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado no modo tempo", visivel = true)
            scenario.recreate()
            esperarModoPaginas(scenario)
            esperarCabecalho(scenario, "modo tempo volta recolhido depois do giro", visivel = false)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aparenciaMostraOModoSalvoDasBarras() {
        // rb-66 (passo 6): a folha abre com o modo salvo em cada grupo e a explicação dele (o @Before grava SEMPRE).
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarParagrafosNaTela(scenario)
            abrirAparencia(scenario)
            scenario.onActivity {
                assertTrue(botaoDaAparencia(R.id.btnBarrasCimaSempre).isChecked)
                assertTrue(botaoDaAparencia(R.id.btnBarrasBaixoSempre).isChecked)
                assertEquals(app.getString(R.string.barras_cima_dica_sempre), textoDaAparencia(R.id.tvBarrasCimaDica))
                val explicacao = textoDaAparencia(R.id.tvBarrasBaixoDica)
                assertEquals(app.getString(R.string.barras_baixo_dica_sempre), explicacao)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun escolherAMaoEmCimaGravaNaHoraEMudaAExplicacao() {
        // rb-66 (passo 6): o toque grava o modo de cima na preferência e troca a explicação; o de baixo não muda.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarParagrafosNaTela(scenario)
            abrirAparencia(scenario)
            scenario.onActivity { botaoDaAparencia(R.id.btnBarrasCimaMao).performClick() }
            scenario.onActivity {
                assertTrue(botaoDaAparencia(R.id.btnBarrasCimaMao).isChecked)
                assertEquals(app.getString(R.string.barras_cima_dica_mao), textoDaAparencia(R.id.tvBarrasCimaDica))
            }
            assertEquals("MANUAL", AppPrefs(app).readerBarraDeCima)
            assertEquals("SEMPRE", AppPrefs(app).readerBarraDeBaixo)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun escolherOTempoEmBaixoGravaNaHoraEMudaAExplicacao() {
        // rb-66 (passo 6): o painel de baixo grava TEMPO e troca a explicação; o grupo de cima segue como estava.
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(arquivo)).use { scenario ->
            esperarParagrafosNaTela(scenario)
            abrirAparencia(scenario)
            scenario.onActivity { botaoDaAparencia(R.id.btnBarrasBaixoTempo).performClick() }
            scenario.onActivity {
                assertTrue(botaoDaAparencia(R.id.btnBarrasBaixoTempo).isChecked)
                assertEquals(app.getString(R.string.barras_baixo_dica_tempo), textoDaAparencia(R.id.tvBarrasBaixoDica))
            }
            assertEquals("TEMPO", AppPrefs(app).readerBarraDeBaixo)
            assertEquals("SEMPRE", AppPrefs(app).readerBarraDeCima)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /** Com o tour e a escolha de voz feitos, as dicas do Leitor podem aparecer (rb-66, passo 7). */
    private fun liberarDicas() {
        AppPrefs(app).onboardingDone = true
        AppPrefs(app).voiceDownloadOnboardingDone = true
    }

    /** O título da dica que está na tela, ou nulo se não há dica. */
    private fun tituloDaDicaNaTela(a: ReaderActivity): String? =
        a.findViewById<TextView?>(R.id.tvCoachTitulo)?.text?.toString()

    /** Espera a dica de título [titulo] na tela (rb-66, passo 7). */
    private fun esperarDica(scenario: ActivityScenario<ReaderActivity>, titulo: Int) {
        esperarAte(scenario, "dica na tela") { a -> tituloDaDicaNaTela(a) == a.getString(titulo) }
    }

    /** Fecha a dica que está na tela pelo botão Entendi e espera ela sair. */
    private fun fecharDica(scenario: ActivityScenario<ReaderActivity>) {
        scenario.onActivity { a -> a.findViewById<View>(R.id.btnCoachEntendi).performClick() }
        esperarAte(scenario, "dica fechada") { a -> a.findViewById<View?>(R.id.coachMarkRaiz) == null }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun dicaDaTelaCheiaApareceNoModoPaginasComOCabecalhoRecolhido() {
        // rb-66 (passo 7): na 1ª abertura, com o cabeçalho recolhido no modo páginas, a dica da tela cheia aparece.
        liberarDicas()
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir", visivel = false)
            esperarDica(scenario, R.string.dica_leitor_tela_cheia_titulo)
            scenario.onActivity { a -> assertNotNull(a.findViewById<View?>(R.id.coachMarkRaiz)) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun dicaDoMenuApareceQuandoAPessoaMostraOCabecalho() {
        // rb-66 (passo 7): depois de fechar a dica da tela cheia, mostrar o cabeçalho com o deslize traz a do menu ⋮.
        liberarDicas()
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir", visivel = false)
            esperarDica(scenario, R.string.dica_leitor_tela_cheia_titulo)
            fecharDica(scenario)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o deslize para baixo", visivel = true)
            esperarDica(scenario, R.string.dica_leitor_guiada_titulo)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun dicaDoMenuEsperaAOutraDicaSairParaAparecer() {
        // rb-67 (item 17a): com a dica da tela cheia aberta, mostrar o cabeçalho não gasta a dica do menu. Fechada a
        // outra, recolher e mostrar de novo traz a do menu. A setinha é clicada por código, porque a dica cobre a tela.
        liberarDicas()
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir no vertical", visivel = false)
            esperarDica(scenario, R.string.dica_leitor_tela_cheia_vertical_titulo)
            scenario.onActivity { a -> setinhaDo(a).performClick() }
            esperarCabecalho(scenario, "cabeçalho mostrado com a outra dica aberta", visivel = true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            scenario.onActivity { a ->
                assertEquals(
                    "com a outra dica aberta, a do menu não aparece",
                    a.getString(R.string.dica_leitor_tela_cheia_vertical_titulo),
                    tituloDaDicaNaTela(a),
                )
            }
            fecharDica(scenario)
            // A setinha com o cabeçalho visível recolhe; de novo, mostra, e agora a dica do menu aparece.
            scenario.onActivity { a -> setinhaDo(a).performClick() }
            esperarCabecalho(scenario, "cabeçalho recolhido pela setinha", visivel = false)
            scenario.onActivity { a -> setinhaDo(a).performClick() }
            esperarDica(scenario, R.string.dica_leitor_guiada_titulo)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun comDicaAbertaOCabecalhoNaoRecolheComOTempo() {
        // rb-66 (passo 7): com uma dica aberta, cinco segundos sem interação não recolhem o cabeçalho.
        liberarDicas()
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir", visivel = false)
            esperarDica(scenario, R.string.dica_leitor_tela_cheia_titulo)
            fecharDica(scenario)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o deslize para baixo", visivel = true)
            esperarDica(scenario, R.string.dica_leitor_guiada_titulo)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            scenario.onActivity { a ->
                assertEquals("com a dica aberta o cabeçalho não recolhe", View.VISIBLE, cabecalhoDo(a).visibility)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun dicaDaTelaCheiaVerticalApareceComOCabecalhoRecolhido() {
        // rb-66 (passo 7): no vertical, com o cabeçalho recolhido na abertura, a dica aponta para a setinha.
        liberarDicas()
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir no vertical", visivel = false)
            esperarDica(scenario, R.string.dica_leitor_tela_cheia_vertical_titulo)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    private fun esperarParagrafosNaTela(scenario: ActivityScenario<ReaderActivity>) {
        esperarAte(scenario, "parágrafos na tela") { a -> lista(a).adapter?.itemCount == PARAGRAFOS.size }
    }

    /** Abre a folha Aparência pelo botão de opções do Leitor (rb-26b, rb-66 passo 6). */
    private fun abrirAparencia(scenario: ActivityScenario<ReaderActivity>) {
        scenario.onActivity { it.findViewById<View>(R.id.btnReaderOpcoes).performClick() }
        scenario.onActivity {
            ShadowDialog.getLatestDialog().findViewById<View>(R.id.itemAcaoAparencia).performClick()
        }
    }

    /** Botão de um grupo da folha Aparência que está aberta agora. */
    private fun botaoDaAparencia(id: Int): MaterialButton =
        ShadowDialog.getLatestDialog().findViewById<MaterialButton>(id)

    /** Texto de uma view da folha Aparência que está aberta agora. */
    private fun textoDaAparencia(id: Int): String =
        ShadowDialog.getLatestDialog().findViewById<TextView>(id).text.toString()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun buscaAbertaReservaOEspacoDoCabecalho() {
        // rb-66 (passo 3): com a busca aberta, o cabeçalho ocupa lugar: o conteúdo reserva a altura dele.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o deslize para baixo", visivel = true)
            scenario.onActivity { it.findViewById<View>(R.id.btnBuscarReader).performClick() }
            esperarAte(scenario, "busca aberta reserva a altura do cabeçalho") { a ->
                a.findViewById<View>(R.id.layoutBuscaReader).visibility == View.VISIBLE &&
                    cabecalhoDo(a).height > 0 && conteudoDo(a).paddingTop == cabecalhoDo(a).height
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun acaoDeAcessibilidadeDaListaMostraOCabecalho() {
        // rb-66 (passo 3): sem toque nem deslize (acesso com interruptor ou por voz), a ação "Mostrar o menu e os
        // capítulos" da lista mostra o cabeçalho no modo páginas.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir", visivel = false)
            var idDaAcao: Int? = null
            scenario.onActivity { a ->
                val informacao = AccessibilityNodeInfoCompat.obtain()
                ViewCompat.onInitializeAccessibilityNodeInfo(listaDoLeitor(a), informacao)
                val rotulo = a.getString(R.string.cd_mostrar_barras)
                idDaAcao = informacao.actionList.firstOrNull { it.label?.toString() == rotulo }?.id
            }
            scenario.onActivity { a ->
                assertTrue("a lista deveria oferecer a ação de mostrar o menu", idDaAcao != null)
                listaDoLeitor(a).performAccessibilityAction(checkNotNull(idDaAcao), null)
            }
            esperarCabecalho(scenario, "ação de acessibilidade mostrou o cabeçalho", visivel = true)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun cabecalhoEOPrimeiroFilhoDoCoordinator() {
        // rb-66 (passo 2): o cabeçalho sobreposto é o 1º filho do CoordinatorLayout (TalkBack e teclado leem
        // primeiro) e é uma BarraDoLeitor, com o conteúdo logo depois dele.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            scenario.onActivity { a ->
                val raiz = a.findViewById<CoordinatorLayout>(R.id.readerRoot)
                assertTrue("o cabeçalho deveria ser uma BarraDoLeitor", cabecalhoDo(a) is BarraDoLeitor)
                assertSame("o cabeçalho deveria ser o 1º filho", cabecalhoDo(a), raiz.getChildAt(0))
                assertSame("a setinha vem logo depois do cabeçalho", setinhaDo(a), raiz.getChildAt(1))
                assertSame("o conteúdo vem depois do cabeçalho e da setinha", conteudoDo(a), raiz.getChildAt(2))
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun reservaDoCabecalhoEOPaddingDoConteudo() {
        // rb-66 (passo 3): o cabeçalho sobreposto não ocupa lugar, então o conteúdo não reserva espaço para ele. Com a
        // busca aberta ele passa a ocupar: o conteúdo reserva a altura dele no paddingTop, e o texto começa embaixo da
        // base do cabeçalho. Confere a posição na tela, não só a propriedade: o padding pode estar velho até o próximo
        // layout.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "MANUAL"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            fun topoNaTela(v: View): Int = IntArray(2).also { v.getLocationOnScreen(it) }[1]
            // O texto começa no 1º filho visível do conteúdo (o banner ou a lista).
            fun topoDoTexto(a: ReaderActivity): Int {
                val conteudo = conteudoDo(a) as LinearLayout
                val primeiro = (0 until conteudo.childCount).map { conteudo.getChildAt(it) }
                    .first { it.visibility == View.VISIBLE }
                return topoNaTela(primeiro)
            }
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado por cima", visivel = true)
            scenario.onActivity { a ->
                assertEquals("o cabeçalho sobreposto não reserva espaço", 0, conteudoDo(a).paddingTop)
            }
            alternarBusca(scenario, abrir = true)
            esperarAte(scenario, "busca aberta: texto começa embaixo da base do cabeçalho") { a ->
                val cabecalho = cabecalhoDo(a)
                cabecalho.height > 0 && topoDoTexto(a) == topoNaTela(cabecalho) + cabecalho.height
            }
            alternarBusca(scenario, abrir = false)
            esperarAte(scenario, "busca fechada: texto volta ao topo do conteúdo") { a ->
                topoDoTexto(a) == topoNaTela(conteudoDo(a))
            }
            // Recolher e voltar sem busca: o cabeçalho sai e volta por cima, sem reserva.
            deslizarNaPagina(scenario, -120)
            esperarCabecalho(scenario, "deslize para cima recolhe o cabeçalho", visivel = false)
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "deslize para baixo mostra de novo", visivel = true)
            scenario.onActivity { a -> assertEquals(0, conteudoDo(a).paddingTop) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun mostrarERecolherOCabecalhoNaoRodaOGanchoDoVoltarANarracao() {
        // rb-66 (passo 2, reescrito no passo 3): o fixador da primeira linha não conta como salto. Com um "Voltar à
        // narração" armado (depoisDoProximoSalto), mostrar o cabeçalho, abrir e fechar a busca (que mudam a reserva e
        // acionam o fixador) e recolher não roda o gancho nem o consome. Modo MANUAL, que muda só quando a pessoa pede.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "MANUAL"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            var rodou = false
            scenario.onActivity { a ->
                val paginacao = checkNotNull(listaDoLeitor(a).paginacao) { "sem paginação no modo páginas" }
                paginacao.depoisDoProximoSalto = { rodou = true }
            }
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o gancho armado", visivel = true)
            // A busca muda a reserva (e o fixador segura a 1ª linha): o gancho não pode rodar nem ser consumido.
            alternarBusca(scenario, abrir = true)
            alternarBusca(scenario, abrir = false)
            deslizarNaPagina(scenario, -120)
            esperarCabecalho(scenario, "cabeçalho recolhido com o gancho armado", visivel = false)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            scenario.onActivity { a ->
                assertFalse("o gancho rodou ao mostrar e recolher o cabeçalho", rodou)
                assertNotNull(
                    "o gancho foi consumido ao mostrar e recolher o cabeçalho",
                    listaDoLeitor(a).paginacao?.depoisDoProximoSalto,
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun cabecalhoQueAparecePorCimaComParagrafoFocadoNaoSobeAPagina() {
        // rb-26b (passo 6), reescrito no rb-66 (passo 3): com um parágrafo focado cruzando a base, o cabeçalho que
        // aparece por cima não mexe na página: a 1ª linha é a mesma (posição e número). Modo MANUAL: começa recolhido
        // e o deslize para baixo mostra.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).readerBarraDeCima = "MANUAL"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            scenario.onActivity { a -> entrarNoModoDeToque(a) }
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir", visivel = false)
            scenario.onActivity { a -> tvEm(listaDoLeitor(a), 1)!!.requestFocus() }
            var antes: LinhaNaLista? = null
            scenario.onActivity { a -> antes = primeiraLinhaDaPagina(listaDoLeitor(a)) }
            deslizarNaPagina(scenario, 120)
            esperarCabecalho(scenario, "cabeçalho mostrado com o parágrafo focado", visivel = true)
            conferirMesmaPrimeiraLinha(scenario, checkNotNull(antes), "com o cabeçalho por cima")
            // A reserva muda sem a busca (que tira o foco do parágrafo): a barra de cima SEMPRE reserva o espaço, e o
            // onStart do temporizador reaplica a regra ao voltar a RESUMED. O fixador segura a 1ª linha com o foco.
            AppPrefs(app).readerBarraDeCima = "SEMPRE"
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            esperarAte(scenario, "reserva do cabeçalho com o parágrafo focado") { a ->
                conteudoDo(a).paddingTop == cabecalhoDo(a).height && cabecalhoDo(a).height > 0 &&
                    !listaDoLeitor(a).isLayoutRequested
            }
            scenario.onActivity { a ->
                assertTrue("o parágrafo 1 deveria seguir focado", tvEm(listaDoLeitor(a), 1)!!.isFocused)
            }
            conferirMesmaPrimeiraLinha(scenario, checkNotNull(antes), "com a reserva ligada e o parágrafo focado")
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun noVerticalOCabecalhoNuncaRecolhe() {
        // rb-26b (passo 6) e rb-66 (passo 4): no modo SEMPRE nada recolhe no vertical, nem o gesto, nem a rolagem com
        // o dedo, nem o tempo. A setinha também fica escondida.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "SEMPRE"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            assertTrue("a lista andou com o dedo", rolarComODedo(scenario, -120) > 0)
            assertTrue("a lista voltou com o dedo", rolarComODedo(scenario, 120) < 0)
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                arrastar(rv, -150 * rv.resources.displayMetrics.density, 0f)
            }
            esperarAte(scenario, "gestos processados") { a -> !listaDoLeitor(a).isLayoutRequested }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            scenario.onActivity { a ->
                assertEquals(View.VISIBLE, cabecalhoDo(a).visibility)
                assertEquals(View.GONE, setinhaDo(a).visibility)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun verticalTempoComecaRecolhidoComASetinhaParaMostrar() {
        // rb-66 (passo 4): no vertical, TEMPO começa com a barra de cima recolhida e a setinha ⌄ aparece no alto.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir no vertical", visivel = false)
            scenario.onActivity { a ->
                assertEquals(View.VISIBLE, setinhaDo(a).visibility)
                assertEquals(a.getString(R.string.cd_mostrar_barras), setinhaDo(a).contentDescription.toString())
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun verticalSetinhaMostraEDesceAteOCabecalho() {
        // rb-66 (passo 4): o clique na setinha mostra a barra e a setinha desce logo abaixo dela (translationY igual à
        // altura do cabeçalho). Outro clique recolhe e a setinha volta ao alto.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir no vertical", visivel = false)
            scenario.onActivity { a -> setinhaDo(a).performClick() }
            esperarCabecalho(scenario, "setinha mostra o cabeçalho", visivel = true)
            esperarAte(scenario, "setinha logo abaixo do cabeçalho") { a ->
                cabecalhoDo(a).height > 0 && setinhaDo(a).translationY == cabecalhoDo(a).height.toFloat()
            }
            scenario.onActivity { a ->
                assertEquals(a.getString(R.string.cd_recolher_barras), setinhaDo(a).contentDescription.toString())
                setinhaDo(a).performClick()
            }
            esperarCabecalho(scenario, "setinha recolhe o cabeçalho", visivel = false)
            esperarAte(scenario, "setinha de volta ao alto") { a -> setinhaDo(a).translationY == 0f }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun verticalRolarComODedoRecolheEMostra() {
        // rb-66 (passo 4): rolar o conteúdo com o dedo para baixo recolhe a barra; para cima, mostra.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir no vertical", visivel = false)
            rolarComODedo(scenario, -300)
            esperarCabecalho(scenario, "rolar para baixo sem barra não mostra", visivel = false)
            rolarComODedo(scenario, 80)
            esperarCabecalho(scenario, "rolar 80 dp para cima mostra o cabeçalho", visivel = true)
            rolarComODedo(scenario, -80)
            esperarCabecalho(scenario, "rolar 80 dp para baixo recolhe o cabeçalho", visivel = false)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun verticalRolarUmPoucoParaCimaNaoMostra() {
        // rb-66 (passo 4): 20 dp para cima são pouco: a barra segue recolhida, com a lista andando de verdade.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir no vertical", visivel = false)
            rolarComODedo(scenario, -300)
            val limite = 48 * app.resources.displayMetrics.density
            val subiu = -rolarComODedo(scenario, 20)
            assertTrue("a lista subiu 20 dp com o dedo, menos que 48 dp: $subiu", subiu > 0 && subiu < limite)
            scenario.onActivity { a -> assertEquals(View.GONE, cabecalhoDo(a).visibility) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun verticalRolagemDoCodigoNaoMexeNoCabecalho() {
        // rb-66 (passo 4): a rolagem do código (smoothScrollBy, como a guiada e os saltos) não conta como rolagem com o
        // dedo: não mostra nem recolhe o cabeçalho.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir no vertical", visivel = false)
            scenario.onActivity { a -> listaDoLeitor(a).smoothScrollBy(0, 600) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            scenario.onActivity { a -> assertEquals(View.GONE, cabecalhoDo(a).visibility) }
            scenario.onActivity { a -> setinhaDo(a).performClick() }
            esperarCabecalho(scenario, "setinha mostra o cabeçalho", visivel = true)
            scenario.onActivity { a -> listaDoLeitor(a).smoothScrollBy(0, 600) }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            scenario.onActivity { a -> assertEquals(View.VISIBLE, cabecalhoDo(a).visibility) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun verticalBarraDaSelecaoEscondeOCabecalhoEVolta() {
        // rb-66 (passo 4): com a barra da seleção de texto aberta no topo, o cabeçalho e a setinha somem; ao fechar,
        // voltam (a barra aberta pela setinha segue aberta).
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            scenario.onActivity { a -> setinhaDo(a).performClick() }
            esperarCabecalho(scenario, "setinha mostra o cabeçalho", visivel = true)
            lateinit var modo: ModoFalso
            scenario.onActivity { a -> modo = abrirModoFalso(a, selecionarComFoco(listaDoLeitor(a), 0, 0, 5)) }
            esperarAte(scenario, "seleção no topo esconde o cabeçalho e a setinha") { a ->
                barraDaSelecaoTextoVisivel(a) && cabecalhoDo(a).visibility == View.GONE &&
                    setinhaDo(a).visibility == View.GONE
            }
            val esperaDoDuploToque = Duration.ofMillis(ViewConfiguration.getDoubleTapTimeout().toLong() + 200L)
            scenario.onActivity { modo.finish() }
            shadowOf(Looper.getMainLooper()).idleFor(esperaDoDuploToque)
            // Como no aparelho (rb-54): o modo fecha com a seleção viva e a barra fica;
            // o Voltar desfaz a seleção e fecha a barra.
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            esperarAte(scenario, "cabeçalho e setinha voltam ao fechar a seleção") { a ->
                !barraDaSelecaoTextoVisivel(a) && cabecalhoDo(a).visibility == View.VISIBLE &&
                    setinhaDo(a).visibility == View.VISIBLE
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun verticalManualRolarNaoMexeASetinhaAlterna() {
        // rb-66 (passo 4): no modo à mão, rolar com o dedo não mexe na barra, e o tempo também não; a setinha alterna.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "MANUAL"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir no modo à mão", visivel = false)
            assertTrue("a lista andou para baixo", rolarComODedo(scenario, -300) > 0)
            assertTrue("a lista andou para cima", rolarComODedo(scenario, 80) < 0)
            scenario.onActivity { a -> assertEquals(View.GONE, cabecalhoDo(a).visibility) }
            scenario.onActivity { a -> setinhaDo(a).performClick() }
            esperarCabecalho(scenario, "setinha mostra no modo à mão", visivel = true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            assertTrue("a lista andou para baixo com a barra à mão", rolarComODedo(scenario, -80) > 0)
            scenario.onActivity { a -> assertEquals(View.VISIBLE, cabecalhoDo(a).visibility) }
            scenario.onActivity { a -> setinhaDo(a).performClick() }
            esperarCabecalho(scenario, "setinha recolhe no modo à mão", visivel = false)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun verticalBarraDeSelecaoDeParagrafosMantemOCabecalhoReservado() {
        // rb-66 (passo 4), revisão: no vertical, com a barra de seleção de parágrafos aberta (no fluxo, no topo), o
        // cabeçalho fica à mostra e reservado e a setinha some, para não cobrir o botão "Gerar áudio". Rolar com o dedo
        // e o tempo não mexem nessa reserva.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            esperarCabecalho(scenario, "cabeçalho recolhido ao abrir no vertical", visivel = false)
            scenario.onActivity { modeloDe(it).onParagrafoLongPress(1) }
            esperarAte(scenario, "barra de seleção de parágrafos aberta") { a -> barraDeSelecaoVisivel(a) }
            esperarCabecalho(scenario, "cabeçalho à mostra com a barra de seleção", visivel = true)
            esperarAte(scenario, "conteúdo reserva a altura do cabeçalho") { a ->
                cabecalhoDo(a).height > 0 && conteudoDo(a).paddingTop == cabecalhoDo(a).height
            }
            scenario.onActivity { a -> assertEquals(View.GONE, setinhaDo(a).visibility) }
            var reservaAntes = -1
            scenario.onActivity { reservaAntes = conteudoDo(it).paddingTop }
            assertTrue("a lista andou com o dedo", rolarComODedo(scenario, -80) > 0)
            assertTrue("a lista voltou com o dedo", rolarComODedo(scenario, 80) < 0)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            scenario.onActivity { a ->
                assertEquals(View.VISIBLE, cabecalhoDo(a).visibility)
                assertEquals(View.GONE, setinhaDo(a).visibility)
                assertEquals(reservaAntes, conteudoDo(a).paddingTop)
            }
            scenario.onActivity { modeloDe(it).limparSelecao() }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun verticalTempoRecolheSozinhoEm5sSemInteracao() {
        // rb-66 (passo 4): mostrada pela setinha, a barra do modo TEMPO recolhe sozinha depois de uns 4 s no vertical.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeCima = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            scenario.onActivity { a -> setinhaDo(a).performClick() }
            esperarCabecalho(scenario, "setinha mostra o cabeçalho", visivel = true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            esperarCabecalho(scenario, "cabeçalho recolhido sozinho depois de 5 s no vertical", visivel = false)
            scenario.onActivity { a ->
                assertEquals(a.getString(R.string.cd_mostrar_barras), setinhaDo(a).contentDescription.toString())
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun selecaoDoToqueLongoNaoViraAPagina() {
        // rb-26b (revisão do passo 2): o toque longo que nasce no parágrafo longo é do Editor. O arraste lateral depois
        // dele não vira a página. O Robolectric não tem o modo de arraste do Editor (um UP sem ele põe o cursor no
        // toque), por isso a seleção não é a prova: a prova é o gesto ter ficado com o TextView (MOVE e UP, sem CANCEL).
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            var escondida: LinhaNaLista? = null
            scenario.onActivity { a -> escondida = primeiraLinhaEscondida(listaDoLeitor(a)) }
            val alvo = checkNotNull(escondida) { "nenhuma linha escondida: a página não corta o parágrafo longo" }
            val acoesNoTexto = mutableListOf<Int>()
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val tv = checkNotNull(tvEm(rv, 0)) { "parágrafo 0 fora da lista" }
                // Só leitura: registra as ações que chegam ao TextView, e devolve falso para não mudar o gesto.
                tv.setOnTouchListener { _, ev ->
                    acoesNoTexto.add(ev.actionMasked)
                    false
                }
                val x0 = tv.left + tv.width / 2f
                val y0 = tv.top + tv.height / 2f
                val dx = -100 * rv.resources.displayMetrics.density
                val baixo = MotionEvent.obtain(1_000L, 1_000L, MotionEvent.ACTION_DOWN, x0, y0, 0)
                rv.dispatchTouchEvent(baixo)
                Selection.setSelection(tv.text as Spannable, 0, 4)
                val movido = MotionEvent.obtain(1_000L, 1_200L, MotionEvent.ACTION_MOVE, x0 + dx, y0, 0)
                rv.dispatchTouchEvent(movido)
                val solto = MotionEvent.obtain(1_000L, 1_200L, MotionEvent.ACTION_UP, x0 + dx, y0, 0)
                rv.dispatchTouchEvent(solto)
                listOf(baixo, movido, solto).forEach { it.recycle() }
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                assertFalse(
                    "o TextView recebeu CANCEL: o gesto saiu do Editor",
                    acoesNoTexto.contains(MotionEvent.ACTION_CANCEL),
                )
                assertTrue(
                    "o MOVE não chegou ao TextView: $acoesNoTexto",
                    acoesNoTexto.contains(MotionEvent.ACTION_MOVE),
                )
                assertTrue("o UP não chegou ao TextView: $acoesNoTexto", acoesNoTexto.contains(MotionEvent.ACTION_UP))
                tvEm(rv, 0)?.setOnTouchListener(null)
                assertTrue(
                    "o arraste lateral virou a página depois do toque longo",
                    linhaNaLista(rv, alvo.pos, alvo.linha).topo != rv.paddingTop,
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun selecaoAbertaComOEditorNaoViraAPagina() {
        // rb-26b (revisão 4): seleção viva já no DOWN. Num toque longo novo ali, o Editor pede o gesto para si
        // (requestDisallowInterceptTouchEvent). O arraste lateral depois disso não vira a página e não manda CANCEL
        // ao TextView: o TextView tem de receber o MOVE e o UP. O Robolectric não tem o modo de arraste do Editor
        // (um UP sem ele põe o cursor no toque), por isso a seleção não é conferida aqui: a prova é o gesto ter
        // ficado com o TextView e a página não ter virado.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            var escondida: LinhaNaLista? = null
            scenario.onActivity { a -> escondida = primeiraLinhaEscondida(listaDoLeitor(a)) }
            val alvo = checkNotNull(escondida) { "nenhuma linha escondida: a página não corta o parágrafo longo" }
            val acoesNoTexto = mutableListOf<Int>()
            var marcaAntesDoMove = false
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val tv = selecionarComFoco(rv, 0, 0, 4)
                // Só leitura: registra as ações que chegam ao TextView, e devolve falso para não mudar o gesto.
                tv.setOnTouchListener { _, ev ->
                    acoesNoTexto.add(ev.actionMasked)
                    false
                }
                val x0 = tv.left + tv.width / 2f
                val y0 = tv.top + tv.height / 2f
                val dx = -100 * rv.resources.displayMetrics.density
                val baixo = MotionEvent.obtain(1_000L, 1_000L, MotionEvent.ACTION_DOWN, x0, y0, 0)
                rv.dispatchTouchEvent(baixo)
                // O Editor, no toque longo, pede o gesto para si e troca a seleção pela palavra sob o dedo.
                rv.requestDisallowInterceptTouchEvent(true)
                marcaAntesDoMove = rv.editorDonoDoGesto
                Selection.setSelection(tv.text as Spannable, 5, 9)
                val movido = MotionEvent.obtain(1_000L, 1_200L, MotionEvent.ACTION_MOVE, x0 + dx, y0, 0)
                rv.dispatchTouchEvent(movido)
                val solto = MotionEvent.obtain(1_000L, 1_200L, MotionEvent.ACTION_UP, x0 + dx, y0, 0)
                rv.dispatchTouchEvent(solto)
                listOf(baixo, movido, solto).forEach { it.recycle() }
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                val tv = checkNotNull(tvEm(rv, 0)) { "parágrafo 0 fora da lista" }
                assertTrue("o Editor não tinha pedido o gesto antes do MOVE", marcaAntesDoMove)
                assertFalse(
                    "o TextView recebeu CANCEL: o gesto saiu do Editor",
                    acoesNoTexto.contains(MotionEvent.ACTION_CANCEL),
                )
                assertTrue(
                    "o MOVE não chegou ao TextView: $acoesNoTexto",
                    acoesNoTexto.contains(MotionEvent.ACTION_MOVE),
                )
                assertTrue("o UP não chegou ao TextView: $acoesNoTexto", acoesNoTexto.contains(MotionEvent.ACTION_UP))
                assertTrue(
                    "o arraste lateral virou a página depois de o Editor pedir o gesto",
                    linhaNaLista(rv, alvo.pos, alvo.linha).topo != rv.paddingTop,
                )
                tv.setOnTouchListener(null)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun arrasteDiagonalNaFolgaNaoRolaALista() {
        // rb-26b (revisão 4): um começo diagonal dentro da folga não pode deixar o RecyclerView entrar em arraste. O
        // MOVE diagonal passa do slop (1,5 slop nos dois eixos), então sem a correção a lista rolava com o dedo.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            val estados = mutableListOf<Int>()
            var estadosDoArraste = listOf<Int>()
            var inicio = 0
            var antesDoUp = 0
            var depoisDoUp = 0
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                    override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                        estados.add(newState)
                    }
                })
                inicio = rv.computeVerticalScrollOffset()
                val densidade = rv.resources.displayMetrics.density
                val slop = ViewConfiguration.get(rv.context).scaledTouchSlop.toFloat()
                // Mesmo x do arraste de teste (centro + 50 dp, para o lateral de -100 dp caber na lista).
                val x0 = rv.width / 2f + 50 * densidade
                val y0 = rv.height / 2f
                val diagonal = slop * 1.5f
                val recuo = -100 * densidade
                val baixo = MotionEvent.obtain(1_000L, 1_000L, MotionEvent.ACTION_DOWN, x0, y0, 0)
                val torto = MotionEvent.obtain(1_000L, 1_100L, MotionEvent.ACTION_MOVE, x0 + diagonal, y0 + diagonal, 0)
                val lateral = MotionEvent.obtain(1_000L, 1_200L, MotionEvent.ACTION_MOVE, x0 + recuo, y0, 0)
                val solto = MotionEvent.obtain(1_000L, 1_200L, MotionEvent.ACTION_UP, x0 + recuo, y0, 0)
                rv.dispatchTouchEvent(baixo)
                rv.dispatchTouchEvent(torto)
                rv.dispatchTouchEvent(lateral)
                antesDoUp = rv.computeVerticalScrollOffset()
                estadosDoArraste = estados.toList()
                rv.dispatchTouchEvent(solto)
                listOf(baixo, torto, lateral, solto).forEach { it.recycle() }
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            scenario.onActivity { a -> depoisDoUp = listaDoLeitor(a).computeVerticalScrollOffset() }
            assertTrue(
                "a lista saiu do IDLE durante o arraste: $estadosDoArraste",
                estadosDoArraste.all { it == RecyclerView.SCROLL_STATE_IDLE },
            )
            assertEquals("a lista andou com o dedo antes do UP", inicio, antesDoUp)
            assertTrue("a página não virou depois do UP", depoisDoUp > inicio)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /**
     * Progresso que põe a narração na [linha] do parágrafo [pos] (o mesmo offset da guiada), [deslocamento] caracteres
     * depois do começo dela. O StateFlow descarta um estado igual, então os testes mudam de ponto dentro da linha.
     */
    private fun progressoDaLinha(rv: RecyclerView, pos: Int, linha: Int, deslocamento: Int = 0): Float {
        val tv = checkNotNull(tvEm(rv, pos)) { "parágrafo $pos fora da lista" }
        val layout = checkNotNull(tv.layout) { "parágrafo $pos sem layout" }
        val inicio = layout.getLineStart(linha) + deslocamento
        check(inicio < layout.getLineEnd(linha)) { "linha $linha do parágrafo $pos curta demais para o deslocamento" }
        return (inicio + 0.5f) / tv.text.length
    }

    /** Progresso e índice da primeira linha do parágrafo [pos] que o corte esconde. */
    private fun progressoDaPrimeiraLinhaEscondida(rv: RecyclerView, pos: Int): Pair<Float, Int> {
        val base = rv.height - rv.paddingBottom
        val tv = checkNotNull(tvEm(rv, pos)) { "parágrafo $pos fora da lista" }
        val layout = checkNotNull(tv.layout) { "parágrafo $pos sem layout" }
        val y0 = tv.top + tv.totalPaddingTop
        val linha = (0 until layout.lineCount).first { y0 + layout.getLineBottom(it) > base }
        return progressoDaLinha(rv, pos, linha) to linha
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun painelDeBaixoQueCresceNoModoPaginasMantemAPrimeiraLinha() {
        // rb-66 (passo 5): no modo páginas, o painel de baixo que cresce come o espaço da página. Com a lista parada e
        // um parágrafo focado, a 1ª linha fica no lugar (a mesma posição e o mesmo offset) e a página segue alinhada.
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarModoPaginas(scenario)
            scenario.onActivity { a ->
                assertTrue("o parágrafo 1 pega o foco", checkNotNull(tvEm(listaDoLeitor(a), 1)).requestFocus())
            }
            // O painel entra pequeno primeiro: a conta das barras muda uma vez, e o ajuste seguinte é só de altura.
            scenario.onActivity { a ->
                a.findViewById<View>(R.id.layoutGuidedPlayer).apply {
                    // Mais baixo que o natural (~135 dp, aberto no SEMPRE): a base fica abaixo do topo do parágrafo 1.
                    layoutParams.height = listaDoLeitor(a).height / 8
                    visibility = View.VISIBLE
                }
            }
            esperarAte(scenario, "painel pequeno assentado na base") { a ->
                val rv = listaDoLeitor(a)
                a.findViewById<View>(R.id.layoutGuidedPlayer).height > 0 && !rv.isLayoutRequested
            }
            var paddingAntes = 0
            var antes = Pair(0, 0)
            var crescimento = 0
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                paddingAntes = rv.paddingBottom
                antes = posicaoEOffsetDaPrimeiraLinha(rv)
                crescimento = crescimentoAteOMeioDoParagrafo(rv, 1)
            }
            scenario.onActivity { a ->
                a.findViewById<View>(R.id.layoutGuidedPlayer).apply {
                    layoutParams.height = height + crescimento
                    requestLayout()
                }
            }
            esperarAte(scenario, "painel alto assentado na base") { a ->
                val rv = listaDoLeitor(a)
                rv.paddingBottom > paddingAntes && !rv.isLayoutRequested
            }
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                // Pré-condição: o parágrafo focado tem de cruzar a base nova, senão o teste não exercita o corte.
                val paragrafo = checkNotNull(tvEm(rv, 1)) { "parágrafo 1 fora da lista" }
                val base = rv.height - rv.paddingBottom
                assertTrue(
                    "o parágrafo 1 deveria cruzar a base nova: topo ${paragrafo.top}, base $base, " +
                        "fim ${paragrafo.bottom}",
                    paragrafo.top < base && paragrafo.bottom > base,
                )
                assertEquals("a 1ª linha deveria ficar na mesma posição e com o mesmo offset",
                    antes, posicaoEOffsetDaPrimeiraLinha(rv))
                val altura = rv.height - rv.paddingBottom - rv.paddingTop
                assertEquals("a página deveria estar alinhada",
                    0, RegraDasPaginasDoLeitor.ajusteDoTopo(rv.linhasNaTela(), rv.paddingTop, altura))
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun painelDeBaixoQueCresceNoVerticalMantemAPrimeiraLinha() {
        // rb-67 (item 18a): no vertical, o painel de baixo que cresce come o espaço da lista. Com a lista parada e um
        // parágrafo focado, o texto não sobe: a 1ª linha fica na mesma posição e com o mesmo offset.
        val livro = livroComParagrafoLongo()
        AppPrefs(app).readerRolagemHorizontal = false
        AppPrefs(app).readerBarraDeBaixo = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoSomenteLeitura(livro)).use { scenario ->
            esperarVerticalMedido(scenario)
            scenario.onActivity { a ->
                assertTrue("o parágrafo 1 pega o foco", checkNotNull(tvEm(listaDoLeitor(a), 1)).requestFocus())
            }
            // O painel entra pequeno primeiro: a conta das barras muda uma vez, e o ajuste seguinte é só de altura.
            scenario.onActivity { a ->
                a.findViewById<View>(R.id.layoutGuidedPlayer).apply {
                    layoutParams.height = listaDoLeitor(a).height / 8
                    visibility = View.VISIBLE
                }
            }
            esperarAte(scenario, "painel pequeno assentado na base") { a ->
                val rv = listaDoLeitor(a)
                a.findViewById<View>(R.id.layoutGuidedPlayer).height > 0 && !rv.isLayoutRequested
            }
            var paddingAntes = 0
            var antes = Pair(0, 0)
            var crescimento = 0
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                paddingAntes = rv.paddingBottom
                antes = posicaoEOffsetDaPrimeiraLinha(rv)
                crescimento = crescimentoAteOMeioDoParagrafo(rv, 1)
            }
            scenario.onActivity { a ->
                a.findViewById<View>(R.id.layoutGuidedPlayer).apply {
                    layoutParams.height = height + crescimento
                    requestLayout()
                }
            }
            esperarAte(scenario, "painel alto assentado na base") { a ->
                val rv = listaDoLeitor(a)
                rv.paddingBottom > paddingAntes && !rv.isLayoutRequested
            }
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                // Pré-condição: o parágrafo focado tem de cruzar a base nova, senão o teste não exercita o corte.
                val paragrafo = checkNotNull(tvEm(rv, 1)) { "parágrafo 1 fora da lista" }
                val base = rv.height - rv.paddingBottom
                assertTrue(
                    "o parágrafo 1 deveria cruzar a base nova: topo ${paragrafo.top}, base $base, " +
                        "fim ${paragrafo.bottom}",
                    paragrafo.top < base && paragrafo.bottom > base,
                )
                assertEquals(
                    "o texto não deveria subir com o painel que abre",
                    antes,
                    posicaoEOffsetDaPrimeiraLinha(rv),
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun barraDaSelecaoAltaReservaAlturaComATiraNaBase() {
        // rb-67 (item 18b): com a tira na base no modo páginas e a fonte grande, a página reserva a barra da seleção
        // (mais alta que a tira). O espaço de baixo não muda quando a seleção abre, e a barra fica abaixo do corte.
        AppPrefs(app).readerBarraDeBaixo = "TEMPO"
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
                esperarGuiadaNoModoPaginas(scenario)
                esperarAte(scenario, "painel recolhido na tira, sem a voz") { a ->
                    !a.findViewById<View>(R.id.btnGuidedVoz).isShown &&
                        a.findViewById<View>(R.id.btnGuidedRecolher).isShown
                }
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
                var paddingAntes = 0
                scenario.onActivity { a ->
                    val rv = listaDoLeitor(a)
                    paddingAntes = rv.paddingBottom
                    // Pré-condição: a reserva (barra + folga) é quem manda no espaço de baixo, porque a barra é mais
                    // alta que a tira. Sem ela, ficaria o respiro da tira (tira + folga) e o teste não exercitaria a
                    // reserva.
                    val barra = a.findViewById<View>(R.id.barraSelecaoTexto)
                    val reserva = reservaDaBarraDaSelecao(barra, rv)
                    assertEquals("a reserva da barra da seleção deveria mandar", reserva, paddingAntes)
                }
                lateinit var modo: ModoFalso
                scenario.onActivity { a -> modo = abrirModoFalso(a, selecionarComFoco(lista(a), 2, 0, 5)) }
                esperarAte(scenario, "barra da seleção embaixo, cedendo o painel") { a ->
                    barraDaSelecaoTextoVisivel(a) && listaDoLeitor(a).baseCedidaASelecao
                }
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
                scenario.onActivity { a ->
                    val rv = listaDoLeitor(a)
                    assertEquals(
                        "a página não deveria mudar de tamanho com a seleção aberta",
                        paddingAntes,
                        rv.paddingBottom,
                    )
                    val corte = rv.paginacao!!.corte()
                    val topoDaBarra = topoNaLista(a.findViewById(R.id.barraSelecaoTexto), rv)
                    assertTrue(
                        "a barra da seleção ($topoDaBarra px) deveria ficar abaixo do corte ($corte px)",
                        topoDaBarra >= corte,
                    )
                }
                scenario.onActivity { modo.finish() }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /** Topo da [view] em relação ao topo da [lista], em pixels da janela (rb-67, item 18b). */
    private fun topoNaLista(view: View, lista: View): Int {
        val posView = IntArray(2).also { view.getLocationInWindow(it) }
        val posLista = IntArray(2).also { lista.getLocationInWindow(it) }
        return posView[1] - posLista[1]
    }

    /** Posição e offset (em relação ao topo da página) do primeiro item visível, no modo páginas (rb-66, passo 5). */
    private fun posicaoEOffsetDaPrimeiraLinha(rv: RecyclerViewParagrafos): Pair<Int, Int> {
        val lm = rv.layoutManager as LinearLayoutManager
        val pos = lm.findFirstVisibleItemPosition()
        return Pair(pos, checkNotNull(lm.findViewByPosition(pos)).top - rv.paddingTop)
    }

    /**
     * Quanto o painel de baixo cresce para a base da página cair no meio do caminho entre o topo do parágrafo [pos] e
     * a base de agora (rb-66, passo 5): o painel cresce de verdade, e o parágrafo cruza a base nova.
     */
    private fun crescimentoAteOMeioDoParagrafo(rv: RecyclerView, pos: Int): Int {
        val base = rv.height - rv.paddingBottom
        val topo = checkNotNull(tvEm(rv, pos)) { "parágrafo $pos fora da lista" }.top
        check(base - topo > 1) { "o parágrafo $pos começa abaixo da base $base: topo $topo" }
        return (base - topo) / 2
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun painelDaGuiadaComTempoComecaComoTiraEAbreComASetaEVoltaSozinho() {
        // rb-66 (passo 5): no modo TEMPO o painel da guiada começa recolhido (sem o botão de voz, que fica no painel
        // aberto). A seta abre; cinco segundos sem interação recolhem de novo.
        AppPrefs(app).readerBarraDeBaixo = "TEMPO"
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            esperarAte(scenario, "painel recolhido na tira, sem a voz") { a ->
                !a.findViewById<View>(R.id.btnGuidedVoz).isShown && a.findViewById<View>(R.id.btnGuidedRecolher).isShown
            }
            scenario.onActivity { a -> a.findViewById<View>(R.id.btnGuidedRecolher).performClick() }
            esperarAte(scenario, "painel aberto pela seta") { a -> a.findViewById<View>(R.id.btnGuidedVoz).isShown }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            esperarAte(scenario, "painel recolhido de novo depois de 5 s") { a ->
                !a.findViewById<View>(R.id.btnGuidedVoz).isShown
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /** Leitura guiada no modo páginas, no parágrafo 3 (índice 2), com a voz parada: só o progresso anda (rb-26b). */
    private fun intencaoGuiadaNoModoPaginas(): Intent {
        val textos = PARAGRAFOS.toMutableList().apply { this[2] = PARAGRAFO_LONGO }
        val livro = gravarLivroNoCache(livroDeTeste(textos), textos)
        AppPrefs(app).readerRolagemHorizontal = true
        AppPrefs(app).salvarPosicaoLeitura(livro.absolutePath, 2, textos.size)
        // Voz falsa que espera para sempre, como no teste do rb-65.
        val vozQueEspera = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
                awaitCancellation()
            }
        }
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera }
        return Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, true)
    }

    private fun esperarGuiadaNoModoPaginas(scenario: ActivityScenario<ReaderActivity>) {
        esperarAte(scenario, "guiada no parágrafo 3 com a lista parada, no modo páginas") { a ->
            GuidedPlaybackBridge.manager?.state?.value?.index == 2 &&
                lista(a).scrollState == RecyclerView.SCROLL_STATE_IDLE &&
                listaDoLeitor(a).paginacao?.ativa == true && tvEm(lista(a), 2)?.layout != null
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun guiadaViraAPaginaUmaVezENaoOscila() {
        // rb-26b (passo 3): a linha narrada escondida vira a página uma vez; voltar e ir não sobe a lista (rb-65).
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            var progresso = 0f
            var linha = 0
            scenario.onActivity { a ->
                val (p, l) = progressoDaPrimeiraLinhaEscondida(listaDoLeitor(a), 2)
                progresso = p
                linha = l
            }
            // (g) Um tique: a linha narrada vai ao topo. Mais três tiques, cada um num ponto novo da mesma linha,
            // não viram a página de novo.
            val depoisDoPrimeiro = emitirProgresso(scenario, progresso)
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                assertEquals(rv.paddingTop, linhaNaLista(rv, 2, linha).topo)
            }
            var depoisDosTres = depoisDoPrimeiro
            for (deslocamento in 1..3) {
                var pct = 0f
                scenario.onActivity { a -> pct = progressoDaLinha(listaDoLeitor(a), 2, linha, deslocamento) }
                depoisDosTres = emitirProgresso(scenario, pct)
            }
            assertEquals("virou mais de uma vez", depoisDoPrimeiro, depoisDosTres)

            // (h) Vai e volta entre a linha de cima e a narrada: a lista só desce, nunca sobe.
            var pctDeCima = 0f
            scenario.onActivity { a -> pctDeCima = progressoDaLinha(listaDoLeitor(a), 2, 0) }
            val tops = mutableListOf(depoisDoPrimeiro)
            for (pct in listOf(pctDeCima, progresso, pctDeCima, progresso)) tops.add(emitirProgresso(scenario, pct))
            assertTrue(
                "A lista subiu com o progresso que voltou: $tops",
                tops.zipWithNext().all { (antes, depois) -> depois <= antes },
            )
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun barraDaSelecaoEmbaixoNoModoPaginasCedeOPainel() {
        // rb-26b (passo 3): no modo páginas a barra da seleção fica embaixo, no lugar do painel da guiada, e o texto
        // não se mexe (sem descida, mesmo padding, mesmo corte, mesmas linhas).
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            var paddingAntes = 0
            var corteAntes = 0
            var linhasAntes: List<LinhaNaLista> = emptyList()
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                paddingAntes = rv.paddingBottom
                corteAntes = rv.paginacao!!.corte()
                linhasAntes = linhasNaLista(rv)
            }
            lateinit var modo: ModoFalso
            scenario.onActivity { a -> modo = abrirModoFalso(a, selecionarComFoco(lista(a), 2, 0, 5)) }
            esperarAte(scenario, "barra da seleção embaixo e o painel cedido") { a ->
                val gravidade = (a.findViewById<View>(R.id.barraSelecaoTexto).layoutParams as FrameLayout.LayoutParams)
                    .gravity
                barraDaSelecaoTextoVisivel(a) && gravidade == Gravity.BOTTOM && listaDoLeitor(a).baseCedidaASelecao &&
                    a.findViewById<View>(R.id.layoutGuidedPlayer).visibility == View.INVISIBLE
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            scenario.onActivity { a ->
                val rv = listaDoLeitor(a)
                assertEquals(0f, rv.translationY, 0f)
                assertEquals(0, rv.descidaDaSelecao)
                assertEquals(paddingAntes, rv.paddingBottom)
                assertEquals(corteAntes, rv.paginacao!!.corte())
                assertEquals(linhasAntes, linhasNaLista(rv))
            }
            // Corrida: a guiada pausa e a barra segue com o painel cedido (a guiada não repõe o VISIBLE).
            scenario.onActivity { GuidedPlaybackBridge.manager?.pause() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            scenario.onActivity { a ->
                assertEquals(View.INVISIBLE, a.findViewById<View>(R.id.layoutGuidedPlayer).visibility)
                assertTrue(listaDoLeitor(a).baseCedidaASelecao)
            }
            // Fechar: a seleção sai, a barra some e o painel volta.
            val esperaDoDuploToque = Duration.ofMillis(ViewConfiguration.getDoubleTapTimeout().toLong() + 200L)
            scenario.onActivity { modo.finish() }
            shadowOf(Looper.getMainLooper()).idleFor(esperaDoDuploToque)
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            esperarAte(scenario, "barra some e o painel volta") { a ->
                !barraDaSelecaoTextoVisivel(a) &&
                    a.findViewById<View>(R.id.layoutGuidedPlayer).visibility == View.VISIBLE
            }
            scenario.onActivity { a ->
                assertFalse(listaDoLeitor(a).baseCedidaASelecao)
                assertEquals(0f, listaDoLeitor(a).translationY, 0f)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun barraDaSelecaoNoVerticalFicaNoTopoSemCederOPainel() {
        // rb-26b (passo 3): no vertical a barra continua no topo, com a descida, e o painel da guiada não é cedido.
        val intent = intencaoGuiadaNoModoPaginas()
        AppPrefs(app).readerRolagemHorizontal = false
        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarAte(scenario, "guiada no parágrafo 2 com a lista parada, no vertical") { a ->
                GuidedPlaybackBridge.manager?.state?.value?.index == 2 &&
                    lista(a).scrollState == RecyclerView.SCROLL_STATE_IDLE && tvEm(lista(a), 2)?.layout != null
            }
            lateinit var modo: ModoFalso
            scenario.onActivity { a -> modo = abrirModoFalso(a, selecionarComFoco(lista(a), 2, 0, 5)) }
            esperarAte(scenario, "barra da seleção no topo") { a ->
                val gravidade = (a.findViewById<View>(R.id.barraSelecaoTexto).layoutParams as FrameLayout.LayoutParams)
                    .gravity
                barraDaSelecaoTextoVisivel(a) && gravidade == Gravity.TOP
            }
            scenario.onActivity { a ->
                assertEquals(View.VISIBLE, a.findViewById<View>(R.id.layoutGuidedPlayer).visibility)
                assertFalse(listaDoLeitor(a).baseCedidaASelecao)
            }
            scenario.onActivity { modo.finish() }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun chipVoltarNarracaoLevaAPaginaDoNarrado() {
        // rb-26b (passo 3): a página manual some do narrado; o botão leva de volta à página em que ele está. No modo
        // páginas o "Voltar à narração" fica no painel da guiada (passo 4), por isso o botão do painel.
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            var progresso = 0f
            var linha = 0
            scenario.onActivity { a ->
                val (p, l) = progressoDaPrimeiraLinhaEscondida(listaDoLeitor(a), 2)
                progresso = p
                linha = l
            }
            emitirProgresso(scenario, progresso)
            // (i) Duas teclas de página: o usuário rola para longe e o botão do painel aparece.
            scenario.onActivity { a ->
                repeat(2) { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)) }
            }
            esperarAte(scenario, "botão Voltar à narração do painel visível") { a ->
                a.findViewById<View>(R.id.btnGuidedVoltarNarracao).visibility == View.VISIBLE
            }
            scenario.onActivity { a -> a.findViewById<View>(R.id.btnGuidedVoltarNarracao).performClick() }
            // O clique só pede o salto: o layout, o alinhamento do topo e o gancho que leva à linha narrada rodam
            // depois do layout (rb-26b). Sem emitir progresso, a página já tem de estar na linha narrada.
            esperarAte(scenario, "salto do botão aplicado") { a -> !lista(a).isLayoutRequested }
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { a -> conferirLinhaNarradaNaPagina(listaDoLeitor(a), 2, linha) }
            // Mesma linha, outro ponto: o tique não pode tirar a página da narração.
            var outroPonto = 0f
            scenario.onActivity { a -> outroPonto = progressoDaLinha(listaDoLeitor(a), 2, linha, deslocamento = 1) }
            emitirProgresso(scenario, outroPonto)
            scenario.onActivity { a -> conferirLinhaNarradaNaPagina(listaDoLeitor(a), 2, linha) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "land")
    fun paisagemTemOsIdsDoPainelEDaBarraEOPainelCabeEmUmaLinha() {
        // rb-26b (passo 5): na paisagem o painel e a barra da seleção vêm dos layouts layout-land, com os mesmos ids.
        // O painel tem de medir até 72 dp (a linha de 48 dp dos botões mais o padding), o que cabe no ~360 dp da tela.
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            scenario.onActivity { a ->
                assertEquals(Configuration.ORIENTATION_LANDSCAPE, a.resources.configuration.orientation)
                conferirIdsDoPainelEDaBarra(a)
                val painel = a.findViewById<View>(R.id.layoutGuidedPlayer)
                assertTrue("o painel da paisagem não foi medido (${painel.height}px)", painel.height > 0)
                assertTrue(
                    "o painel da paisagem mede ${painel.height}px, acima de ${a.dpToPx(72)}px (72 dp)",
                    painel.height <= a.dpToPx(72)
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "port")
    fun retratoTemOsMesmosIdsDoPainelEDaBarra() {
        // rb-26b (passo 5): o retrato continua com os mesmos ids do painel e da barra (só extraídos para os includes).
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            scenario.onActivity { a ->
                assertEquals(Configuration.ORIENTATION_PORTRAIT, a.resources.configuration.orientation)
                conferirIdsDoPainelEDaBarra(a)
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "land")
    fun paisagemVoltarNarracaoDoPainelLevaALinhaNarradaComAGuiadaPausada() {
        // rb-26b: na paisagem o botão do painel tem listener logo depois de abrir, e o toque com a guiada pausada leva
        // a página até a linha narrada (não só ao início do parágrafo).
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            scenario.onActivity { a ->
                assertTrue(a.findViewById<View>(R.id.btnGuidedVoltarNarracao).hasOnClickListeners())
            }
            conferirBotaoDoPainelComGuiadaPausada(scenario)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "port")
    fun retratoVoltarNarracaoDoPainelLevaALinhaNarradaComAGuiadaPausada() {
        // rb-26b: no retrato, com a guiada pausada, o botão do painel também leva à linha narrada.
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            conferirBotaoDoPainelComGuiadaPausada(scenario)
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "land")
    fun girarComGuiadaPausadaMantemALinhaNarradaNaPagina() {
        // rb-26b: com a guiada pausada o progresso (0) já saiu do estado; ao girar, a página tem de ir até a linha
        // narrada guardada na pausa, e não só ao início do parágrafo.
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            var progresso = 0f
            var linha = 0
            scenario.onActivity { a ->
                val (p, l) = progressoDaPrimeiraLinhaEscondida(listaDoLeitor(a), 2)
                progresso = p
                linha = l
            }
            emitirProgresso(scenario, progresso)
            scenario.onActivity { GuidedPlaybackBridge.manager!!.pause() }
            // Duas teclas de página: a narração fica para trás na tela antes de girar.
            scenario.onActivity { a ->
                repeat(2) { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)) }
            }
            scenario.recreate()
            esperarAte(scenario, "tela recriada no modo páginas com a guiada pausada") { a ->
                listaDoLeitor(a).paginacao?.ativa == true && tvEm(lista(a), 2)?.layout != null &&
                    !lista(a).isLayoutRequested
            }
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { a -> conferirLinhaNarradaNaPagina(listaDoLeitor(a), 2, linha) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "land")
    fun voltarNarracaoComRestauracaoPendenteAindaLeVaALinhaNarrada() {
        // rb-26b: o restaurar da posição (post com scrollToPositionWithOffset) pode pedir outro salto depois do botão.
        // O gancho espera esse salto terminar, e a página fica na linha narrada.
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            var progresso = 0f
            var linha = 0
            scenario.onActivity { a ->
                val (p, l) = progressoDaPrimeiraLinhaEscondida(listaDoLeitor(a), 2)
                progresso = p
                linha = l
            }
            emitirProgresso(scenario, progresso)
            scenario.onActivity { a ->
                repeat(2) { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)) }
            }
            esperarAte(scenario, "botão Voltar à narração do painel visível") { a ->
                a.findViewById<View>(R.id.btnGuidedVoltarNarracao).visibility == View.VISIBLE
            }
            scenario.onActivity { GuidedPlaybackBridge.manager!!.pause() }
            // O restaurar (restaurarPosicaoSeNecessario) roda depois do 1º layout do salto e antes do post do gancho
            // (aoTerminarSalto). O listener de layout global roda nesse ponto: o post do gancho já está na fila, e o
            // salto novo é pedido antes do próximo layout.
            var restaurou = false
            scenario.onActivity { a ->
                val lista = lista(a)
                lista.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        lista.viewTreeObserver.removeOnGlobalLayoutListener(this)
                        restaurou = true
                        (lista.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(2, 0)
                    }
                })
                a.findViewById<View>(R.id.btnGuidedVoltarNarracao).performClick()
            }
            esperarAte(scenario, "os dois saltos aplicados") { a -> restaurou && !lista(a).isLayoutRequested }
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { a -> conferirLinhaNarradaNaPagina(listaDoLeitor(a), 2, linha) }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /**
     * Botão "Voltar à narração" do painel com a guiada pausada (rb-26b): a pausa guarda o progresso da linha narrada,
     * e o toque leva a página até ela. Com a guiada tocando, o tique cuida disso; aqui não há tique.
     */
    private fun conferirBotaoDoPainelComGuiadaPausada(scenario: ActivityScenario<ReaderActivity>) {
        var progresso = 0f
        var linha = 0
        scenario.onActivity { a ->
            val (p, l) = progressoDaPrimeiraLinhaEscondida(listaDoLeitor(a), 2)
            progresso = p
            linha = l
        }
        emitirProgresso(scenario, progresso)
        // Duas teclas de página: o usuário rola para longe da narração e o botão do painel aparece.
        scenario.onActivity { a ->
            repeat(2) { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)) }
        }
        esperarAte(scenario, "botão Voltar à narração do painel visível") { a ->
            a.findViewById<View>(R.id.btnGuidedVoltarNarracao).visibility == View.VISIBLE
        }
        scenario.onActivity { GuidedPlaybackBridge.manager!!.pause() }
        scenario.onActivity { assertEquals(0f, GuidedPlaybackBridge.manager!!.state.value.progressPct, 0f) }
        scenario.onActivity { a -> a.findViewById<View>(R.id.btnGuidedVoltarNarracao).performClick() }
        esperarAte(scenario, "salto do botão aplicado") { a -> !lista(a).isLayoutRequested }
        shadowOf(Looper.getMainLooper()).idle()
        scenario.onActivity { a ->
            val rv = listaDoLeitor(a)
            conferirLinhaNarradaNaPagina(rv, 2, linha)
            assertTrue("o início do parágrafo deveria ter subido além do topo", tvEm(rv, 2)!!.top < rv.paddingTop)
            assertEquals(View.GONE, a.findViewById<View>(R.id.btnGuidedVoltarNarracao).visibility)
        }
    }

    /** A linha narrada inteira na página, com a página alinhada no topo (rb-26b). */
    private fun conferirLinhaNarradaNaPagina(rv: RecyclerViewParagrafos, pos: Int, linha: Int) {
        val narrada = linhaNaLista(rv, pos, linha)
        assertTrue("a linha narrada deveria estar na página", narrada.topo >= rv.paddingTop)
        assertTrue("a linha narrada deveria estar inteira", narrada.base <= rv.paginacao!!.corte())
        val altura = rv.height - rv.paddingBottom - rv.paddingTop
        val ajuste = RegraDasPaginasDoLeitor.ajusteDoTopo(rv.linhasNaTela(), rv.paddingTop, altura)
        assertEquals("a página deveria estar alinhada", 0, ajuste)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "pt-w360dp-h800dp-port")
    fun rotuloDoBotaoDoPainelCabeComFonteGrandeEmPortugues() {
        conferirRotuloDoBotaoComFonteGrande()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "es-w360dp-h800dp-port")
    fun rotuloDoBotaoDoPainelCabeComFonteGrandeEmEspanhol() {
        // O espanhol é o rótulo mais longo ("Volver a la narración" no texto cheio; "Narración" no curto).
        conferirRotuloDoBotaoComFonteGrande()
    }

    /**
     * rb-26b, rodada 3: no retrato de 360 dp com fonte 1,3, o botão do painel mostra o rótulo curto inteiro, sem
     * reticências, e os chips de passos e de velocidade também. O texto tem de caber com folga para fontes mais largas
     * (MiSans): se não couber, o ajuste é nos paddings, não no tamanho do texto.
     */
    private fun conferirRotuloDoBotaoComFonteGrande() {
        RuntimeEnvironment.setFontScale(1.3f)
        ActivityScenario.launch<ReaderActivity>(intencaoGuiadaNoModoPaginas()).use { scenario ->
            esperarGuiadaNoModoPaginas(scenario)
            // Duas teclas de página: o modo manual liga e o botão do painel aparece.
            scenario.onActivity { a ->
                repeat(2) { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)) }
            }
            esperarAte(scenario, "botão Voltar à narração do painel visível") { a ->
                a.findViewById<View>(R.id.btnGuidedVoltarNarracao).visibility == View.VISIBLE
            }
            // Como no print do usuário (pausada, sem síntese): a soneca mostra o emoji e o spinner está escondido.
            scenario.onActivity { a ->
                a.findViewById<TextView>(R.id.tvGuidedSoneca).apply {
                    text = "\uD83D\uDE34"
                    visibility = View.VISIBLE
                }
                a.findViewById<View>(R.id.progressGuidedLoading).visibility = View.GONE
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            scenario.onActivity { a ->
                val botao = a.findViewById<MaterialButton>(R.id.btnGuidedVoltarNarracao)
                assertEquals(a.getString(R.string.guided_voltar_narracao_curto), botao.text.toString())
                val chips = listOf<TextView>(
                    botao,
                    a.findViewById<TextView>(R.id.tvGuidedPassos),
                    a.findViewById<TextView>(R.id.btnGuidedVelocidade),
                )
                for (tv in chips) {
                    val layout = checkNotNull(tv.layout) { "'${tv.text}' sem layout" }
                    assertEquals("'${tv.text}' tem reticências", 0, layout.getEllipsisCount(0))
                }
                // Folga para fontes mais largas (MiSans): o texto cabe em 90% da área de texto. O totalPadding do
                // MaterialButton já inclui o ícone e o iconPadding (são compound drawable e drawablePadding).
                val espaco = botao.width - botao.totalPaddingLeft - botao.totalPaddingRight
                val largura = botao.paint.measureText(botao.text.toString())
                assertTrue(
                    "O rótulo mede $largura px e o espaço é $espaco px: sem folga para fontes mais largas",
                    largura <= espaco * 0.9f,
                )
            }
        }
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    /**
     * Os ids do painel da guiada e da barra da seleção, que os includes trazem em cada orientação (rb-26b, passo 5).
     */
    private fun conferirIdsDoPainelEDaBarra(a: ReaderActivity) {
        val ids = listOf(
            R.id.layoutGuidedPlayer, R.id.divisorGuidedPlayer, R.id.btnGuidedVoltarNarracao, R.id.tvGuidedStatus,
            R.id.tvGuidedSoneca, R.id.tvGuidedPassos, R.id.btnGuidedVelocidade, R.id.progressGuidedLoading,
            R.id.btnGuidedVoz, R.id.btnGuidedPrev, R.id.btnGuidedPlayPause, R.id.btnGuidedNext, R.id.btnGuidedClose,
            R.id.barraSelecaoTexto, R.id.btnSelecaoTextoGerar, R.id.btnSelecaoTextoDestacar,
            R.id.btnSelecaoTextoPronuncia, R.id.btnSelecaoTextoDefinir, R.id.btnSelecaoTextoVarios,
        )
        ids.forEach { id ->
            assertTrue("falta o id ${a.resources.getResourceEntryName(id)}", a.findViewById<View>(id) != null)
        }
    }

    // ── Livro de teste (cache, sem Python) ────────────────────────────────────

    /** Parágrafos num capítulo só, com offsets seguidos (como o extrator faz). */
    private fun paragrafosSeguidos(textos: List<String>): List<Paragrafo> {
        var offset = 0
        return textos.map { texto ->
            Paragrafo(texto = texto, charOffset = offset, indiceCapitulo = 0).also { offset += texto.length + 2 }
        }
    }

    /** Dois capítulos: a primeira metade dos parágrafos no primeiro (0 a 4 nos 10 de sempre), o resto no segundo. */
    private fun livroDeTeste(textos: List<String> = PARAGRAFOS): TextoExtraido {
        val metade = textos.size / 2
        var offset = 0
        val paragrafos = textos.mapIndexed { indice, texto ->
            Paragrafo(texto = texto, charOffset = offset, indiceCapitulo = if (indice < metade) 0 else 1)
                .also { offset += texto.length + 2 }
        }
        return TextoExtraido(
            capitulos = listOf(
                Capitulo("Capítulo 1", 0, metade - 1),
                Capitulo("Capítulo 2", metade, textos.size - 1),
            ),
            paragrafos = paragrafos,
            totalChars = offset
        )
    }

    /**
     * Grava o arquivo e põe o texto nos dois caches (bruto e limpo, iguais), com as mesmas chaves que o app usa. Assim
     * ExtractTextUseCase e TextoNarravelDoLivro.limpar acham o texto e não chamam o Python.
     *
     * Cada teste grava o livro numa pasta própria (UUID no caminho). O caminho entra na chave do cache e na trava do
     * ExtractTextUseCase, que são estáticas: se dois testes usassem o mesmo caminho, um herdaria o estado do outro.
     */
    private fun gravarLivroNoCache(
        texto: TextoExtraido,
        textos: List<String> = PARAGRAFOS,
        removidas: Int = 0,
        textoLimpo: TextoExtraido = texto,
    ): File {
        // O arquivo precisa existir antes da chave: a chave leva tamanho e data de modificação.
        val f = File(app.filesDir, "fumaca/${UUID.randomUUID()}/$NOME.txt")
        f.parentFile?.mkdirs()
        f.writeText(textos.joinToString("\n\n"))
        val bruto = requireNotNull(CacheDeTextoDoLivro.chaveBruto(app, f.absolutePath)) { "Arquivo do teste ausente" }
        val limpo = CacheDeTextoDoLivro.chaveLimpo(
            bruto,
            "txt",
            Locale.getDefault().language,
            BlacklistStore(app).load()
        )
        chaveBrutaInicial = bruto
        chaveLimpaInicial = limpo
        tamanhoInicial = f.length()
        modificadoInicial = f.lastModified()
        CacheDeTextoDoLivro.gravar(app, bruto, texto)
        CacheDeTextoDoLivro.gravar(app, limpo, textoLimpo, removidas = removidas)
        assertEquals(texto, CacheDeTextoDoLivro.ler(app, bruto))
        return f
    }

    // ── Ajudantes ─────────────────────────────────────────────────────────────

    /**
     * Zera o singleton estático de `ViewModelProvider.AndroidViewModelFactory`. Ele guarda o Application do primeiro
     * uso e o devolve depois: o ReaderViewModel (só com construtor de Application) passa por essa fábrica, então o
     * 2º teste do sandbox extrairia com o cacheDir do 1º, já apagado. O campo acha-se pelo tipo, não pelo nome
     * (sInstance ou outro, conforme a versão do lifecycle).
     */
    private fun zerarFabricaDeViewModel() {
        val tipo = ViewModelProvider.AndroidViewModelFactory::class.java
        tipo.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == tipo }
            .forEach { campo ->
                campo.isAccessible = true
                campo.set(null, null)
            }
    }

    private fun lista(a: ReaderActivity): RecyclerView = a.findViewById(R.id.recyclerViewParagrafos)

    // A lista tipada: textoEmUso e selecoesAbertas só existem em RecyclerViewParagrafos (rb-54).
    private fun listaDoLeitor(a: ReaderActivity): RecyclerViewParagrafos = a.findViewById(R.id.recyclerViewParagrafos)

    /** A setinha da barra de cima no vertical (rb-66, passo 4). */
    private fun setinhaDo(a: ReaderActivity): ImageButton = a.findViewById(R.id.btnMostrarBarras)

    /** O livro de teste com o parágrafo 1 longo, para o vertical ter onde rolar (rb-66, passo 4). */
    private fun livroComParagrafoLongo(): File {
        val textos = PARAGRAFOS.toMutableList().apply { this[1] = PARAGRAFO_LONGO }
        return gravarLivroNoCache(livroDeTeste(textos), textos)
    }

    /** Espera a lista vertical medida (o 1º parágrafo com layout), antes de qualquer gesto. */
    private fun esperarVerticalMedido(scenario: ActivityScenario<ReaderActivity>) {
        esperarAte(scenario, "lista vertical com o primeiro parágrafo medido") { a ->
            tvEm(listaDoLeitor(a), 0)?.layout != null
        }
    }

    /**
     * Rola a lista com o dedo [dp] (positivo: o dedo desce, a lista sobe) pelo caminho da RecyclerView (rb-66,
     * passo 4). Eventos: DOWN no meio da lista (cai no TextView selecionável); um MOVE logo acima do slop, que é o
     * que liga o DRAGGING na
     * interceptação; um MOVE até o total, que chega ao onTouchEvent e rola; e um UP um segundo depois do último MOVE,
     * para não sobrar fling. Depois do slop, a lista anda [dp] dp. Devolve quantos pixels a lista andou, para o teste
     * conferir que ela andou de verdade.
     */
    private fun rolarComODedo(scenario: ActivityScenario<ReaderActivity>, dp: Int): Int {
        var andou = 0
        scenario.onActivity { a ->
            val rv = listaDoLeitor(a)
            val antes = rv.computeVerticalScrollOffset()
            val dy = dp * rv.resources.displayMetrics.density
            val sentido = if (dy >= 0) 1f else -1f
            val folga = sentido * (ViewConfiguration.get(rv.context).scaledTouchSlop + 1f)
            val x0 = rv.width / 2f
            val y0 = rv.height / 2f - (dy + folga) / 2
            val eventos = listOf(
                MotionEvent.obtain(1_000L, 1_000L, MotionEvent.ACTION_DOWN, x0, y0, 0),
                MotionEvent.obtain(1_000L, 1_100L, MotionEvent.ACTION_MOVE, x0, y0 + folga, 0),
                MotionEvent.obtain(1_000L, 1_200L, MotionEvent.ACTION_MOVE, x0, y0 + folga + dy, 0),
                MotionEvent.obtain(1_000L, 2_200L, MotionEvent.ACTION_UP, x0, y0 + folga + dy, 0),
            )
            eventos.forEach { rv.dispatchTouchEvent(it) }
            eventos.forEach { it.recycle() }
            andou = rv.computeVerticalScrollOffset() - antes
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        return andou
    }

    /** Espaço que a decoração põe depois do último parágrafo (rb-51). -1 se ele não está na tela. */
    private fun decoracaoDoUltimo(a: ReaderActivity): Int {
        val rv = lista(a)
        val ultimo = rv.findViewHolderForAdapterPosition(PARAGRAFOS.lastIndex)?.itemView ?: return -1
        return rv.layoutManager!!.getBottomDecorationHeight(ultimo)
    }

    /** O mesmo ViewModel da tela (o da Activity, pelo dono), para simular o menu e os toques. */
    private fun modeloDe(a: ReaderActivity): ReaderViewModel = ViewModelProvider(a)[ReaderViewModel::class.java]

    /**
     * Põe a janela do Leitor no modo de toque (rb-55). O Robolectric não entra nele sozinho, e o
     * InstrumentationRegistry não está no classpath da JVM: o pedido vai à ViewRootImpl por reflexão (a API é oculta).
     * Sem a API, não faz nada.
     */
    private fun entrarNoModoDeToque(a: ReaderActivity) = definirModoDeToque(a, toque = true)

    /** Liga ou desliga o modo de toque da janela (rb-57 sai dele, para o foco ir pelo D-pad). Por reflexão. */
    private fun definirModoDeToque(a: ReaderActivity, toque: Boolean) {
        runCatching {
            val raiz = View::class.java.getDeclaredMethod("getViewRootImpl")
                .apply { isAccessible = true }
                .invoke(a.window.decorView)
            raiz.javaClass.getDeclaredMethod("ensureTouchMode", Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }
                .invoke(raiz, toque)
        }
    }

    /**
     * Seleciona [pos] (0 a 5) com foco e rola a lista até ele sair da tela (rb-58): o trecho fica guardado, e a barra
     * segue acesa sem o menu do sistema.
     */
    private fun guardarTrechoDoParagrafo(scenario: ActivityScenario<ReaderActivity>, pos: Int) {
        // O UP do toque longo dispara a conferência (liberarDepois); aqui ela é disparada à mão.
        scenario.onActivity { a ->
            selecionarComFoco(lista(a), pos, 0, 5)
            listaDoLeitor(a).liberarDepois()
        }
        esperarAte(scenario, "barra sem menu com a seleção viva") { a -> barraDaSelecaoTextoVisivel(a) }
        scenario.onActivity { a -> rolarAteSair(lista(a), pos) }
        esperarAte(scenario, "trecho guardado com a barra acesa") { a ->
            barraDaSelecaoTextoVisivel(a) && listaDoLeitor(a).guardada.ativa
        }
    }

    /**
     * Ponto (x, y), em coordenadas da lista, do meio do caractere [offset] do parágrafo, na primeira linha (rb-60). O
     * TextView é o item da rolagem vertical, então o layout dele já vale nas coordenadas da lista.
     */
    private fun pontoNoCaractere(tv: TextView, offset: Int): Pair<Float, Float> {
        val layout = requireNotNull(tv.layout) { "Parágrafo sem layout" }
        val x = tv.left + tv.totalPaddingLeft +
            (layout.getPrimaryHorizontal(offset) + layout.getPrimaryHorizontal(offset + 1)) / 2f
        val y = tv.top + tv.totalPaddingTop + (layout.getLineTop(0) + layout.getLineBottom(0)) / 2f
        return x to y
    }

    /** Topo da primeira linha do parágrafo [tv] na tela, em px (rb-60b). */
    private fun linha0NaTela(tv: TextView): Int {
        val posicao = IntArray(2)
        tv.getLocationOnScreen(posicao)
        return posicao[1] + tv.totalPaddingTop - tv.scrollY
    }

    /**
     * Limite de cima da área útil da seleção, na tela: a base da barra mais 72 dp, a mesma margem da descida (rb-60b).
     * Os 72 dp são a soma dos dois espaços da BarraDaSelecaoDeTexto (menu flutuante e respiro).
     */
    private fun limiteDaAreaNaTela(a: ReaderActivity): Int {
        val barra = a.findViewById<View>(R.id.barraSelecaoTexto)
        val posicao = IntArray(2)
        barra.getLocationOnScreen(posicao)
        return posicao[1] + barra.height + a.dpToPx(72)
    }

    /**
     * Rola a lista para o parágrafo 1 com o topo do item [folgaDp] dp acima do limite da área útil (rb-60b). Positiva,
     * a primeira linha cai na área útil; negativa, fica sob a barra. Ajusta pelo topo do item, não pela linha.
     */
    private fun rolarParaParagrafoUmComFolga(a: ReaderActivity, folgaDp: Int) {
        val rv = listaDoLeitor(a)
        val posicaoLista = IntArray(2)
        rv.getLocationOnScreen(posicaoLista)
        val topoDoItemNaTela = limiteDaAreaNaTela(a) + (folgaDp * a.resources.displayMetrics.density).toInt()
        (rv.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(
            1,
            topoDoItemNaTela - posicaoLista[1] - rv.paddingTop,
        )
    }

    /**
     * Dá o foco a outro parágrafo inteiro na tela, que não seja o [pos] (rb-60b). É o pulo do foco que o rb-59 viu
     * no aparelho. No Robolectric, o foco some (fica nulo) quando o parágrafo com foco é reciclado, e o requestFocus
     * pode devolver false no modo de toque: o teste aceita o foco nulo (ver [conferirFocoNaLista]). Inteiro na tela,
     * o pedido de foco não rola a lista. Devolve a posição.
     */
    private fun focarOutroParagrafoInteiro(a: ReaderActivity, pos: Int): Int {
        val rv = lista(a)
        // Dentro da área com padding da lista: o RecyclerView rola para trazer o filho com foco que cai no padding.
        val outro = (0 until rv.childCount).map { rv.getChildAt(it) }
            .filter { it.top >= rv.paddingTop && it.bottom <= rv.height - rv.paddingBottom }
            .map { rv.getChildViewHolder(it).bindingAdapterPosition }
            .first { it != pos }
        requireNotNull(tvEm(rv, outro)) { "Parágrafo $outro sem TextView" }.requestFocus()
        return outro
    }

    /**
     * Pré-condição de [focarOutroParagrafoInteiro] (rb-60b): o foco está dentro da lista, ou em nenhum lugar (nulo,
     * depois de reciclar o parágrafo). Nulo não bloqueia a reabertura: a regra de produção (outroTextoEmUso) só
     * barra foco fora da lista. Foco num botão da barra ou da busca invalida o teste.
     */
    private fun conferirFocoNaLista(a: ReaderActivity) {
        val foco = a.currentFocus
        assertTrue(
            "Pré-condição: o foco deveria estar na lista ou em nenhum lugar (nulo), e está em $foco",
            foco == null || foco.estaDentroDe(lista(a)),
        )
    }

    /** Manda um toque (DOWN ou UP) em [ponto] à lista, em coordenadas da lista (rb-60). */
    private fun toqueNaLista(rv: RecyclerView, ponto: Pair<Float, Float>, acao: Int, downTime: Long, eventTime: Long) {
        val ev = MotionEvent.obtain(downTime, eventTime, acao, ponto.first, ponto.second, 0)
        rv.dispatchTouchEvent(ev)
        ev.recycle()
    }

    /** Rola a lista para baixo até o fim dela (ou até 50 passos). */
    private fun rolarAteOFim(rv: RecyclerView) {
        var vezes = 0
        while (rv.canScrollVertically(1) && vezes++ < 50) rv.scrollBy(0, 300)
    }

    /** Rola a lista para baixo até nenhum filho ligado mostrar a posição [pos] (o parágrafo saiu da tela). */
    private fun rolarAteSair(rv: RecyclerView, pos: Int) {
        var vezes = 0
        while (estaNaTela(rv, pos) && vezes++ < 50) rv.scrollBy(0, 300)
    }

    private fun estaNaTela(rv: RecyclerView, pos: Int): Boolean =
        (0 until rv.childCount).any { rv.getChildViewHolder(rv.getChildAt(it))?.bindingAdapterPosition == pos }

    /** Posições dos parágrafos inteiros na lista (topo e base dentro da área da lista), em ordem. */
    private fun paragrafosInteirosNaTela(rv: RecyclerView): List<Int> =
        (0 until rv.childCount).mapNotNull { i ->
            val filho = rv.getChildAt(i)
            val pos = rv.getChildViewHolder(filho)?.bindingAdapterPosition ?: return@mapNotNull null
            pos.takeIf { filho.top >= 0 && filho.bottom <= rv.height }
        }.sorted()

    /** Spans do trecho guardado (rb-58) no TextView. Texto que não é Spannable não tem nenhum. */
    private fun spansDoTrecho(tv: TextView): Array<SpanDoTrechoGuardado> {
        val texto = tv.text as? Spannable ?: return emptyArray()
        return texto.getSpans(0, texto.length, SpanDoTrechoGuardado::class.java)
    }

    /** Barra "N parágrafos selecionados" (rb-30), visível ou não. */
    private fun barraDeSelecaoVisivel(a: ReaderActivity): Boolean =
        a.findViewById<View>(R.id.layoutBarraSelecao).visibility == View.VISIBLE

    private fun textoDaBarra(a: ReaderActivity): String =
        a.findViewById<TextView>(R.id.tvSelecaoParagrafos).text.toString()

    private fun plural(a: ReaderActivity, quantos: Int): String =
        a.resources.getQuantityString(R.plurals.barra_selecao_paragrafos, quantos, quantos)

    /** Texto da barra de capítulo (vazio enquanto ela não tem rótulo). */
    private fun rotuloDaBarra(a: ReaderActivity): String =
        a.findViewById<TextView>(R.id.tvCapituloAtual).text.toString()

    /** Rótulo que a barra monta para o capítulo [numero] de 2 (a mesma conta de atualizarBarra). */
    private fun rotuloDoCapitulo(a: ReaderActivity, numero: Int, titulo: String): String =
        a.getString(R.string.capitulo_barra, numero, 2, NavegacaoCapitulos.tituloLimpo(titulo))

    /** A pílula da limpeza está na tela agora (visível, não só no XML). */
    private fun pilulaVisivel(a: ReaderActivity): Boolean =
        a.findViewById<View>(R.id.bannerTextoOtimizado).visibility == View.VISIBLE

    private fun primeiroVisivel(a: ReaderActivity): Int =
        (lista(a).layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()

    private fun escolherSegundoResultado(scenario: ActivityScenario<ReaderActivity>) {
        scenario.onActivity { a ->
            a.findViewById<View>(R.id.tvBuscaContador).performClick()
            val dialogo = requireNotNull(ShadowDialog.getLatestDialog() as? AlertDialog)
            val lista = dialogo.listView
            assertEquals(2, lista.count)
            val linha = lista.adapter.getView(1, null, lista)
            assertTrue(linha.findViewById<TextView>(R.id.tvResultadoCapitulo).text.contains("Capítulo 2"))
            val previa = linha.findViewById<TextView>(R.id.tvResultadoPrevia).text as android.text.Spanned
            val marca = previa.getSpans(0, previa.length, android.text.style.BackgroundColorSpan::class.java).single()
            val destacado = previa.toString().substring(previa.getSpanStart(marca), previa.getSpanEnd(marca))
            assertEquals("estrangeiro", destacado)
            lista.performItemClick(linha, 1, lista.adapter.getItemId(1))
            assertFalse(dialogo.isShowing)
        }
        esperarAte(scenario, "salto ao segundo resultado da lista") { a ->
            contadorEm(a) == a.getString(R.string.busca_contador, 2, 2) &&
                estaVisivel(a, INDICES_ESTRANGEIRO[1])
        }
    }

    /** Texto do contador da busca (vazio enquanto a barra não mostra nada). */
    private fun contadorEm(a: ReaderActivity): String =
        a.findViewById<TextView>(R.id.tvBuscaContador).text.toString()

    /** Se o parágrafo [pos] está entre os visíveis agora (a busca rola até o achado). */
    private fun estaVisivel(a: ReaderActivity, pos: Int): Boolean {
        val lm = lista(a).layoutManager as LinearLayoutManager
        return pos in lm.findFirstVisibleItemPosition()..lm.findLastVisibleItemPosition()
    }

    /** Texto do parágrafo, em que o item é o próprio TextView. */
    private fun textoEm(rv: RecyclerView, pos: Int): String? =
        (rv.findViewHolderForAdapterPosition(pos)?.itemView as? TextView)?.text?.toString()

    /** TextView do parágrafo na rolagem vertical (o item é o próprio TextView); nulo se ele não está na tela. */
    private fun tvEm(rv: RecyclerView, pos: Int): TextView? =
        rv.findViewHolderForAdapterPosition(pos)?.itemView as? TextView

    /** Base da primeira linha do parágrafo, medida a partir do topo da lista (rb-62). Sem layout, conta 0. */
    private fun pePrimeiraLinha(tv: TextView): Int = tv.top + tv.totalPaddingTop + (tv.layout?.getLineBottom(0) ?: 0)

    /** Base da linha do progresso [pct] dentro do parágrafo, medida a partir do topo da lista (rb-65). */
    private fun baseDaLinhaEm(tv: TextView, pct: Float): Int {
        val layout = checkNotNull(tv.layout) { "parágrafo sem layout" }
        val tamanho = tv.text.length
        val offset = (tamanho * pct).toInt().coerceIn(0, tamanho - 1)
        return tv.top + tv.totalPaddingTop + layout.getLineBottom(layout.getLineForOffset(offset))
    }

    /** StateFlow de estado do manager da guiada (rb-65): o teste emite o progresso como o polling faria. */
    @Suppress("UNCHECKED_CAST")
    private fun fluxoDoGuiada(): MutableStateFlow<GuidedState> {
        val campo = GuidedPlayerManager::class.java.getDeclaredField("_state")
        campo.isAccessible = true
        return campo.get(checkNotNull(GuidedPlaybackBridge.manager)) as MutableStateFlow<GuidedState>
    }

    /**
     * Põe [pct] como progresso do parágrafo 3 da guiada e deixa o tique do acompanhamento rodar (rb-65). Devolve o topo
     * do parágrafo na lista depois do tique.
     */
    private fun emitirProgresso(scenario: ActivityScenario<ReaderActivity>, pct: Float): Int {
        scenario.onActivity { _ ->
            val fluxo = fluxoDoGuiada()
            fluxo.value = fluxo.value.copy(progressPct = pct)
        }
        esperarAte(scenario, "tique do progresso $pct") { a -> !lista(a).isLayoutRequested }
        var topo = 0
        scenario.onActivity { a -> topo = checkNotNull(tvEm(lista(a), 2)) { "parágrafo 3 fora da lista" }.top }
        return topo
    }

    private fun intencaoSomenteLeitura(livro: File): Intent =
        Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)

    /** Manda um toque à lista sobre o item [pos]: [acao] (DOWN, UP ou CANCEL), com os tempos dados e o x + [dx]. */
    private fun evento(
        scenario: ActivityScenario<ReaderActivity>,
        pos: Int,
        acao: Int,
        downTime: Long,
        eventTime: Long,
        dx: Float = 0f,
    ) {
        scenario.onActivity { a -> despacharToque(lista(a), pos, acao, downTime, eventTime, dx) }
    }

    /**
     * Despacha só o evento na [rv] sobre o item [pos], sem abrir onActivity: quem chama já está dentro de um (o teste
     * que precisa de repintura e toque na mesma volta, rb-53). O x é o centro do item + [dx].
     */
    private fun despacharToque(
        rv: RecyclerView,
        pos: Int,
        acao: Int,
        downTime: Long,
        eventTime: Long,
        dx: Float = 0f,
    ) {
        val item = requireNotNull(rv.findViewHolderForAdapterPosition(pos)).itemView
        val x = item.left + item.width / 2f + dx
        val y = item.top + item.height / 2f
        val ev = MotionEvent.obtain(downTime, eventTime, acao, x, y, 0)
        rv.dispatchTouchEvent(ev)
        ev.recycle()
    }

    /** Fundo do parágrafo na rolagem vertical: com a barra de sincronia, é um LayerDrawable (pintarFundoParagrafo). */
    private fun fundoDoParagrafo(rv: RecyclerView, pos: Int): Drawable? =
        rv.findViewHolderForAdapterPosition(pos)?.itemView?.background

    /** Se o TextView aceita seleção agora (canSelectText, método oculto do SDK: por reflexão). */
    private fun podeSelecionar(tv: TextView): Boolean =
        TextView::class.java.getDeclaredMethod("canSelectText").apply { isAccessible = true }.invoke(tv) == true

    /** Barra própria das ações da seleção de texto (rb-38), visível ou não. */
    private fun barraDaSelecaoTextoVisivel(a: ReaderActivity): Boolean =
        a.findViewById<View>(R.id.barraSelecaoTexto).visibility == View.VISIBLE

    private fun botaoVisivel(a: ReaderActivity, id: Int): Boolean = a.findViewById<View>(id).visibility == View.VISIBLE

    /** Põe o foco no parágrafo [pos] e a seleção [ini, fim) nele, como o toque longo (rb-54). Devolve o TextView. */
    private fun selecionarComFoco(rv: RecyclerView, pos: Int, ini: Int, fim: Int): TextView {
        val tv = requireNotNull(tvEm(rv, pos))
        tv.requestFocus()
        Selection.setSelection(tv.text as Spannable, ini, fim)
        return tv
    }

    /** Abre o menu da seleção do [tv] com um ActionMode de mentira (rb-54): o callback dele é o que abre a barra. */
    private fun abrirModoFalso(a: ReaderActivity, tv: TextView): ModoFalso {
        val cb = tv.customSelectionActionModeCallback
        val menu = PopupMenu(a, tv).menu
        return ModoFalso(cb, menu).also { cb.onCreateActionMode(it, menu) }
    }

    /**
     * Espera a tela chegar à condição, deixando a main looper andar (a extração e o cache rodam em IO e voltam pela
     * looper). Falha logo se o Leitor mostrar erro, e ao estourar o tempo limite. [diagnostico], se houver, roda na
     * thread principal só ao estourar, e o texto dele vai na mensagem da falha.
     */
    private fun esperarAte(
        scenario: ActivityScenario<ReaderActivity>,
        descricao: String,
        diagnostico: ((ReaderActivity) -> String)? = null,
        condicao: (ReaderActivity) -> Boolean
    ) {
        val fim = System.nanoTime() + TEMPO_LIMITE_MS * 1_000_000L
        // Application da tela (o que a Activity recebeu), para o diagnóstico comparar com o do teste.
        var appDaTela: Application? = null
        while (System.nanoTime() < fim) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            var pronto = false
            scenario.onActivity { a ->
                appDaTela = a.application
                if (a.findViewById<View>(R.id.layoutReaderErro).visibility == View.VISIBLE) {
                    val erro = a.findViewById<TextView>(R.id.tvReaderErro).text
                    fail("Leitor mostrou erro: $erro. ${diagnosticoDoCache(appDaTela)}")
                }
                pronto = condicao(a)
            }
            if (pronto) return
            Thread.sleep(10)
        }
        var extra = ""
        if (diagnostico != null) scenario.onActivity { a -> extra = " " + diagnostico(a) }
        fail("Tempo esgotado: $descricao. ${diagnosticoDoCache(appDaTela)}$extra")
    }

    /**
     * Insumos da decisão de reabrir o trecho guardado sozinho (rb-60b), lidos na thread principal. Replica a conta de
     * SelecaoSemMenu.decidir com os mesmos símbolos internos: `outroTextoEmUso` e a área da lista são privados lá,
     * então estão copiados aqui (mesma regra). O limite da barra vem de limiteDaAreaNaTela (72 dp), como o teste mede.
     */
    private fun diagnosticoDaReabertura(a: ReaderActivity): String = runCatching {
        val rv = listaDoLeitor(a)
        val guardada = rv.guardada
        val foco = rv.rootView.findFocus()
        val focoComSelecao = (foco as? TextView)?.hasSelection() == true
        val focoFora = foco != null && !foco.estaDentroDe(rv)
        val outroTextoEmUso = rv.selecoesAbertas > 0 || focoComSelecao || focoFora
        val seguindo = (rv.layoutManager as? LeitorLayoutManager)?.seguindoLeitura?.invoke() == true
        val barraVisivel = barraDaSelecaoTextoVisivel(a)
        val limite = if (barraVisivel) limiteDaAreaNaTela(a) else null
        // rb-26b (passo 3): com a barra embaixo, o topo dela é o limite de baixo da área do trecho.
        val barraEmbaixo = barraVisivel && rv.paginacao?.ativa == true
        val topoEmbaixo = a.findViewById<View>(R.id.barraSelecaoTexto)
            ?.takeIf { barraEmbaixo }?.let { v -> IntArray(2).also { v.getLocationOnScreen(it) }[1] }
        val telaAtiva = a.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val partes = mutableListOf(
            "scrollState=${rv.scrollState}",
            "toqueEmAndamento=${rv.toqueEmAndamento}",
            "selecoesAbertas=${rv.selecoesAbertas}",
            "textoComSelecaoViva=${rv.textoComSelecaoViva != null}",
            "foco=${foco?.javaClass?.simpleName}(dentroDaLista=${foco?.estaDentroDe(rv)}, comSelecao=$focoComSelecao)",
            "outroTextoEmUso=$outroTextoEmUso",
            "guardada.ativa=${guardada.ativa} posicao=${guardada.posicao}" +
                " inicio=${guardada.inicio} fim=${guardada.fim}",
            "seguindoLeitura=$seguindo",
            "telaAtiva=$telaAtiva",
            "barraVisivel=$barraVisivel limiteDaBarra=$limite",
            "faixaParaReabrirSozinho=${rv.faixaParaReabrirSozinho(limite, topoEmbaixo, telaAtiva)}",
        )
        medidasDaReabertura(a)?.let { m ->
            partes += "trechoNaTela=${m.trecho.topo}..${m.trecho.fundo}"
            partes += "linhaDoFim=${m.linhaDoFim.topo}..${m.linhaDoFim.fundo}"
            partes += "areaUtil=${m.area.topo}..${m.area.fundo} " +
                "areaDaLista=${m.areaDaLista.topo}..${m.areaDaLista.fundo}"
            partes += "trechoInteiroNaTela=${m.trechoInteiroNaTela}"
        }
        partes.joinToString("; ", "[diagnóstico da reabertura] ", ".")
    }.getOrElse { "[diagnóstico da reabertura indisponível: $it]" }

    /** Medidas do trecho guardado na tela, como SelecaoSemMenu as calcula para reabrir sozinho (rb-60b). */
    private class MedidasDaReabertura(
        val trecho: LinhaNaTela,
        val linhaDoFim: LinhaNaTela,
        val area: LinhaNaTela,
        val areaDaLista: LinhaNaTela,
        val limiteDaBarra: Int?,
    ) {
        /** Mesma regra de SelecaoSemMenu.trechoInteiroNaTela na vertical (a largura não entra aqui). */
        val trechoInteiroNaTela: Boolean
            get() = trechoInteiroNaArea(trecho, area) && trechoInteiroNaArea(linhaDoFim, areaDaLista)
    }

    /** Nulo sem trecho guardado medível (sem tela ativa, sem layout ou sem trecho). */
    private fun medidasDaReabertura(a: ReaderActivity): MedidasDaReabertura? {
        val rv = listaDoLeitor(a)
        val guardada = rv.guardada
        val tv = tvEm(rv, guardada.posicao) ?: return null
        val layout = tv.layout ?: return null
        if (!guardada.ativa) return null
        val posTv = IntArray(2).also { tv.getLocationOnScreen(it) }
        val posLista = IntArray(2).also { rv.getLocationOnScreen(it) }
        val base = posTv[1] + tv.totalPaddingTop - tv.scrollY
        val linhaIni = layout.getLineForOffset(guardada.inicio)
        val linhaFim = layout.getLineForOffset(guardada.fim)
        val trecho = LinhaNaTela(base + layout.getLineTop(linhaIni), base + layout.getLineBottom(linhaFim))
        val linhaDoFim = LinhaNaTela(
            base + layout.getLineTop(linhaFim) - (if (linhaFim == 0) tv.extendedPaddingTop else 0),
            base + layout.getLineBottom(linhaFim) +
                (if (linhaFim == layout.lineCount - 1) tv.extendedPaddingBottom else 0),
        )
        val areaDaLista = LinhaNaTela(posLista[1] + rv.paddingTop, posLista[1] + rv.height - rv.paddingBottom)
        val fundoDoPai = (rv.parent as? View)?.let { p ->
            IntArray(2).also { p.getLocationOnScreen(it) }[1] + p.height
        } ?: Int.MAX_VALUE
        val guiada = a.findViewById<View>(R.id.layoutGuidedPlayer)?.takeIf { it.isShown }
            ?.let { IntArray(2).also { p -> it.getLocationOnScreen(p) }[1] }
        // O limite da barra é o da produção: base da barra mais 72 dp, só com a barra visível.
        val limite = if (barraDaSelecaoTextoVisivel(a)) limiteDaAreaNaTela(a) else null
        val area = areaUtilParaReabrir(areaDaLista, fundoDoPai, limite, guiada)
        return MedidasDaReabertura(trecho, linhaDoFim, area, areaDaLista, limite)
    }

    /**
     * Estado do cache e do arquivo agora, comparado com o que o @Before gravou, e os cacheDir dos dois Applications (o
     * do teste e o da tela). Vai na mensagem da falha. A contagem dos .json vem antes das leituras, porque a leitura
     * atualiza a data do cache e apaga um JSON ilegível. Nunca lança: a mensagem não pode esconder o motivo real.
     */
    private fun diagnosticoDoCache(appDaTela: Application?): String = runCatching {
        val jsons = File(app.cacheDir, "texto_livros").listFiles { f -> f.name.endsWith(".json") }?.size ?: -1
        val chaveAgora = CacheDeTextoDoLivro.chaveBruto(app, arquivo.absolutePath)
        val naTela = appDaTela?.let { CacheDeTextoDoLivro.ler(it, chaveBrutaInicial) != null }
        "[diagnóstico] chave bruta do @Before=$chaveBrutaInicial; " +
            "chave bruta agora=$chaveAgora; " +
            "cache bruto agora=${CacheDeTextoDoLivro.ler(app, chaveAgora) != null}; " +
            "cache limpo do @Before=${CacheDeTextoDoLivro.ler(app, chaveLimpaInicial) != null}; " +
            "arquivo existe=${arquivo.exists()}, tamanho=${arquivo.length()} (@Before: $tamanhoInicial), " +
            "modificado=${arquivo.lastModified()} (@Before: $modificadoInicial); " +
            "jsons em texto_livros=$jsons; " +
            "cacheDir do teste=${app.cacheDir}; " +
            "cacheDir da tela=${appDaTela?.cacheDir}; " +
            "cache bruto do @Before na tela=$naTela"
    }.getOrElse { "diagnóstico indisponível: $it" }

    /**
     * ActionMode de mentira: o Robolectric não monta o da seleção nativa. Só o que o menu da seleção usa (rb-38);
     * finish() avisa o callback, como o sistema faz ao fechar a seleção.
     */
    private class ModoFalso(private val cb: ActionMode.Callback, private val menu: Menu) : ActionMode() {
        override fun setTitle(title: CharSequence?) {}
        override fun setTitle(resId: Int) {}
        override fun setSubtitle(subtitle: CharSequence?) {}
        override fun setSubtitle(resId: Int) {}
        override fun invalidate() {}
        override fun finish() = cb.onDestroyActionMode(this)
        override fun getMenu(): Menu = menu
        override fun getTitle(): CharSequence? = null
        override fun getSubtitle(): CharSequence? = null
        override fun getCustomView(): View? = null
        override fun setCustomView(view: View?) {}
        override fun getMenuInflater(): MenuInflater = throw UnsupportedOperationException("sem inflater no teste")
    }
}
