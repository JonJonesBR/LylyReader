package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.tts.OnnxTtsEngine
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer

/**
 * Sintetizadores da leitura guiada e o motor ONNX que eles compartilham. Saiu do [GuidedPlayerManager]: o motor
 * ONNX é criado na primeira vez e fica em cache, para não recriar sessões a cada parágrafo.
 */
internal class SintetizadoresDaGuiada(
    private val context: Context,
    private val pythonUseCase: PythonEngineUseCase,
    private val caminhoArquivo: () -> String
) {
    private companion object {
        // Mesma tag do GuidedPlayerManager de antes: o log de liberação continua saindo sob ela.
        const val TAG = "GuidedPlayerManager"
    }

    // Cache para o engine ONNX — evita recriar sessões a cada parágrafo
    private var onnxEngine: OnnxTtsEngine? = null

    private fun getOnnxEngine(): OnnxTtsEngine {
        if (onnxEngine == null) {
            onnxEngine = OnnxTtsEngine(context)
        }
        return onnxEngine!!
    }

    /** Sintetizador do motor pedido, com o caminho e o cache ONNX deste livro. */
    fun sintetizadorPara(motor: String): TtsSynthesizer =
        TtsSynthesizer.para(motor, context, pythonUseCase, caminhoArquivo()) { getOnnxEngine() }

    /** Libera o motor ONNX (fim do GuidedPlayerManager). Falha só vai para o log. */
    @Suppress("TooGenericExceptionCaught")
    fun liberar() {
        // releaseAll() é trivial hoje; se ganhar trabalho real, precisa de ordem garantida (Mutex de processo).
        try { onnxEngine?.releaseAll() } catch (e: Exception) {
            Log.w(TAG, "Falha ao liberar o motor ONNX", e)
        }
        onnxEngine = null
    }
}
