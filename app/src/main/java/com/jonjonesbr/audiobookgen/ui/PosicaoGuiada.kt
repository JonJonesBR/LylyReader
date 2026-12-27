package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import com.jonjonesbr.audiobookgen.data.SincroniaAudioStore
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PontoDeNarracao
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.domain.ancorasDeSincronia
import com.jonjonesbr.audiobookgen.domain.duracaoDoArquivoMs
import com.jonjonesbr.audiobookgen.domain.inicioDaFrase
import com.jonjonesbr.audiobookgen.domain.posicaoDaFrase
import com.jonjonesbr.audiobookgen.service.GuidedPlayerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Captura a posição antes da leitura em disco. A palavra do Edge tem precedência sobre o progresso estimado. */
internal fun GuidedPlayerManager.posicaoGuiada(caminho: String): PosicaoGuiada? {
    val indice = state.value.index
    val paragrafos = paragrafosDaNarracao
    if (caminhoArquivo != caminho || indice !in paragrafos.indices) return null
    val caractere = caractereNarrado ?: (progressoDoNarrado * paragrafos[indice].texto.length).toInt()
    return PosicaoGuiada(paragrafos, indice, caractere)
}

/** Enquanto o áudio carrega, o progresso zerado ainda não identifica uma frase. */
internal fun GuidedPlayerManager.fraseParaRepetir(caminho: String): PontoDeNarracao? {
    if (!state.value.isPlaying && !estaPausado) return null
    return posicaoGuiada(caminho)?.frase()
}

internal class PosicaoGuiada(
    private val paragrafos: List<Paragrafo>,
    private val indice: Int,
    private val caractere: Int,
) {
    fun frase() = PontoDeNarracao(indice, inicioDaFrase(paragrafos[indice].texto, caractere))

    /** Fora do leitor não há cache de sincronia. Usa o mesmo texto já carregado pela guiada. */
    suspend fun tempoNaBiblioteca(context: Context, mp3: String): Long? = withContext(Dispatchers.IO) {
        val fim = paragrafos.last()
        val texto = TextoExtraido(emptyList(), paragrafos, fim.charOffset + fim.texto.length)
        val ancoras = ancorasDeSincronia(SincroniaAudioStore.carregar(context, mp3), texto)
        tempoNoAudio(mp3, texto, ancoras)
    }

    suspend fun tempoNoAudio(mp3: String, texto: TextoExtraido, ancoras: List<Pair<Long, Int>>): Long? =
        withContext(Dispatchers.IO) {
            val original = paragrafos[indice].texto
            if (ancoras.isEmpty() || texto.paragrafos.getOrNull(indice)?.texto != original) return@withContext null
            posicaoDaFrase(frase(), texto, ancoras) { duracaoDoArquivoMs(File(mp3)) }
        }
}
