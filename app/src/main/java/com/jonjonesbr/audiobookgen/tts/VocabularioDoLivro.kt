package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.chaquo.python.Python
import com.jonjonesbr.audiobookgen.util.LanguageDetector
import com.jonjonesbr.audiobookgen.util.PythonInicio
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Registra no normalizador (text_normalizer.py) as palavras que o livro escreve em minúsculas:
 * com elas, "CASA" num título é lida como palavra e "OAB" continua soletrada como sigla.
 * O registro roda em segundo plano; [aguardar] segura a síntese até ele terminar (com limite),
 * para o primeiro título do livro já sair certo.
 */
object VocabularioDoLivro {
    private const val TAG = "VocabularioDoLivro"
    private const val ESPERA_MAXIMA_MS = 3_000L
    // Fronteira best-effort com o Python/Log: erros assíncronos nunca devem escapar para o
    // UncaughtExceptionHandler (ex.: Log.w não mockado em testes JUnit sem Robolectric).
    private val escopo = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )
    @Volatile private var registro: Job? = null

    /**
     * Idioma do livro aberto ("pt", "en" ou "es"), ou null quando o texto não deixa claro. Vale já no registro,
     * antes de [aguardar] terminar. Um livro sem idioma detectado zera o anterior (não herda o idioma dele).
     */
    @Volatile var idioma: String? = null
        private set

    @Suppress("TooGenericExceptionCaught") // fronteira com o Python (Chaquopy): qualquer erro só vai ao log
    fun registrar(context: Context, chave: String, texto: String) {
        val app = context.applicationContext
        val idiomaDoLivro = LanguageDetector.idiomaDoLivro(texto)?.take(2)
        idioma = idiomaDoLivro
        registro = escopo.launch {
            try {
                PythonInicio.garantir(app)
                val normalizador = Python.getInstance().getModule("text_normalizer")
                normalizador.callAttr("definir_idioma_do_livro", idiomaDoLivro)
                normalizador.callAttr("registrar_vocabulario", chave, texto)
            } catch (erro: Exception) {
                runCatching { Log.w(TAG, "Vocabulário do livro não registrado", erro) }
            }
        }
    }

    suspend fun aguardar() {
        val job = registro ?: return
        if (job.isActive) withTimeoutOrNull(ESPERA_MAXIMA_MS) { job.join() }
    }
}
