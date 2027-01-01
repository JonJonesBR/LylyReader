package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import java.io.File

/** Cliente IPC serial do motor nativo Pocket, que roda no processo :pocket. */
internal object PocketProcessClient : ClienteDeVozIsolada<IPocketSynthService>(
    nome = "Pocket",
    vinculo = VinculoDeProcesso<IPocketSynthService>(
        ":pocket",
        PocketSynthService::class.java,
        { IPocketSynthService.Stub.asInterface(it) },
    ),
    chaveLento = "pocket_lento",
) {
    /** Mensagem devolvida quando o processo :pocket morre no meio da síntese (o motor de voz tenta de novo). */
    const val MENSAGEM_PROCESSO_ENCERRADO = "o processo isolado do Pocket TTS foi encerrado durante a síntese"

    private const val DECIMOS = 10f

    override val mensagemProcessoEncerrado: String
        get() = MENSAGEM_PROCESSO_ENCERRADO

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(
        context: Context, text: String, voiceId: String, output: File, ajustes: AjustesSintese? = null
    ): String? {
        val prefs = AppPrefs(context.applicationContext)
        val passos = ajustes?.passos ?: prefs.pocketPassos
        val temperatura = (ajustes?.expressividade ?: prefs.pocketExpressividade) / DECIMOS
        val threads = PocketThreads.para(Runtime.getRuntime().availableProcessors(), prefs.pocketMaisRapido)
        val pedido = PedidoDeVoz(text, voiceId, ", passos=$passos")
        return chamar(context, pedido, desfechoPadrao()) { svc, paraReproducao ->
            svc.synthesize(text, voiceId, output.absolutePath, passos, temperatura, threads, paraReproducao)
                .ifBlank { null }
        }
    }

    /** Pré-carrega o modelo e o estado da voz no processo `:pocket`, sem sintetizar áudio. */
    suspend fun preAquecer(context: Context, voiceId: String, ajustes: AjustesSintese? = null): String? {
        val prefs = AppPrefs(context.applicationContext)
        val passos = ajustes?.passos ?: prefs.pocketPassos
        val temperatura = (ajustes?.expressividade ?: prefs.pocketExpressividade) / DECIMOS
        val threads = PocketThreads.para(Runtime.getRuntime().availableProcessors(), prefs.pocketMaisRapido)
        return chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.preAquecer(voiceId, passos, temperatura, threads).ifBlank { null }
        }
    }
}
