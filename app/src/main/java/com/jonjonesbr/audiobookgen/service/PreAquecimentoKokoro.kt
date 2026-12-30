package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// Mesma tag do GuidedPlayerManager: o log do pré-aquecimento continua no mesmo filtro.
private const val TAG = "GuidedPlayerManager"

// Texto mínimo e descartável só para forçar o carregamento da sessão ORT do kokoro
// (ver preAquecerKokoro) — nunca chega ao usuário.
private const val TEXTO_PRE_AQUECIMENTO_KOKORO = "Preparando a leitura guiada."

/**
 * Kokoro carrega uma sessão ORT de ~114MB no processo `:sherpa` só na 1ª síntese — sem
 * isso, o primeiro play() da leitura guiada paga esse custo (bind ao processo + carregar
 * o modelo) no caminho crítico, e o usuário percebe como demora pra começar a tocar.
 * Dispara em background uma síntese mínima descartável assim que o manager é criado
 * (ReaderActivity abre bem antes do usuário apertar play, dando tempo de sobra pro
 * carregamento terminar antes do 1º play() real). Só roda quando a voz/motor
 * configurados no momento JÁ SÃO kokoro e o bundle já foi baixado — nunca dispara
 * download (contrato do KokoroModelManager) nem toca nos outros motores (edge/gemini/
 * onnx/elevenlabs/android inalterados). Qualquer falha aqui é silenciosa: a 1ª síntese
 * real tenta normalmente e reporta o erro de verdade, se houver.
 */
@Suppress("ReturnCount", "TooGenericExceptionCaught")
internal suspend fun preAquecerKokoro(context: Context, voz: String, motor: String) {
    if (VoiceCatalog.effectiveEngine(voz, motor) != "kokoro") return
    // Vozes Paradee usam seu próprio pacote (`paradee-ptbr` ou `paradee-v13`), não o bundle Kokoro.
    val prontoParaSintese = if (com.jonjonesbr.audiobookgen.tts.ParadeeVozes.ehParadee(voz)) {
        com.jonjonesbr.audiobookgen.tts.ParadeeModelManager.isProntoParaVoz(context, voz)
    } else if (com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.ehTinyVoca(voz) ||
        com.jonjonesbr.audiobookgen.tts.KittenVozes.ehKitten(voz)
    ) {
        // Tiny-Voca e KittenTTS 2 têm pacotes próprios e sessão em processo isolado.
        return
    } else {
        com.jonjonesbr.audiobookgen.tts.KokoroModelManager.isReady(context)
    }
    if (!prontoParaSintese) return
    withContext(Dispatchers.IO) {
        val tmp = File(context.cacheDir, "kokoro_preaquecimento_${System.nanoTime()}.wav")
        try {
            com.jonjonesbr.audiobookgen.tts.KokoroTtsEngine(context)
                .synthesize(TEXTO_PRE_AQUECIMENTO_KOKORO, voz, tmp)
        } catch (e: Exception) {
            Log.w(TAG, "Pré-aquecimento do kokoro falhou (sem impacto na síntese real)", e)
        } finally {
            tmp.delete()
        }
    }
}
