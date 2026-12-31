package com.jonjonesbr.audiobookgen.data

import android.content.Context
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

        val appPrefs = AppPrefs(ctx)
        val posicaoAntiga = appPrefs.posicaoLeitura(antigo, -1)
        val posicaoNova = appPrefs.posicaoLeitura(novo, -1)
        // A posição fica com a mais adiantada. Total e versão da limpeza seguem a posição que ficou: se a do caminho
        // antigo venceu, vêm dele; senão, ficam as do caminho novo.
        val antigoVence = posicaoAntiga >= 0 && (posicaoNova < 0 || posicaoAntiga > posicaoNova)
        appPrefs.unirPosicaoLeitura(antigo, novo)
        val copiarTotal = antigoVence || !appPrefs.temTotalParagrafosLeitura(novo)
        if (copiarTotal && appPrefs.temTotalParagrafosLeitura(antigo)) {
            appPrefs.salvarTotalParagrafosLeitura(novo, appPrefs.totalParagrafosLeitura(antigo))
        }
        if (antigoVence) appPrefs.salvarVersaoLimpeza(novo, appPrefs.versaoLimpeza(antigo))

        val pasta = pastaPersonagens(ctx)
        // Os personagens têm versão própria: ela só vem junto se algum arquivo deles foi de fato copiado.
        val novoJaTinha = PersonagensDoLivro.temDados(ctx, novo)
        val personagensCopiados = listOf(
            SpeakerAttributionStore(pasta).migrarIdentidade(antigo, novo),
            SpeakerAiStore(pasta).migrarIdentidade(antigo, novo),
            SpeakerEditsStore(pasta).migrarIdentidade(antigo, novo),
        ).any { it }
        if (personagensCopiados) {
            val doAntigo = appPrefs.versaoPersonagens(antigo)
            // Mistura dos dois caminhos: vale a menor versão, para a migração não deixar nada para trás.
            val versao = if (novoJaTinha) minOf(doAntigo, appPrefs.versaoPersonagens(novo)) else doAntigo
            appPrefs.salvarVersaoPersonagens(novo, versao)
        }
        if (appPrefs.temVozesPersonagensAtivasSalvas(antigo) && !appPrefs.temVozesPersonagensAtivasSalvas(novo)) {
            appPrefs.salvarVozesPersonagensAtivas(novo, appPrefs.vozesPersonagensAtivas(antigo))
        }
        PronunciationBookStore(pastaPronuncias(ctx)).migrarIdentidade(antigo, novo)
        // O texto reconstruído do mapa é recriado a cada conversão; o do caminho antigo não tem mais dono.
        ArquivoComPersonagens.apagar(ctx, antigo)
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
        AppPrefs(ctx).apagarDadosDeLeitura(caminho)
        val pasta = pastaPersonagens(ctx)
        SpeakerAttributionStore(pasta).apagarIdentidade(caminho)
        SpeakerAiStore(pasta).clear(caminho)
        SpeakerEditsStore(pasta).apagarIdentidade(caminho)
        PronunciationBookStore(pastaPronuncias(ctx)).apagarIdentidade(caminho)
        ArquivoComPersonagens.apagar(ctx, caminho)
    }
}
