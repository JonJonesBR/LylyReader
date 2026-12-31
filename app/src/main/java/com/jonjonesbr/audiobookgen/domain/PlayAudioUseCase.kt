package com.jonjonesbr.audiobookgen.domain

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlayerState(
    val isVisible: Boolean = false,
    val isPlaying: Boolean = false,
    val currentPosition: Int = 0,
    val duration: Int = 0,
    val trackName: String = "",
    val speed: Float = 1.0f,
    val caminho: String = "",
    /** Se o audiolivro atual tem marcas de capítulo (T4.4) — controla o modo dos botões recuar/avançar. */
    val temCapitulos: Boolean = false,
    /** Capítulos do audiobook atual (timestamps absolutos no MP3); vazio quando não há marcas.
     *  Alimenta o sumário de capítulos do mini-player. */
    val capitulos: List<CapituloAudio> = emptyList(),
    /** Mensagem de erro amigável do playback atual (ex.: arquivo movido/corrompido); null quando OK.
     *  Exibida na notificação de mídia e no mini-player; o botão de play vira "tentar de novo". */
    val erroMensagem: String? = null
)

/**
 * Prévia de voz (amostra curta ao escolher a voz). O audiobook em si toca no AudioPlayerService; o player antigo que
 * morava aqui (iniciar, play/pausa, seek, velocidade) não tinha mais quem o chamasse e saiu.
 *
 * Chame [release] em onCleared().
 */
@Suppress("UnusedPrivateProperty")
class PlayAudioUseCase(
    private val context: Context,
    private val criarMediaPlayer: () -> MediaPlayer = { MediaPlayer() }
) {

    private val TAG = "PlayAudioUseCase"

    private var previewPlayer: MediaPlayer? = null

    private val _tocando = MutableStateFlow(false)
    /** Verdadeiro enquanto a prévia (amostra ou pronúncia) está tocando; a leitura guiada usa para esperar o fim. */
    val tocando: StateFlow<Boolean> = _tocando.asStateFlow()

    fun iniciarPreview(caminho: String) {
        // Para a prévia anterior (com stop e release) antes de criar a nova
        pararPreview()
        var novoPlayer: MediaPlayer? = null
        try {
            val criado = criarMediaPlayer()
            novoPlayer = criado
            criado.apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(caminho)
                prepare()
                // Libera o próprio player do callback; o campo só é zerado se ainda for ele
                // (uma prévia nova pode já ter começado e não deve ser afetada)
                setOnCompletionListener { mp -> liberarDoCallback(mp) }
                setOnErrorListener { mp, _, _ ->
                    liberarDoCallback(mp)
                    true
                }
                start()
            }
            previewPlayer = criado
            _tocando.value = true
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao tocar preview: ${e.message}", e)
            runCatching { novoPlayer?.release() }
            previewPlayer = null
            _tocando.value = false
        }
    }

    fun pararPreview() {
        // Pega a referência e zera o campo antes de qualquer chamada nativa, para que uma falha
        // no stop não deixe o player sem release()
        val atual = previewPlayer
        previewPlayer = null
        _tocando.value = false
        if (atual == null) return
        runCatching { if (atual.isPlaying) atual.stop() }
            .onFailure { Log.w(TAG, "Falha ao parar preview: ${it.message}") }
        runCatching { atual.release() }
            .onFailure { Log.w(TAG, "Falha ao liberar preview: ${it.message}") }
    }

    /** Callback de fim ou erro: libera o player que disparou e só mexe no estado se ele ainda for o atual. */
    private fun liberarDoCallback(mp: MediaPlayer) {
        if (previewPlayer === mp) {
            previewPlayer = null
            _tocando.value = false
        }
        runCatching { mp.release() }
    }

    /** Deve ser chamado em ViewModel.onCleared() para liberar recursos. */
    fun release() {
        pararPreview()
    }
}
