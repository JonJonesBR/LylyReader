package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BlacklistStore
import com.jonjonesbr.audiobookgen.data.CacheDeTextoDoLivro
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PerfilAudioLivro
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.service.GuidedPlayerManager
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.PythonInicio
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Troca entre livros na leitura guiada: cada livro guarda a sua voz, a sua velocidade, os ajustes "Só neste livro"
 * e a sua posição. Os cenários abrem e fecham a [ReaderActivity] como ao trocar de livro; as preferências globais
 * não podem mudar com isso. Sem Python na JVM: a síntese vira uma voz que espera.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class TrocaEntreLivrosNoLeitorTest {

    private companion object {
        const val TEMPO_LIMITE_MS = 10_000L
        const val PAUSA_OCIOSA_MS = 300L
        const val TOLERANCIA_VELOCIDADE = 1e-4f
        const val TOTAL_A = 12
        const val TOTAL_B = 3
        const val POSICAO_A = 6
        const val POSICAO_B = 1
        const val MOTOR = "onnx"
        const val VOZ_GLOBAL = "supertonic-v3"
        const val VOZ_A = "supertonic-m1"
        const val VOZ_B = "supertonic-v1"
        const val VELOCIDADE_A = 1.25f
        const val VELOCIDADE_B = 0.8f
        const val TOM_GLOBAL = 1
        const val AGUDOS_GLOBAL = 2
        const val FALAS_GLOBAL = 1
        const val RITMO_GLOBAL = 95
        const val TOM_A = 3
        const val TOM_B = -2

        val TEXTOS_A: List<String> = (0 until TOTAL_A).map {
            "Sentinela A%02d do livro A, texto de teste.".format(it)
        }
        val TEXTOS_B: List<String> = (0 until TOTAL_B).map {
            "Sentinela B%02d do livro B, texto de teste.".format(it)
        }
    }

    /** Preferências globais que a troca de livro não pode alterar. */
    private data class Globais(
        val voz: String?,
        val motor: String,
        val tomVoz: Int,
        val agudos: Int,
        val tomFalas: Int,
        val ritmo: Int,
    )

    private lateinit var app: Application
    private lateinit var iniciarPythonOriginal: (Context) -> Unit
    private var handlerOriginal: Thread.UncaughtExceptionHandler? = null
    private val falhas = CopyOnWriteArrayList<Throwable>()

    @Before
    fun setUp() {
        // Antes de qualquer Activity: a fábrica de ViewModels guarda o Application do teste anterior.
        zerarFabricaDeViewModel()
        app = ApplicationProvider.getApplicationContext()
        iniciarPythonOriginal = PythonInicio.iniciar
        PythonInicio.iniciar = { throw IllegalStateException("Sem Python na JVM (troca entre livros)") }
        shadowOf(app).declareComponentUnbindable(ComponentName(app, AudioPlayerService::class.java))
        handlerOriginal = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> falhas.add(e) }
        TtsSynthesizer.substitutoParaTestes = { vozQueEspera() }
        AppPrefs(app).apply {
            readerBarraDeCima = "SEMPRE"
            readerBarraDeBaixo = "SEMPRE"
            vozSelecionada = VOZ_GLOBAL
            motorTts = MOTOR
            tomVozMeiosTons = TOM_GLOBAL
            suavizarAgudosDb = AGUDOS_GLOBAL
            tomNasFalasMeiosTons = FALAS_GLOBAL
            ritmo = RITMO_GLOBAL
        }
    }

    @After
    fun tearDown() {
        PythonInicio.iniciar = iniciarPythonOriginal
        Thread.setDefaultUncaughtExceptionHandler(handlerOriginal)
        // A costura e a ponte da guiada são estáticas: não podem vazar para o próximo teste.
        TtsSynthesizer.substitutoParaTestes = null
        GuidedPlaybackBridge.manager?.let { it.release(); GuidedPlaybackBridge.deactivate(it) }
        zerarFabricaDeViewModel()
    }

    @Test
    fun cadaLivroVoltaComASuaVozVelocidadeEPosicao() {
        val a = gravarLivro("livro_a", TEXTOS_A)
        val b = gravarLivro("livro_b", TEXTOS_B)
        val globaisAntes = globais()

        ouvirEFechar(a, POSICAO_A) { manager ->
            manager.registrarVozEscolhida(VOZ_A, MOTOR)
            manager.setSpeedMultiplier(VELOCIDADE_A)
            manager.definirPerfilDeAudio(PerfilAudioLivro(tomMeiosTons = TOM_A))
        }
        ouvirEFechar(b, POSICAO_B) { manager ->
            manager.registrarVozEscolhida(VOZ_B, MOTOR)
            manager.setSpeedMultiplier(VELOCIDADE_B)
            manager.definirPerfilDeAudio(PerfilAudioLivro(tomMeiosTons = TOM_B))
        }
        assertEquals(POSICAO_A, AppPrefs(app).posicaoLeitura(a.absolutePath, -1))
        assertEquals(POSICAO_B, AppPrefs(app).posicaoLeitura(b.absolutePath, -1))

        // Reabrir A sem a guiada: nenhum player ativo, e o parágrafo salvo aparece na lista com o texto dele.
        ActivityScenario.launch<ReaderActivity>(intencaoSemGuiada(a)).use { scenario ->
            esperarParagrafoVisivel(scenario, POSICAO_A, "Sentinela A06")
        }
        assertNull("Nenhum player deve estar ativo ao abrir sem a guiada", GuidedPlaybackBridge.manager)

        // Reabrir A pela guiada: começa em A06, com a voz, a velocidade e o perfil de áudio dele.
        ouvirDeNovo(a, POSICAO_A) { manager ->
            assertEquals(VOZ_A to MOTOR, manager.vozEMotorDoLivro())
            assertEquals(VELOCIDADE_A, manager.playbackSpeedMultiplier, TOLERANCIA_VELOCIDADE)
            assertEquals(PerfilAudioLivro(tomMeiosTons = TOM_A), manager.ajustesDeAudio())
            assertEquals(a.absolutePath, manager.caminhoArquivo)
        }
        assertEquals(globaisAntes, globais())

        // B continua com a voz, a velocidade, o perfil e a posição dele.
        ouvirDeNovo(b, POSICAO_B) { manager ->
            assertEquals(VOZ_B to MOTOR, manager.vozEMotorDoLivro())
            assertEquals(VELOCIDADE_B, manager.playbackSpeedMultiplier, TOLERANCIA_VELOCIDADE)
            assertEquals(PerfilAudioLivro(tomMeiosTons = TOM_B), manager.ajustesDeAudio())
            assertEquals(b.absolutePath, manager.caminhoArquivo)
        }
        assertEquals(globaisAntes, globais())
        assertNull(GuidedPlaybackBridge.manager)
        verificarSemFalhas()
    }

    /** Abre o livro pela guiada no [pedido], deixa [configurar] gravar os ajustes e encerra a leitura antes de sair. */
    private fun ouvirEFechar(livro: File, pedido: Int, configurar: (GuidedPlayerManager) -> Unit) {
        ActivityScenario.launch<ReaderActivity>(intencaoGuiada(livro, pedido)).use { scenario ->
            esperarIndice(scenario, pedido)
            scenario.onActivity { configurar(managerAtivo()) }
            encerrarLeitura(scenario)
        }
    }

    /** Reabre o livro pela guiada sem pedido de início: a leitura tem de começar em [esperado] (o salvo). */
    private fun ouvirDeNovo(livro: File, esperado: Int, conferir: (GuidedPlayerManager) -> Unit) {
        val intent = Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, true)
        ActivityScenario.launch<ReaderActivity>(intent).use { scenario ->
            esperarIndice(scenario, esperado)
            scenario.onActivity { conferir(managerAtivo()) }
            encerrarLeitura(scenario)
        }
    }

    /** Para a leitura e deixa a main looper processar o encerramento (a Activity grava o parágrafo ao sair). */
    private fun encerrarLeitura(scenario: ActivityScenario<ReaderActivity>) {
        scenario.onActivity { managerAtivo().stop() }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PAUSA_OCIOSA_MS))
    }

    private fun managerAtivo(): GuidedPlayerManager =
        checkNotNull(GuidedPlaybackBridge.manager) { "Sem leitura guiada ativa" }

    private fun intencaoGuiada(livro: File, pedido: Int): Intent =
        Intent(app, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)
            .putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, true)
            .putExtra(EXTRA_INICIO_EXPLICITO, pedido)

    private fun intencaoSemGuiada(livro: File): Intent =
        Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.EXTRA_CAMINHO, livro.absolutePath)

    private fun globais(): Globais = AppPrefs(app).let {
        Globais(
            it.vozSelecionada, it.motorTts, it.tomVozMeiosTons, it.suavizarAgudosDb, it.tomNasFalasMeiosTons, it.ritmo,
        )
    }

    /** Voz que nunca termina: a guiada fica parada no parágrafo narrado, sem avançar. */
    private fun vozQueEspera(): TtsSynthesizer = object : TtsSynthesizer {
        override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
            awaitCancellation()
        }
    }

    private fun verificarSemFalhas() {
        assertTrue("Exceções não tratadas: $falhas", falhas.isEmpty())
    }

    private fun esperarIndice(scenario: ActivityScenario<ReaderActivity>, indice: Int) {
        esperarAte(scenario, "guiada no parágrafo $indice") { _ ->
            GuidedPlaybackBridge.manager?.state?.value?.index == indice
        }
    }

    private fun esperarParagrafoVisivel(scenario: ActivityScenario<ReaderActivity>, indice: Int, sentinela: String) {
        esperarAte(scenario, "parágrafo $indice visível na lista") { a ->
            val lista = a.findViewById<RecyclerView>(R.id.recyclerViewParagrafos)
            lista.findViewHolderForAdapterPosition(indice)?.itemView?.let { contemTexto(it, sentinela) } == true
        }
    }

    private fun contemTexto(view: View, trecho: String): Boolean = when (view) {
        is TextView -> view.text.toString().contains(trecho)
        is ViewGroup -> (0 until view.childCount).any { contemTexto(view.getChildAt(it), trecho) }
        else -> false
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

    /** Grava um livro de um capítulo no cache de texto (sem Python), com as mesmas chaves que o app usa. */
    private fun gravarLivro(nome: String, textos: List<String>): File {
        // Pasta própria por teste: as chaves de cache e as travas são estáticas.
        val f = File(app.filesDir, "troca_livros/${UUID.randomUUID()}/$nome.txt")
        f.parentFile?.mkdirs()
        f.writeText(textos.joinToString("\n\n"))
        val bruto = requireNotNull(CacheDeTextoDoLivro.chaveBruto(app, f.absolutePath)) { "Arquivo do teste ausente" }
        val limpo = CacheDeTextoDoLivro.chaveLimpo(
            bruto,
            "txt",
            Locale.getDefault().language,
            BlacklistStore(app).load(),
        )
        val texto = textoDe(textos)
        CacheDeTextoDoLivro.gravar(app, bruto, texto)
        CacheDeTextoDoLivro.gravar(app, limpo, texto, removidas = 0)
        assertEquals(texto, CacheDeTextoDoLivro.ler(app, bruto))
        return f
    }

    private fun textoDe(textos: List<String>): TextoExtraido {
        var offset = 0
        val paragrafos = textos.map { texto ->
            Paragrafo(texto = texto, charOffset = offset, indiceCapitulo = 0).also { offset += texto.length + 2 }
        }
        return TextoExtraido(
            capitulos = listOf(Capitulo("Capítulo 1", 0, textos.size - 1)),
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
