package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.SpeakerAiStore
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionStore
import com.jonjonesbr.audiobookgen.domain.SpeakerEditsStore
import com.jonjonesbr.audiobookgen.domain.analisarPersonagens
import com.jonjonesbr.audiobookgen.domain.migrarEdicoesDeFalas
import com.jonjonesbr.audiobookgen.domain.migrarEstadoDaIa
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Parte da [MigracaoDaLimpeza] que leva os personagens de um livro para o texto novo: correções do usuário e da IA,
 * vozes escolhidas e a análise, que é refeita. Só mexe no que está gravado para o texto antigo.
 */
internal object MigracaoDosPersonagens {

    /**
     * Devolve false se algum save falhou (a versão dos personagens fica para a próxima abertura). Nunca derruba a
     * limpeza do texto.
     */
    @Suppress("TooGenericExceptionCaught") // a migração dos personagens não pode derrubar a limpeza do texto
    fun migrar(context: Context, caminho: String, saida: Saida, capitulos: List<Capitulo>): Boolean =
        try {
            val pasta = PersonagensDoLivro.pasta(context)
            val correcoes = listOfNotNull(migrarCorrecoes(pasta, caminho, saida), migrarIa(pasta, caminho, saida))
            // O mapa novo só é gravado depois das correções: ele as reflete.
            false !in correcoes && refazerAnalise(pasta, caminho, saida, capitulos, correcoes.isNotEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Migração dos personagens falhou; a versão deles fica para a próxima abertura", e)
            false
        }

    /** Correções do usuário. Devolve se gravou; null se não havia o que migrar. */
    private fun migrarCorrecoes(pasta: File, caminho: String, saida: Saida): Boolean? {
        val store = SpeakerEditsStore(pasta)
        val antigas = store.load(caminho, saida.antigos)
        if (antigas.isEmpty()) return null
        val novas = migrarEdicoesDeFalas(antigas, saida.antigos, saida.novos, saida.mapa, saida.exatos)
        return store.save(caminho, saida.novos, novas)
    }

    /** Falas já classificadas pela IA. Devolve se gravou; null se não havia o que migrar. */
    private fun migrarIa(pasta: File, caminho: String, saida: Saida): Boolean? {
        val store = SpeakerAiStore(pasta)
        val antigo = store.load(caminho, saida.antigos)
        if (antigo.labels.isEmpty() && antigo.doneParagraphs.isEmpty()) return null
        val novo = migrarEstadoDaIa(antigo, saida.antigos, saida.novos, saida.mapa, saida.exatos)
        return store.save(caminho, saida.novos, novo)
    }

    /**
     * Análise do texto novo, com as vozes escolhidas. Só é refeita se já havia uma: para o texto antigo, ou para o
     * novo quando alguma correção acabou de migrar ([corrigiu]).
     */
    private fun refazerAnalise(
        pasta: File,
        caminho: String,
        saida: Saida,
        capitulos: List<Capitulo>,
        corrigiu: Boolean,
    ): Boolean {
        val store = SpeakerAttributionStore(pasta)
        val temAnalise = store.load(caminho, saida.antigos) != null ||
            (corrigiu && store.load(caminho, saida.novos) != null)
        // As do texto novo só existem se o usuário escolheu vozes enquanto a migração estava pendente.
        val vozes = store.previousVoices(caminho, saida.antigos) + store.previousVoices(caminho, saida.novos)
        if (!temAnalise && vozes.isEmpty()) return true
        return store.save(caminho, saida.novos, analisarPersonagens(pasta, caminho, saida.novos, vozes), capitulos)
    }

    private const val TAG = "MigracaoDosPersonagens"
}
