package com.jonjonesbr.audiobookgen.ui

import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.service.GuidedBookPrefsStore
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.ExtractTextUseCase
import com.jonjonesbr.audiobookgen.domain.ExtractionResult
import com.jonjonesbr.audiobookgen.domain.estimarDuracaoDoAudio
import com.jonjonesbr.audiobookgen.domain.palavrasRestantesPorParagrafo
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val RITMO_NORMAL = 100

internal class DetalhesDaRetomada(
    private val tela: MeusLivrosActivity,
    private val appPrefs: AppPrefs,
    private val aoPreparar: (String) -> Unit
) {
    private var livroPreparado: String? = null
    private var inicios = IntArray(0)
    private var restantes = IntArray(0)

    /** Guarda os índices e as contagens da extração antecipada, sem reter o texto. */
    fun preparar(caminho: String) {
        if (livroPreparado == caminho) return
        livroPreparado = caminho
        inicios = IntArray(0)
        restantes = IntArray(0)
        tela.lifecycleScope.launch {
            val resultado = ExtractTextUseCase(tela.applicationContext).invoke(caminho)
            val texto = (resultado as? ExtractionResult.Success)?.texto ?: return@launch
            if (texto.paragrafos.size != appPrefs.totalParagrafosLeitura(caminho)) return@launch
            val contagens = withContext(Dispatchers.Default) {
                palavrasRestantesPorParagrafo(texto.paragrafos)
            }
            if (livroPreparado != caminho) return@launch
            restantes = contagens
            inicios = texto.capitulos.map { it.indiceParagrafoInicio }.toIntArray()
            aoPreparar(caminho)
        }
    }

    fun detalhes(caminho: String, temMp3: Boolean): String {
        val indice = GuidedPlaybackBridge.activeState.value?.index
            ?.takeIf { GuidedPlaybackBridge.caminhoArquivo == caminho && it >= 0 }
        if (temMp3 && indice == null) return ""
        val posicao = indice ?: appPrefs.posicaoLeitura(caminho, 0)
        val capitulo = inicios.indexOfLast { it <= posicao } + 1
        val rotulo = if (capitulo > 0 && inicios.size > 1) {
            tela.getString(R.string.bib_posicao_capitulo, capitulo, inicios.size)
        } else null
        return listOfNotNull(rotulo, vozContinuar(caminho, posicao)).joinToString("\n")
    }

    private fun vozContinuar(caminho: String, posicao: Int): String {
        val perfil = GuidedBookPrefsStore.load(tela, caminho)
        val motor = perfil?.motor ?: appPrefs.motorTts
        val voz = perfil?.voz ?: appPrefs.vozSelecionada ?: VoiceCatalog.defaultFor(motor).id
        val velocidade = perfil?.speedMult ?: appPrefs.guidedSpeedMultPara(motor, voz)
        val nome = VoiceCatalog.findAny(voz)?.name ?: voz
        val rotulo = tela.getString(R.string.bib_voz_ritmo, nome, velocidade)
        val palavras = restantes.getOrNull(posicao) ?: return rotulo
        val tempo = estimarDuracaoDoAudio(palavras, (velocidade * RITMO_NORMAL).toInt())
        val minutos = tempo.inWholeMinutes.coerceAtLeast(1)
        return rotulo + "\n" + tela.getString(R.string.bib_tempo_restante, minutos)
    }
}
