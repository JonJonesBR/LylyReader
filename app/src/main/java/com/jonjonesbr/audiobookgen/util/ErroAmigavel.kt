package com.jonjonesbr.audiobookgen.util

import android.content.Context
import androidx.annotation.StringRes
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.NeuTtsModelManager
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.json.JSONException

private const val PROFUNDIDADE_MAXIMA_CAUSAS = 5

/** Falha ao instalar um pacote de voz: [motivo] é o texto da tela e [message], o mesmo motivo com os detalhes. */
class ErroAoInstalarVoz(@StringRes val motivo: Int, mensagem: String, causa: Throwable? = null) :
    IOException(mensagem, causa)

/**
 * Converte uma exceção técnica numa mensagem amigável para o usuário (ID de string localizada).
 * O detalhe técnico (e.message) deve ir só para o log, nunca para a tela.
 */
@StringRes
fun mensagemDeErro(t: Throwable): Int {
    var atual: Throwable? = t
    var profundidade = 0
    while (atual != null && profundidade < PROFUNDIDADE_MAXIMA_CAUSAS) {
        categoriaDeErro(atual)?.let { return it }
        atual = atual.cause?.takeIf { it !== atual }
        profundidade++
    }
    return R.string.erro_amigavel_generico
}

/**
 * Texto amigável para falha de download de voz: preserva a mensagem já localizada de
 * [ErroAoInstalarVoz] (inclusive com detalhes como espaço em MB) antes do mapeamento genérico.
 */
fun mensagemAmigavelDeDownload(context: Context, erro: Throwable?): String {
    if (erro == null) return context.getString(R.string.erro_download_desconhecido)
    return detalheErroInstalacao(erro) ?: context.getString(mensagemDeErro(erro))
}

private fun detalheErroInstalacao(erro: Throwable): String? {
    var atual: Throwable? = erro
    var profundidade = 0
    var detalhe: String? = null
    while (atual != null && profundidade < PROFUNDIDADE_MAXIMA_CAUSAS && detalhe == null) {
        detalhe = (atual as? ErroAoInstalarVoz)?.message?.takeIf { it.isNotBlank() }
        atual = atual.cause?.takeIf { it !== atual }
        profundidade++
    }
    return detalhe
}

@StringRes
private fun categoriaDeErro(t: Throwable): Int? {
    val mensagem = t.message.orEmpty()
    return when {
        t is NeuTtsModelManager.ErroAcessoHuggingFace -> erroHuggingFace(t)
        t is ErroAoInstalarVoz -> t.motivo
        ehErroDeRede(t) -> R.string.erro_amigavel_sem_conexao
        t is IOException && (mensagem.contains("ENOSPC") || mensagem.contains("No space left")) ->
            R.string.erro_amigavel_sem_espaco
        t is FileNotFoundException -> R.string.erro_amigavel_arquivo_ilegivel
        t is JSONException || mensagem.contains("Unexpected token") ->
            R.string.erro_amigavel_formato
        else -> null
    }
}

@StringRes
private fun erroHuggingFace(erro: NeuTtsModelManager.ErroAcessoHuggingFace): Int = when (erro.tipo) {
    NeuTtsModelManager.TipoErroHf.SEM_TOKEN -> R.string.neutts_erro_sem_token
    NeuTtsModelManager.TipoErroHf.TOKEN_INVALIDO -> R.string.neutts_erro_token_invalido
    NeuTtsModelManager.TipoErroHf.TERMOS_NAO_ACEITOS -> R.string.neutts_erro_termos_nao_aceitos
}

private fun ehErroDeRede(t: Throwable): Boolean =
    t is UnknownHostException || t is ConnectException || t is SocketTimeoutException || t is SSLException
