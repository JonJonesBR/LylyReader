package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.ChavesDeLivro
import com.jonjonesbr.audiobookgen.domain.SpeakerAiStore
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionStore
import com.jonjonesbr.audiobookgen.domain.SpeakerEditsStore
import com.jonjonesbr.audiobookgen.service.ArquivoComPersonagens
import com.jonjonesbr.audiobookgen.service.GuidedBookAudioStore
import com.jonjonesbr.audiobookgen.service.GuidedBookPrefsStore
import java.io.File

/**
 * Tudo que o app guarda de um livro de TEXTO usa o caminho do arquivo como chave (posição de leitura, voz por livro,
 * marcadores, personagens…). Aqui ficam as duas operações que mexem em todos de uma vez:
 * [migrar] (o livro mudou de caminho, ex.: foi do cache para a biblioteca) e [remover] (o livro foi apagado).
 *
 * O MP3 gerado do livro e o progresso dele (`PlaybackProgressStore`, `ChapterMarksStore`) NÃO são tocados.
 */
object DadosDoLivro {
    private const val PREFIXO_SCROLL = "reader_scroll_"
    private const val PREFIXO_TOTAL = "reader_total_"
    private const val PREFIXO_VERSAO_LIMPEZA = "reader_limpeza_versao_"
    private const val PREFIXO_VERSAO_PERSONAGENS = "reader_personagens_versao_"
    private const val PREFIXO_PERSONAGENS_ATIVOS = "reader_personagens_ativos_"

    private fun pastaPersonagens(ctx: Context) = File(ctx.filesDir, "speaker_attribution")

    private fun pastaPronuncias(ctx: Context) = File(ctx.filesDir, "pronuncias_livro")

    /** Copia os dados de [antigo] para [novo]; **nunca sobrescreve** o que o caminho novo já tem (a posição de leitura fica com a maior). */
    fun migrar(ctx: Context, antigo: String, novo: String) {
        if (antigo == novo || antigo.isBlank() || novo.isBlank()) return
        BookmarkStore.renomearLivro(ctx, antigo, novo)
        HighlightStore.renomearLivro(ctx, antigo, novo)
        GuidedBookPrefsStore.renomear(ctx, antigo, novo)
        GuidedBookAudioStore.renomear(ctx, antigo, novo)
        LinkedBookStore.renomearTexto(ctx, antigo, novo)
        RecentReadingsStore.renomear(ctx, antigo, novo)
        StatsStore.renomearLivroConcluido(ctx, antigo, novo)

        val prefs = ctx.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE)
        val posicaoAntiga = prefs.getInt(PREFIXO_SCROLL + antigo, -1)
        val posicaoNova = prefs.getInt(PREFIXO_SCROLL + novo, -1)
        // A posição fica com a mais adiantada. Total e versão da limpeza seguem a posição que ficou: se a do caminho
        // antigo venceu, vêm dele; senão, ficam as do caminho novo.
        val antigoVence = posicaoAntiga >= 0 && (posicaoNova < 0 || posicaoAntiga > posicaoNova)
        migrarInteiro(prefs, PREFIXO_SCROLL, antigo, novo, ChavesDeLivro.maiorInteiro)
        if (antigoVence || !prefs.contains(PREFIXO_TOTAL + novo)) {
            copiarSeExistir(prefs, PREFIXO_TOTAL, antigo, novo)
        }
        if (antigoVence) {
            val versao = prefs.getInt(PREFIXO_VERSAO_LIMPEZA + antigo, 1)
            prefs.edit().putInt(PREFIXO_VERSAO_LIMPEZA + novo, versao).apply()
        }

