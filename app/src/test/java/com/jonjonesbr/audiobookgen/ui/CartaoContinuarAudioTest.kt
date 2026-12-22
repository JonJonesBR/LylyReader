package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import android.widget.EditText
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.LinkedBookStore
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import com.jonjonesbr.audiobookgen.domain.PlayerState
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.PlaybackProgressStore
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import com.jonjonesbr.audiobookgen.util.PythonInicio
import java.io.File
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Cartão "Continuar" com audiobook pronto: troca de livro e áudio que terminou com o player ainda nele. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class CartaoContinuarAudioTest {

    private companion object {
        const val TEMPO_LIMITE_MS = 10_000L
        const val PASSO_MS = 50L
        const val PAUSA_MS = 15L
        const val NS_POR_MS = 1_000_000L
        const val DEZ_MIN = 600_000
        const val TRINTA_MIN = 1_800_000
        const val SETENTA_MIN = 4_200_000
        const val PARAGRAFOS = 10
    }

    private lateinit var app: Application
    private lateinit var iniciarPythonOriginal: (android.content.Context) -> Unit

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        iniciarPythonOriginal = PythonInicio.iniciar
        PythonInicio.iniciar = { throw IllegalStateException("Sem Python na JVM (cartão Continuar)") }
        shadowOf(app).declareComponentUnbindable(ComponentName(app, AudioPlayerService::class.java))
        val prefs = AppPrefs(app)
        prefs.onboardingDone = true
        prefs.voiceDownloadOnboardingDone = true
        prefs.ultimaChecagemAtualizacaoMs = System.currentTimeMillis()
        PlayerStateHolder.update(PlayerState())
    }

    @After
    fun tearDown() {
        PlayerStateHolder.update(PlayerState())
        PythonInicio.iniciar = iniciarPythonOriginal
    }

    @Test
    fun trocaDeLivroEAudioConcluidoMantemOCartaoCerto() {
        val a = criarLivro("a", abertoEm = 2_000L, ouvidoMs = DEZ_MIN)
        val b = criarLivro("b", abertoEm = 1_000L, ouvidoMs = TRINTA_MIN)

        ActivityScenario.launch(MeusLivrosActivity::class.java).use { scenario ->
            val umaHora = app.getString(R.string.bib_audio_restante_h, 1L)
            esperarCartao(scenario, "detalhes de A") { it.livro.id == a.id && it.detalhes == umaHora }

            marcarAberto(b, 3_000L)
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            val quarentaMin = app.getString(R.string.bib_audio_restante_min, 40L)
            esperarCartao(scenario, "detalhes de B") { it.livro.id == b.id && it.detalhes == quarentaMin }

            // O que o serviço faz ao terminar: salva a duração inteira e publica a posição zero, parado.
            val mp3 = mp3De(b).absolutePath
            PlaybackProgressStore.save(app, mp3, SETENTA_MIN, SETENTA_MIN)
            PlayerStateHolder.update(PlayerState(caminho = mp3, duration = SETENTA_MIN, currentPosition = 0))
            val concluido = app.getString(R.string.bib_audio_concluido)
            val terminado = { c: ItemBiblioteca.Continuar ->
                c.livro.id == b.id && c.detalhes == concluido && c.progresso == 1f
            }
            esperarCartao(scenario, "áudio concluído", terminado)

            // Refaz a lista sem recarregar: o fim do áudio não conta como fim da leitura.
            scenario.onActivity { it.findViewById<EditText>(R.id.etBuscaBib).setText("zzz") }
            esperarSemCartao(scenario)
            scenario.onActivity { it.findViewById<EditText>(R.id.etBuscaBib).setText("") }
            esperarCartao(scenario, "cartão de B depois de refazer a lista", terminado)
            scenario.onActivity { assertEquals(b.id, cartaoDe(it)?.livro?.id) }
        }
    }

    private fun criarLivro(nome: String, abertoEm: Long, ouvidoMs: Int): LivroBiblioteca {
        val origem = File(app.cacheDir, "cartao_$nome.txt").apply { writeText("Texto do livro $nome.") }
        val livro = runBlocking {
            BibliotecaStore.importarArquivo(app, origem, origem.name, OrigemLivro.ARQUIVO, null)
        }
        val caminho = BibliotecaStore.arquivoDo(app, livro).absolutePath
        AppPrefs(app).salvarPosicaoLeitura(caminho, 2, PARAGRAFOS)
        val mp3 = mp3De(livro).apply { writeText("audio") }
        LinkedBookStore.vincular(app, caminho, mp3.absolutePath)
        PlaybackProgressStore.save(app, mp3.absolutePath, ouvidoMs, SETENTA_MIN)
        marcarAberto(livro, abertoEm)
        return livro
    }

    private fun mp3De(livro: LivroBiblioteca) = File(app.filesDir, "${livro.id}.mp3")

    /** Grava o instante direto no `livro.json`, para a ordem não depender do relógio. */
    private fun marcarAberto(livro: LivroBiblioteca, instante: Long) {
        val pasta = BibliotecaStore.arquivoDo(app, livro).parentFile
        File(pasta, "livro.json").writeText(livro.copy(abertoEm = instante).toJson())
    }

    private fun cartaoDe(activity: MeusLivrosActivity): ItemBiblioteca.Continuar? {
        val adapter = activity.findViewById<RecyclerView>(R.id.recyclerBib).adapter as BibliotecaAdapter
        return adapter.currentList.filterIsInstance<ItemBiblioteca.Continuar>().firstOrNull()
    }

    private fun esperarSemCartao(scenario: ActivityScenario<MeusLivrosActivity>) {
        val fim = System.nanoTime() + TEMPO_LIMITE_MS * NS_POR_MS
        var presente = true
        while (presente && System.nanoTime() < fim) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PASSO_MS))
            scenario.onActivity { presente = cartaoDe(it) != null }
            Thread.sleep(PAUSA_MS)
        }
        if (presente) fail("Cartão não saiu da lista filtrada")
    }

    private fun esperarCartao(
        scenario: ActivityScenario<MeusLivrosActivity>,
        descricao: String,
        condicao: (ItemBiblioteca.Continuar) -> Boolean
    ) {
        val fim = System.nanoTime() + TEMPO_LIMITE_MS * NS_POR_MS
        var ultimo: ItemBiblioteca.Continuar? = null
        while (System.nanoTime() < fim) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PASSO_MS))
            scenario.onActivity { ultimo = cartaoDe(it) }
            if (ultimo?.let(condicao) == true) return
            Thread.sleep(PAUSA_MS) // a carga e a comparação da lista correm em outras threads
        }
        fail("Cartão não chegou a: $descricao. Último: $ultimo")
    }
}
