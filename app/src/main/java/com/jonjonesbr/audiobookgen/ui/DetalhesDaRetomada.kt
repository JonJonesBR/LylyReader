package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.service.GuidedBookPrefsStore
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.ExtractTextUseCase
import com.jonjonesbr.audiobookgen.domain.ExtractionResult
import com.jonjonesbr.audiobookgen.domain.PosicaoDoAudio
import com.jonjonesbr.audiobookgen.domain.RetomadaDoAudio
import com.jonjonesbr.audiobookgen.domain.RetomadaDoAudioRegras
import com.jonjonesbr.audiobookgen.domain.estimarDuracaoDoAudio
import com.jonjonesbr.audiobookgen.domain.palavrasRestantesPorParagrafo
import com.jonjonesbr.audiobookgen.service.ChapterMarksStore
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.service.PlaybackProgressStore
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val RITMO_NORMAL = 100

private fun posicaoSalva(ctx: Context, mp3: String): PosicaoDoAudio? = PlaybackProgressStore.load(ctx, mp3)
    ?.let { PosicaoDoAudio(it.positionMs.toLong(), it.durationMs.toLong()) }

/** Fração ouvida do [mp3] se ele está no player; recém-terminado (zerado e parado) conta como inteiro. */
internal fun progressoDoAudioNoPlayer(ctx: Context, mp3: String?): Float? {
    val player = PlayerStateHolder.state.value
    if (mp3 == null || player.caminho != mp3 || player.duration <= 0) return null
    val viva = PosicaoDoAudio(player.currentPosition.toLong(), player.duration.toLong())
    return if (RetomadaDoAudioRegras.zerouNoFim(posicaoSalva(ctx, mp3), viva, player.isPlaying)) {
        1f
    } else {
        (viva.posicaoMs.toFloat() / viva.duracaoMs).coerceIn(0f, 1f)
    }
}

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

    fun detalhes(caminho: String, mp3: String?): String {
        val indice = GuidedPlaybackBridge.activeState.value?.index
            ?.takeIf { GuidedPlaybackBridge.caminhoArquivo == caminho && it >= 0 }
        if (mp3 != null && indice == null) return detalhesDoAudio(mp3)
        val posicao = indice ?: appPrefs.posicaoLeitura(caminho, 0)
        val capitulo = inicios.indexOfLast { it <= posicao } + 1
        val rotulo = if (capitulo > 0 && inicios.size > 1) {
            tela.getString(R.string.bib_posicao_capitulo, capitulo, inicios.size)
        } else null
        return listOfNotNull(rotulo, vozContinuar(caminho, posicao)).joinToString("\n")
    }

    /** Audiobook pronto: capítulo e tempo da gravação. A voz usada nela não é guardada, então não aparece. */
    private fun detalhesDoAudio(mp3: String): String {
        val player = PlayerStateHolder.state.value
        val viva = player.takeIf { it.caminho == mp3 }
            ?.let { PosicaoDoAudio(it.currentPosition.toLong(), it.duration.toLong()) }
        val inicios = ChapterMarksStore.carregar(tela, mp3).map { it.inicioMs }
        val resumo = RetomadaDoAudioRegras.calcular(posicaoSalva(tela, mp3), viva, player.isPlaying, inicios)
        val capitulo = resumo.capitulo
            ?.let { tela.getString(R.string.bib_posicao_capitulo, it, resumo.totalCapitulos) }
        return listOfNotNull(capitulo, tempoDoAudio(resumo)).joinToString("\n")
    }

    private fun tempoDoAudio(resumo: RetomadaDoAudio): String? {
        val horas = resumo.horas ?: 0L
        val minutos = resumo.minutos ?: 0L
        return when {
            resumo.concluido -> tela.getString(R.string.bib_audio_concluido)
            resumo.minutos == null -> null
            horas == 0L -> tela.getString(R.string.bib_audio_restante_min, minutos)
            minutos == 0L -> tela.getString(R.string.bib_audio_restante_h, horas)
            else -> tela.getString(R.string.bib_audio_restante_h_min, horas, minutos)
        }
    }

    private fun vozContinuar(caminho: String, posicao: Int): String {
        val perfil = GuidedBookPrefsStore.load(tela, caminho)
        // Com a guiada aberta neste livro valem a voz e o ritmo em uso, não os salvos.
        val guiada = GuidedPlaybackBridge.manager?.takeIf {
            GuidedPlaybackBridge.activeState.value != null && GuidedPlaybackBridge.caminhoArquivo == caminho
        }
        val emUso = guiada?.vozEMotorDoLivro()
        val motor = emUso?.second ?: perfil?.motor ?: appPrefs.motorTts
        val voz = emUso?.first ?: perfil?.voz
            ?: VoiceCatalog.vozCompativelComMotor(appPrefs.vozSelecionada, motor)
            ?: VoiceCatalog.defaultFor(motor).id
        val velocidade = guiada?.playbackSpeedMultiplier
            ?: perfil?.speedMult ?: appPrefs.guidedSpeedMultPara(motor, voz)
        val nome = VoiceCatalog.findAny(voz)?.name ?: voz
        val rotulo = tela.getString(R.string.bib_voz_ritmo, nome, velocidade)
        val palavras = restantes.getOrNull(posicao) ?: return rotulo
        val tempo = estimarDuracaoDoAudio(palavras, (velocidade * RITMO_NORMAL).toInt())
        val minutos = tempo.inWholeMinutes.coerceAtLeast(1)
        return rotulo + "\n" + tela.getString(R.string.bib_tempo_restante, minutos)
    }
}
