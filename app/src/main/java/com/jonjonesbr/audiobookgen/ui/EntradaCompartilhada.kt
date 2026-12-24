package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.DocumentRepository
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.MotivoFalhaImportacao
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import com.jonjonesbr.audiobookgen.domain.TextoCompartilhado
import com.jonjonesbr.audiobookgen.domain.ehFormatoSuportado
import com.jonjonesbr.audiobookgen.domain.interpretarCompartilhado
import com.jonjonesbr.audiobookgen.domain.motivoDaFalhaDeImportacao
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * O que chega de outro app pelo Compartilhar ou pelo "Abrir com…". O anexo vira livro da biblioteca e vale mais que o
 * texto que veio junto; um texto que é só um endereço abre o "Importar de um link"; qualquer outro texto vira um livro
 * `.txt`. O pedido continua no intent até a tela se fechar: girar no meio recomeça a importação, e o mesmo conteúdo
 * não duplica o livro.
 */
class EntradaCompartilhada(private val activity: AppCompatActivity) {

    /** Devolve true quando a importação ainda está em andamento (ela mesma fecha a activity ao terminar). */
    fun tratar(intent: Intent): Boolean {
        val uri = anexo(intent)
        if (uri != null) {
            importarAnexo(uri)
            return true
        }
        val texto = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val assunto = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()
        return when (val recebido = interpretarCompartilhado(assunto, texto)) {
            is TextoCompartilhado.Link -> {
                activity.startActivity(biblioteca().putExtra(EXTRA_LINK_COMPARTILHADO, recebido.url))
                false
            }
            is TextoCompartilhado.Livro -> {
                importarTexto(recebido)
                true
            }
            TextoCompartilhado.Vazio -> {
                avisar(R.string.compartilhado_texto_vazio)
                activity.startActivity(biblioteca())
                false
            }
        }
    }

    private fun importarAnexo(uri: Uri) {
        activity.lifecycleScope.launch {
            val meta = withContext(Dispatchers.IO) {
                DocumentRepository(activity.applicationContext).extrairMetadadosArquivo(uri)
            }
            val nome = meta.nome
            if (!ehFormatoSuportado(nome)) {
                val aviso = activity.getString(R.string.status_unsupported_format, nome.substringAfterLast('.', ""))
                Toast.makeText(activity, aviso, Toast.LENGTH_LONG).show()
                activity.startActivity(biblioteca())
            } else if (meta.tamanhoBytes > BibliotecaStore.LIMITE_BYTES) {
                avisar(R.string.extracao_arquivo_grande)
                activity.startActivity(biblioteca())
            } else {
                Toast.makeText(activity, R.string.bib_importando, Toast.LENGTH_SHORT).show()
                val resultado = runCatching {
                    BibliotecaStore.importarDeUri(activity.applicationContext, uri, nome)
                }
                // Girar a tela cancela esta importação e a nova tela recomeça: não é falha
                ensureActive()
                abrir(resultado)
            }
            activity.finish()
        }
    }

    private fun importarTexto(texto: TextoCompartilhado.Livro) {
        Toast.makeText(activity, R.string.bib_importando, Toast.LENGTH_SHORT).show()
        activity.lifecycleScope.launch {
            abrir(gravarNaBiblioteca(activity.applicationContext, texto))
            activity.finish()
        }
    }

    /** Livro importado: abre a tela dele por cima da biblioteca. Falha: avisa o motivo e fica na biblioteca. */
    private fun abrir(resultado: Result<LivroBiblioteca>) {
        resultado.exceptionOrNull()?.let { erro -> avisarFalha(erro) }
        val livro = resultado.getOrNull()
        if (livro == null) {
            activity.startActivity(biblioteca())
            return
        }
        val tela = Intent(activity, LivroActivity::class.java).putExtra(LivroActivity.EXTRA_ID, livro.id)
        activity.startActivities(arrayOf(biblioteca(), tela))
    }

    /** Mostra o motivo; a causa vai para o log sem o nome do livro (o caminho pode vir na exceção). */
    private fun avisarFalha(erro: Throwable) {
        val motivo = motivoDaFalhaDeImportacao(erro)
        CrashLogWriter.log(null, "importarCompartilhado", "motivo=$motivo; tipo=${erro::class.java.simpleName}")
        avisar(textoDaFalha(motivo))
    }

    @StringRes
    private fun textoDaFalha(motivo: MotivoFalhaImportacao): Int = when (motivo) {
        MotivoFalhaImportacao.VAZIO -> R.string.compartilhado_falha_vazio
        MotivoFalhaImportacao.GRANDE -> R.string.extracao_arquivo_grande
        MotivoFalhaImportacao.SEM_PERMISSAO -> R.string.compartilhado_falha_sem_permissao
        MotivoFalhaImportacao.SEM_ESPACO -> R.string.erro_amigavel_sem_espaco
        MotivoFalhaImportacao.ILEGIVEL -> R.string.compartilhado_falha_ilegivel
    }

    private fun biblioteca() = Intent(activity, MeusLivrosActivity::class.java)

    private fun avisar(@StringRes texto: Int) = Toast.makeText(activity, texto, Toast.LENGTH_LONG).show()

    companion object {
        /** Pasta temporária (em cache) onde o texto vira .txt antes de entrar na biblioteca. */
        private const val PASTA_TEMPORARIA = "texto_compartilhado"

        /** False também quando o app é reaberto pelos recentes: o sistema repete o pedido antigo, já atendido. */
        fun veioNo(intent: Intent): Boolean {
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
            return anexo(intent) != null || (intent.action == Intent.ACTION_SEND && intent.hasExtra(Intent.EXTRA_TEXT))
        }

        private fun anexo(intent: Intent): Uri? = when (intent.action) {
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }

        private suspend fun gravarNaBiblioteca(ctx: Context, texto: TextoCompartilhado.Livro): Result<LivroBiblioteca> =
            withContext(Dispatchers.IO) {
                // Nome próprio por pedido: girar a tela no meio não apaga o arquivo da importação que recomeçou.
                val pasta = File(ctx.cacheDir, PASTA_TEMPORARIA).apply { mkdirs() }
                val arquivo = File.createTempFile("texto", ".txt", pasta)
                try {
                    runCatching {
                        arquivo.writeText(texto.texto, Charsets.UTF_8)
                        BibliotecaStore.importarArquivo(
                            ctx, arquivo, texto.nomeArquivo, OrigemLivro.ARQUIVO, null,
                            tituloPreferido = texto.nomeArquivo.removeSuffix(".txt")
                        )
                    }
                } finally {
                    arquivo.delete()
                }
            }
    }
}
