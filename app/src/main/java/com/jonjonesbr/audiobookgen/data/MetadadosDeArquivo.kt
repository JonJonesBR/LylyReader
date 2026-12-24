package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.chaquo.python.Python
import com.jonjonesbr.audiobookgen.domain.escolherTituloDoArquivo
import com.jonjonesbr.audiobookgen.domain.lerMetadadosEpub
import com.jonjonesbr.audiobookgen.domain.nomeExibicaoDoArquivo
import com.jonjonesbr.audiobookgen.util.PythonInicio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/** Título, autor e capa lidos do arquivo na importação. Qualquer campo pode faltar. */
data class DadosDoArquivo(val titulo: String?, val autor: String?, val capa: ByteArray?)

/**
 * Lê título, autor e capa de PDF, MOBI, AZW3, FB2 e DOCX (o EPUB tem o próprio leitor, em [doEpub]). Nunca lança
 * e nunca passa de [LIMITE_MS]: sem resposta a tempo, o livro entra sem metadados. Python e PdfRenderer não podem ser
 * interrompidos no meio, então o trabalho segue em segundo plano e só a importação deixa de esperar por ele.
 */
object MetadadosDeArquivo {
    private const val LIMITE_MS = 10_000L
    private const val LARGURA_CAPA = 600
    private const val ALTURA_MAXIMA_CAPA = 1200
    private const val QUALIDADE_JPEG = 85
    private val FORMATOS = setOf("pdf", "mobi", "azw3", "fb2", "docx")
    private val VAZIO = DadosDoArquivo(null, null, null)
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Troca para teste (na JVM não há Python). Devolve o JSON de `metadados_livro.metadados_json`. */
    @Volatile
    internal var lerPython: (Context, File, String) -> String? = { ctx, arquivo, formato ->
        PythonInicio.garantir(ctx)
        Python.getInstance().getModule("metadados_livro")
            .callAttr("metadados_json", arquivo.absolutePath, formato).toString()
    }

    /** Metadados do EPUB, lidos pelo leitor próprio do app (não passa pelo Python). */
    fun doEpub(arquivo: File): DadosDoArquivo {
        val epub = lerMetadadosEpub(arquivo)
        return DadosDoArquivo(epub.titulo, epub.autor, epub.capa)
    }

    /**
     * Título gravado na biblioteca. EPUB dá preferência ao título do próprio arquivo; os demais, ao
     * escolhido pela pessoa ou ao do catálogo (o do arquivo só entra quando estes faltam).
     */
    fun tituloDoLivro(formato: String, meta: DadosDoArquivo, tituloPreferido: String?, nome: String): String =
        if (formato == "epub") {
            meta.titulo ?: tituloPreferido?.ifBlank { null } ?: nomeExibicaoDoArquivo(nome)
        } else {
            escolherTituloDoArquivo(meta.titulo, tituloPreferido, nomeExibicaoDoArquivo(nome))
        }

    /** Mesma regra do título: fora do EPUB, o do catálogo vence (o do arquivo às vezes é o usuário do computador). */
    fun autorDoLivro(formato: String, meta: DadosDoArquivo, autorPreferido: String?): String? {
        val preferido = autorPreferido?.ifBlank { null }
        return if (formato == "epub") meta.autor ?: preferido else preferido ?: meta.autor
    }

    /** Formatos fora de [FORMATOS] devolvem vazio sem trabalho nenhum. */
    suspend fun ler(ctx: Context, arquivo: File, formato: String): DadosDoArquivo {
        if (formato !in FORMATOS) return VAZIO
        val trabalho = escopo.async { lerSincrono(ctx, arquivo, formato) }
        return try {
            withTimeoutOrNull(LIMITE_MS) { trabalho.await() } ?: VAZIO
        } finally {
            trabalho.cancel()
        }
    }

    private fun lerSincrono(ctx: Context, arquivo: File, formato: String): DadosDoArquivo {
        val dados = try {
            interpretar(lerPython(ctx, arquivo, formato))
        } catch (_: Exception) {
            VAZIO
        }
        // A capa de PDF sai do PdfRenderer (o Python não renderiza); os outros já vêm do Python.
        return if (formato == "pdf") dados.copy(capa = dados.capa ?: capaDaPrimeiraPagina(arquivo)) else dados
    }

    /** Lê o JSON do Python. A capa vem como caminho de arquivo temporário: lê os bytes e apaga o arquivo. */
    internal fun interpretar(json: String?): DadosDoArquivo {
        if (json.isNullOrBlank()) return VAZIO
        val objeto = JSONObject(json)
        val capa = texto(objeto, "capa")?.let { lerEApagar(File(it)) }
        return DadosDoArquivo(texto(objeto, "titulo"), texto(objeto, "autor"), capa)
    }

    private fun texto(objeto: JSONObject, chave: String): String? =
        if (objeto.isNull(chave)) null else objeto.optString(chave).ifBlank { null }

    private fun lerEApagar(arquivo: File): ByteArray? = try {
        arquivo.readBytes()
    } catch (_: Exception) {
        null
    } finally {
        arquivo.delete()
    }

    /** Página 1 em JPEG, 600 px de largura, fundo branco. Senha, arquivo ruim ou falta de memória: sem capa. */
    private fun capaDaPrimeiraPagina(arquivo: File): ByteArray? = try {
        ParcelFileDescriptor.open(arquivo, ParcelFileDescriptor.MODE_READ_ONLY).use { descritor ->
            PdfRenderer(descritor).use { desenharPagina(it) }
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: LinkageError) {
        null // aparelho sem o desenho de PDF do sistema
    }

    private fun desenharPagina(renderizador: PdfRenderer): ByteArray? {
        if (renderizador.pageCount == 0) return null
        val pagina = renderizador.openPage(0)
        try {
            // Página muito comprida (um rolo, por exemplo) não pode virar um bitmap gigante
            val altura = (LARGURA_CAPA * pagina.height / pagina.width).coerceIn(1, ALTURA_MAXIMA_CAPA)
            val bitmap = Bitmap.createBitmap(LARGURA_CAPA, altura, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                pagina.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return ByteArrayOutputStream().use { saida ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, QUALIDADE_JPEG, saida)
                    saida.toByteArray()
                }
            } finally {
                bitmap.recycle()
            }
        } finally {
            pagina.close()
        }
    }
}
