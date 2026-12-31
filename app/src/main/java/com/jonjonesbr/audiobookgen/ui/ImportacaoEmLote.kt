package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.DocumentRepository
import com.jonjonesbr.audiobookgen.domain.FalhaDeImportacaoEmLote
import com.jonjonesbr.audiobookgen.domain.resumirFalhasDeImportacao
import com.jonjonesbr.audiobookgen.util.mensagemDeErro
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Quantos livros entraram e quais falharam (nome e motivo já no idioma do app). */
internal data class ResultadoDaImportacaoEmLote(val adicionados: Int, val falhas: List<FalhaDeImportacaoEmLote>)

/**
 * Copia cada par (uri, nome conhecido ou null → pergunta ao provedor) para a biblioteca, em 2º plano.
 * Uma falha não interrompe as outras: fica guardada com o nome do arquivo e o motivo.
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun importarEmLote(context: Context, itens: List<Pair<Uri, String?>>): ResultadoDaImportacaoEmLote =
    withContext(Dispatchers.IO) {
        var ok = 0
        val falhas = mutableListOf<FalhaDeImportacaoEmLote>()
        for ((uri, nomeConhecido) in itens) {
            // Sem o nome extraído (erro na leitura), o último segmento do uri identifica o arquivo
            var nomeArquivo = nomeConhecido ?: uri.lastPathSegment.orEmpty()
            try {
                val nome = nomeConhecido ?: DocumentRepository(context).extrairMetadadosArquivo(uri).nome
                nomeArquivo = nome
                BibliotecaStore.importarDeUri(context.applicationContext, uri, nome)
                ok++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ImportacaoEmLote", "Falha ao importar arquivo em lote", e)
                falhas += FalhaDeImportacaoEmLote(nomeArquivo, context.getString(mensagemDeErro(e)))
            }
        }
        ResultadoDaImportacaoEmLote(ok, falhas)
    }

/** Sem falhas, o aviso curto de sempre; com falhas, um diálogo com o resumo e "nome — motivo" (até 10, depois "+N"). */
internal fun AppCompatActivity.avisarResultadoDaImportacao(resultado: ResultadoDaImportacaoEmLote) {
    val adicionados = getString(R.string.bib_importados, resultado.adicionados)
    if (resultado.falhas.isEmpty()) {
        Toast.makeText(this, adicionados, Toast.LENGTH_LONG).show()
        return
    }
    val resumo = resumirFalhasDeImportacao(resultado.falhas)
    val mais = if (resumo.restantes > 0) "\n" + getString(R.string.bib_importacao_mais, resumo.restantes) else ""
    val mensagem = adicionados + "\n" + getString(R.string.bib_importados_falha, resultado.falhas.size) + "\n\n" +
        resumo.linhas.joinToString("\n") + mais
    mostrarDialogo(
        AlertDialog.Builder(this)
            .setTitle(R.string.bib_importacao_falhas_titulo)
            .setMessage(mensagem)
            .setPositiveButton(android.R.string.ok, null)
    )
}
