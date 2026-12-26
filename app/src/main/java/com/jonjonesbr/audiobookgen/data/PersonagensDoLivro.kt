package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.SpeakerAiStore
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionResult
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionStore
import com.jonjonesbr.audiobookgen.domain.SpeakerEditsStore
import com.jonjonesbr.audiobookgen.domain.VERSAO_DA_LIMPEZA
import com.jonjonesbr.audiobookgen.domain.analisarPersonagens
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/** Personagens guardados de um livro: análise com as vozes escolhidas, correções do usuário e da IA. */
object PersonagensDoLivro {

    fun pasta(context: Context): File = File(context.filesDir, "speaker_attribution")

    /** Há algum dado de personagem gravado para o livro (de qualquer versão do texto)? */
    fun temDados(context: Context, caminho: String): Boolean {
        val pasta = pasta(context)
        return SpeakerAttributionStore(pasta).fileForBook(caminho)?.isFile == true ||
            SpeakerAiStore(pasta).possuiDados(caminho) ||
            SpeakerEditsStore(pasta).possuiDados(caminho)
    }

    /**
     * Os dados gravados ainda são de uma limpeza antiga (a migração falhou e tenta de novo na próxima abertura)?
     * Enquanto for assim, uma análise nova não pode ser gravada por cima: apagaria as vozes escolhidas.
     */
    fun migracaoPendente(context: Context, caminho: String, versaoAtual: Int = VERSAO_DA_LIMPEZA): Boolean =
        temDados(context, caminho) && AppPrefs(context).versaoPersonagens(caminho) < versaoAtual

    /**
     * A análise gravada para [textos] ou, se não houver, uma nova (mantendo as vozes já escolhidas). A nova só é
     * gravada com o [textoLimpo] e sem migração pendente; senão vale apenas para esta abertura.
     */
    suspend fun carregarOuAnalisar(
        context: Context,
        caminho: String,
        textos: List<String>,
        capitulos: List<Capitulo>,
        textoLimpo: Boolean,
    ): SpeakerAttributionResult {
        val pasta = pasta(context)
        val store = SpeakerAttributionStore(pasta)
        store.load(caminho, textos)?.let { return it }
        val novo = analisarPersonagens(
            pasta,
            caminho,
            textos,
            store.previousVoices(caminho, textos),
            store.previousVoiceProfiles(caminho, textos),
        )
        // Análise cancelada (o texto mudou) não grava: a do texto atual cuida disso.
        currentCoroutineContext().ensureActive()
        if (textoLimpo && !migracaoPendente(context, caminho) && store.save(caminho, textos, novo, capitulos)) {
            AppPrefs(context).salvarVersaoPersonagens(caminho, VERSAO_DA_LIMPEZA)
        }
        return novo
    }
}
