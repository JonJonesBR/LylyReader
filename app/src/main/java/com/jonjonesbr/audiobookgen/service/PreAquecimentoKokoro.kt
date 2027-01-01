package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.tts.BYOMManager
import com.jonjonesbr.audiobookgen.tts.KittenModelManager
import com.jonjonesbr.audiobookgen.tts.KittenProcessClient
import com.jonjonesbr.audiobookgen.tts.KittenVozes
import com.jonjonesbr.audiobookgen.tts.KokoroModelManager
import com.jonjonesbr.audiobookgen.tts.MossModelManager
import com.jonjonesbr.audiobookgen.tts.MossProcessClient
import com.jonjonesbr.audiobookgen.tts.MotorTts
import com.jonjonesbr.audiobookgen.tts.NeuTtsModelManager
import com.jonjonesbr.audiobookgen.tts.NeuTtsProcessClient
import com.jonjonesbr.audiobookgen.tts.ParadeeModelManager
import com.jonjonesbr.audiobookgen.tts.ParadeeProcessClient
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import com.jonjonesbr.audiobookgen.tts.PhononModelManager
import com.jonjonesbr.audiobookgen.tts.PhononProcessClient
import com.jonjonesbr.audiobookgen.tts.PocketCustomVoices
import com.jonjonesbr.audiobookgen.tts.PocketProcessClient
import com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager
import com.jonjonesbr.audiobookgen.tts.PokkaModelManager
import com.jonjonesbr.audiobookgen.tts.PokkaProcessClient
import com.jonjonesbr.audiobookgen.tts.SherpaProcessClient
import com.jonjonesbr.audiobookgen.tts.TinyVocaModelManager
import com.jonjonesbr.audiobookgen.tts.TinyVocaProcessClient
import com.jonjonesbr.audiobookgen.tts.TinyVocaVozes
import com.jonjonesbr.audiobookgen.tts.ZonosModelManager
import com.jonjonesbr.audiobookgen.tts.ZonosProcessClient
import com.jonjonesbr.audiobookgen.tts.ZonosVozes
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Mesma tag do GuidedPlayerManager: o log do pré-aquecimento continua no mesmo filtro.
private const val TAG = "GuidedPlayerManager"

/**
 * Pré-carrega o modelo do motor offline configurado no respectivo processo isolado — sem
 * sintetizar áudio nem gerar WAV temporário — enquanto o usuário está na tela de leitura
 * antes de apertar play. Só roda se o modelo/pacote já estiver baixado (nunca dispara
 * download) e nunca compete com conversão de audiobook ativa. Motores online, Android TTS e
 * Supertonic (`onnx`) ficam de fora. Qualquer falha é silenciosa: a 1ª síntese real tenta
 * normalmente e reporta o erro de verdade, se houver.
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun preAquecerKokoro(context: Context, voz: String, motor: String) {
    if (PythonEngineUseCase.conversaoAtiva()) return
    val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)
    withContext(Dispatchers.IO) {
        try {
            val erro = executarPreAquecimento(context, voz, motorEfetivo)
            if (erro != null) {
                Log.w(TAG, "Pré-aquecimento ($motorEfetivo) retornou aviso: $erro")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Pré-aquecimento ($motorEfetivo) falhou (sem impacto na síntese real)", e)
        }
    }
}

private suspend fun executarPreAquecimento(
    context: Context,
    voz: String,
    motorEfetivo: String,
): String? = when (motorEfetivo) {
    MotorTts.KOKORO.id -> preAquecerFamiliaKokoro(context, voz)
    MotorTts.POCKET.id -> preAquecerSe(pocketProntoParaVoz(context, voz)) {
        PocketProcessClient.preAquecer(context, voz)
    }
    MotorTts.PHONON.id -> preAquecerSe(PhononModelManager.isProntoParaVoz(context, voz)) {
        PhononProcessClient.preAquecer(context, voz)
    }
    MotorTts.MOSS.id -> preAquecerSe(MossModelManager.isProntoParaVoz(context, voz)) {
        MossProcessClient.preAquecer(context, voz)
    }
    MotorTts.POKKA.id -> preAquecerSe(PokkaModelManager.isProntoParaVoz(context, voz)) {
        PokkaProcessClient.preAquecer(context, voz)
    }
    MotorTts.ZONOS.id -> preAquecerSe(ZonosVozes.spec(voz) != null && ZonosModelManager.isReady(context)) {
        ZonosProcessClient.preAquecer(context, voz)
    }
    MotorTts.NEUTTS.id -> preAquecerSe(NeuTtsModelManager.isProntoParaVoz(context, voz)) {
        NeuTtsProcessClient.preAquecer(context, voz)
    }
    else -> null
}

private suspend fun preAquecerFamiliaKokoro(context: Context, voz: String): String? {
    val vozEfetiva = ParadeeVozes.migrarVozKokoroRemovida(voz)
    return when {
        TinyVocaVozes.ehTinyVoca(voz) -> preAquecerSe(
            TinyVocaVozes.spec(voz)?.let { TinyVocaModelManager.isReady(context, it.pacoteId) } == true
        ) { TinyVocaProcessClient.preAquecer(context, voz) }
        KittenVozes.ehKitten(voz) -> preAquecerSe(
            KittenVozes.spec(voz)?.let { KittenModelManager.isReady(context, it.pacoteId) } == true
        ) { KittenProcessClient.preAquecer(context, voz) }
        ParadeeVozes.ehParadee(vozEfetiva) -> preAquecerSe(
            ParadeeModelManager.isProntoParaVoz(context, vozEfetiva)
        ) { ParadeeProcessClient.preAquecer(context, vozEfetiva) }
        voz.contains("::") -> preAquecerSe(
            BYOMManager.resolver(context, voz) != null
        ) { SherpaProcessClient.preAquecer(context, voz) }
        else -> preAquecerSe(
            KokoroModelManager.isReady(context)
        ) { SherpaProcessClient.preAquecer(context, voz) }
    }
}

private fun pocketProntoParaVoz(context: Context, voz: String): Boolean {
    val spec = PocketTtsModelManager.specForVoice(voz) ?: return false
    return PocketTtsModelManager.isReady(context, spec.id) &&
        (!PocketCustomVoices.isCustom(voz) || PocketCustomVoices.file(context, voz) != null)
}

private suspend inline fun preAquecerSe(pronto: Boolean, acao: suspend () -> String?): String? =
    if (pronto) acao() else null
