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
internal suspend fun preAquecerVozLocal(context: Context, voz: String, motor: String) {
    if (PythonEngineUseCase.conversaoAtiva()) return
    val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)
    val acao = resolverAcaoDePreAquecimento(context, voz, motorEfetivo) ?: return
    withContext(Dispatchers.IO) {
        try {
            val erro = acao()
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

private fun resolverAcaoDePreAquecimento(
    context: Context,
    voz: String,
    motorEfetivo: String,
): (suspend () -> String?)? = when (motorEfetivo) {
    MotorTts.KOKORO.id -> resolverAcaoFamiliaKokoro(context, voz)
    MotorTts.POCKET.id -> sePronto(pocketProntoParaVoz(context, voz)) {
        PocketProcessClient.preAquecer(context, voz)
    }
    MotorTts.PHONON.id -> sePronto(PhononModelManager.isProntoParaVoz(context, voz)) {
        PhononProcessClient.preAquecer(context, voz)
    }
    MotorTts.MOSS.id -> sePronto(MossModelManager.isProntoParaVoz(context, voz)) {
        MossProcessClient.preAquecer(context, voz)
    }
    MotorTts.POKKA.id -> sePronto(PokkaModelManager.isProntoParaVoz(context, voz)) {
        PokkaProcessClient.preAquecer(context, voz)
    }
    MotorTts.ZONOS.id -> sePronto(ZonosVozes.spec(voz) != null && ZonosModelManager.isReady(context)) {
        ZonosProcessClient.preAquecer(context, voz)
    }
    MotorTts.NEUTTS.id -> sePronto(NeuTtsModelManager.isProntoParaVoz(context, voz)) {
        NeuTtsProcessClient.preAquecer(context, voz)
    }
    else -> null
}

private fun resolverAcaoFamiliaKokoro(context: Context, voz: String): (suspend () -> String?)? {
    val vozEfetiva = ParadeeVozes.migrarVozKokoroRemovida(voz)
    return when {
        TinyVocaVozes.ehTinyVoca(voz) -> sePronto(
            TinyVocaVozes.spec(voz)?.let { TinyVocaModelManager.isReady(context, it.pacoteId) } == true
        ) { TinyVocaProcessClient.preAquecer(context, voz) }
        KittenVozes.ehKitten(voz) -> sePronto(
            KittenVozes.spec(voz)?.let { KittenModelManager.isReady(context, it.pacoteId) } == true
        ) { KittenProcessClient.preAquecer(context, voz) }
        ParadeeVozes.ehParadee(vozEfetiva) -> sePronto(
            ParadeeModelManager.isProntoParaVoz(context, vozEfetiva)
        ) { ParadeeProcessClient.preAquecer(context, vozEfetiva) }
        voz.contains("::") -> sePronto(
            BYOMManager.resolver(context, voz) != null
        ) { SherpaProcessClient.preAquecer(context, voz) }
        else -> sePronto(
            KokoroModelManager.isReady(context)
        ) { SherpaProcessClient.preAquecer(context, voz) }
    }
}

private fun pocketProntoParaVoz(context: Context, voz: String): Boolean {
    val spec = PocketTtsModelManager.specForVoice(voz) ?: return false
    return PocketTtsModelManager.isReady(context, spec.id) &&
        (!PocketCustomVoices.isCustom(voz) || PocketCustomVoices.file(context, voz) != null)
}

private fun sePronto(pronto: Boolean, acao: suspend () -> String?): (suspend () -> String?)? =
    if (pronto) acao else null