        val pasta = pastaPersonagens(ctx)
        // Os personagens têm versão própria: ela só vem junto se algum arquivo deles foi de fato copiado.
        val novoJaTinha = PersonagensDoLivro.temDados(ctx, novo)
        val personagensCopiados = listOf(
            SpeakerAttributionStore(pasta).migrarIdentidade(antigo, novo),
            SpeakerAiStore(pasta).migrarIdentidade(antigo, novo),
            SpeakerEditsStore(pasta).migrarIdentidade(antigo, novo),
        ).any { it }
        if (personagensCopiados) {
            val doAntigo = prefs.getInt(PREFIXO_VERSAO_PERSONAGENS + antigo, 1)
            // Mistura dos dois caminhos: vale a menor versão, para a migração não deixar nada para trás.
            val versao = if (novoJaTinha) {
                minOf(doAntigo, prefs.getInt(PREFIXO_VERSAO_PERSONAGENS + novo, 1))
            } else {
                doAntigo
            }
            prefs.edit().putInt(PREFIXO_VERSAO_PERSONAGENS + novo, versao).apply()
        }
        if (prefs.contains(PREFIXO_PERSONAGENS_ATIVOS + antigo) && !prefs.contains(PREFIXO_PERSONAGENS_ATIVOS + novo)) {
            prefs.edit().putBoolean(
                PREFIXO_PERSONAGENS_ATIVOS + novo,
                prefs.getBoolean(PREFIXO_PERSONAGENS_ATIVOS + antigo, true)
            ).apply()
        }
        PronunciationBookStore(pastaPronuncias(ctx)).migrarIdentidade(antigo, novo)
        // O texto reconstruído do mapa é recriado a cada conversão; o do caminho antigo não tem mais dono.
        ArquivoComPersonagens.apagar(ctx, antigo)
    }

    private fun migrarInteiro(
        prefs: android.content.SharedPreferences,
        prefixo: String,
        antigo: String,
        novo: String,
        resolver: (Any?, Any?) -> Any?
    ) {
        val todos = prefs.all
        val resultado = ChavesDeLivro.migrarMapa(todos, antigo, novo, prefixo, resolver)[prefixo + novo] as? Int ?: return
        if (todos[prefixo + novo] != resultado) prefs.edit().putInt(prefixo + novo, resultado).apply()
    }

    /** Copia o inteiro de [prefixo] + [antigo] para [prefixo] + [novo], se o caminho antigo tiver um. */
    private fun copiarSeExistir(
        prefs: android.content.SharedPreferences,
        prefixo: String,
        antigo: String,
        novo: String,
    ) {
        if (!prefs.contains(prefixo + antigo)) return
        prefs.edit().putInt(prefixo + novo, prefs.getInt(prefixo + antigo, 0)).apply()
    }

    /** Apaga os dados do livro de [caminho] (exceto o histórico de "livros concluídos" e o MP3). */
    fun remover(ctx: Context, caminho: String) {
        if (caminho.isBlank()) return
        BookmarkStore.removerDoLivro(ctx, caminho)
        HighlightStore.removerDoLivro(ctx, caminho)
        GuidedBookPrefsStore.remover(ctx, caminho)
        GuidedBookAudioStore.remover(ctx, caminho)
        LinkedBookStore.removerPorTexto(ctx, caminho)
        RecentReadingsStore.remove(ctx, caminho)
        ctx.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE).edit()
            .remove(PREFIXO_SCROLL + caminho).remove(PREFIXO_TOTAL + caminho)
            .remove(PREFIXO_VERSAO_LIMPEZA + caminho)
            .remove(PREFIXO_VERSAO_PERSONAGENS + caminho)
            .remove(PREFIXO_PERSONAGENS_ATIVOS + caminho).apply()
        val pasta = pastaPersonagens(ctx)
        SpeakerAttributionStore(pasta).apagarIdentidade(caminho)
        SpeakerAiStore(pasta).clear(caminho)
        SpeakerEditsStore(pasta).apagarIdentidade(caminho)
        PronunciationBookStore(pastaPronuncias(ctx)).apagarIdentidade(caminho)
        ArquivoComPersonagens.apagar(ctx, caminho)
    }
}
