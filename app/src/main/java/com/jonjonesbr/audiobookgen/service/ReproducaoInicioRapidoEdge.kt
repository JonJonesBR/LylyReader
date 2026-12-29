package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.OfflineSpeakerAttributor
import com.jonjonesbr.audiobookgen.domain.PausasNaturais
import com.jonjonesbr.audiobookgen.domain.PerfilVozPersonagem
import com.jonjonesbr.audiobookgen.tts.MotorTts
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.DivisaoInicioRapido
import com.jonjonesbr.audiobookgen.util.MapeadorPalavraEdge
import com.jonjonesbr.audiobookgen.util.OracaoGuia
import com.jonjonesbr.audiobookgen.util.PalavraSincronizada
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import java.io.File

internal data class PedidoInicioRapido(
    val indice: Int,
    val paragraphText: String,
    val divisao: DivisaoInicioRapido,
    val voz: String,
    val ritmo: Int,
    val speedVal: Float,
    val synthesizer: TtsSynthesizer,
    val perfilVozPersonagem: PerfilVozPersonagem? = null
)

internal data class TrechoDeParte(
    val parte: OracaoGuia,
    val arquivo: File,
    val partesDasFalas: List<OfflineSpeakerAttributor.ParagraphPart>?,
    val speedVal: Float,
    val palavras: List<PalavraSincronizada>,
    val perfilVozPersonagem: PerfilVozPersonagem? = null
)

internal suspend fun carregarPalavrasEdge(
    motorEfetivo: String,
    audioFile: File,
    textoTrecho: String,
    deslocamentoBase: Int
): List<PalavraSincronizada> {
    val marcas = if (motorEfetivo == MotorTts.EDGE.id || motorEfetivo == MotorTts.NEUTTS.id) {
        withContext(Dispatchers.IO) { MapeadorPalavraEdge.carregarSidecar(audioFile) }
    } else {
        emptyList()
    }
    return if (marcas.isEmpty()) {
        emptyList()
    } else {
        MapeadorPalavraEdge.mapear(textoTrecho, marcas, deslocamentoBase)
    }
}

/**
 * Início rápido Edge (etapa E1a): sintetiza a abertura, inicia o áudio e, aproveitando o pool de
 * 2 vagas do Edge (E1c), já sintetiza o restante em paralelo. O destaque segue contínuo no mesmo
 * parágrafo (`modoOracoes`) e a conclusão do parágrafo só dispara ao final do restante.
 */
internal class ReproducaoInicioRapidoEdge(
    private val context: Context,
    private val appPrefs: AppPrefs,
    private val callbacks: Callbacks
) {
    @Suppress("LongParameterList")
    class Callbacks(
        val geracaoAtual: () -> Int,
        val entrarModoOracoes: (paragrafoChars: Int) -> Unit,
        val sairModoOracoes: (minhaGeracao: Int) -> Unit,
        val partesParaTomDasFalas: (String) -> List<OfflineSpeakerAttributor.ParagraphPart>?,
        val aoIniciarPrimeiraParte: (speedVal: Float) -> Unit,
        val pausaEntrePartes: (textoParte: String, textoParagrafo: String, speedVal: Float) -> Int,
        val pararProgressoEmErro: () -> Unit,
        val prefetchProximo: () -> Unit,
        val textoFinalDoParagrafo: (padrao: String) -> String,
        val velocidadeEfetiva: () -> Float,
        val aguardarRetomada: suspend () -> Unit,
        val aoPlanejarPausaFinal: (Int) -> Unit,
        val aoConcluirParagrafo: (minhaGeracao: Int) -> Unit,
        val reproduzirParte: suspend (TrechoDeParte, () -> Unit) -> Boolean,
        val publicarErro: (indice: Int, mensagem: String) -> Unit
    )

    suspend fun tocar(pedido: PedidoInicioRapido) {
        currentCoroutineContext().ensureActive()
        val minhaGeracao = callbacks.geracaoAtual()
        callbacks.entrarModoOracoes(pedido.paragraphText.length.coerceAtLeast(1))
        val partesDasFalas = callbacks.partesParaTomDasFalas(pedido.paragraphText)
        var concluiuTudo = false
        try {
            val arquivo1 = sintetizarParte(pedido, pedido.divisao.primeira.texto, "play.inicio_rapido.1")
            if (arquivo1 != null) {
                supervisorScope {
                    val jobRestante = async(Dispatchers.IO) {
                        pedido.synthesizer.synthesize(pedido.divisao.restante.texto, pedido.voz, pedido.ritmo)
                    }
                    try {
                        val tocou1 = tocarParte(pedido.divisao.primeira, arquivo1, partesDasFalas, pedido) {
                            callbacks.aoIniciarPrimeiraParte(pedido.speedVal)
                        }
                        if (tocou1) {
                            concluiuTudo = concluirRestante(pedido, jobRestante, partesDasFalas, arquivo1)
                        }
                    } finally {
                        jobRestante.cancel()
                        apagarArquivoComSidecar(arquivo1)
                    }
                }
            }
        } finally {
            callbacks.sairModoOracoes(minhaGeracao)
        }
        if (concluiuTudo) {
            finalizarParagrafo(pedido.paragraphText, minhaGeracao)
        }
    }

    private suspend fun sintetizarParte(
        pedido: PedidoInicioRapido,
        textoParte: String,
        origemLog: String
    ): File? {
        val path = withContext(Dispatchers.IO) {
            pedido.synthesizer.synthesize(textoParte, pedido.voz, pedido.ritmo)
        }
        val arquivo = path?.let(::File)?.takeIf { it.exists() }
        if (arquivo == null) {
            publicarErro(pedido, path == null, origemLog)
        }
        return arquivo
    }

    private suspend fun concluirRestante(
        pedido: PedidoInicioRapido,
        jobRestante: Deferred<String?>,
        partesDasFalas: List<OfflineSpeakerAttributor.ParagraphPart>?,
        arquivo1: File
    ): Boolean {
        val pausaEntreMs = callbacks.pausaEntrePartes(
            pedido.divisao.primeira.texto, pedido.paragraphText, pedido.speedVal
        )
        if (pausaEntreMs > 0) delay(pausaEntreMs.toLong())
        val path2 = jobRestante.await()
        val arquivo2 = path2?.let(::File)?.takeIf { it.exists() }
        var ok = false
        if (arquivo2 == null) {
            callbacks.pararProgressoEmErro()
            publicarErro(pedido, path2 == null, "play.inicio_rapido.2")
        } else {
            ok = tocarParte(pedido.divisao.restante, arquivo2, partesDasFalas, pedido) {
                apagarArquivoComSidecar(arquivo1)
                callbacks.prefetchProximo()
            }
        }
        return ok
    }

    private suspend fun finalizarParagrafo(textoPadrao: String, minhaGeracao: Int) {
        val textoFinal = callbacks.textoFinalDoParagrafo(textoPadrao)
        val pausaFimMs = PausasNaturais.aposParagrafo(
            textoFinal, callbacks.velocidadeEfetiva(), fator = appPrefs.estiloDeRitmo.fator
        )
        callbacks.aoPlanejarPausaFinal(pausaFimMs)
        if (pausaFimMs > 0) delay(pausaFimMs.toLong())
        callbacks.aguardarRetomada()
        callbacks.aoConcluirParagrafo(minhaGeracao)
    }

    private suspend fun tocarParte(
        parte: OracaoGuia,
        arquivo: File,
        partesDasFalas: List<OfflineSpeakerAttributor.ParagraphPart>?,
        pedido: PedidoInicioRapido,
        aoIniciar: () -> Unit
    ): Boolean {
        val palavras = carregarPalavrasEdge(MotorTts.EDGE.id, arquivo, parte.texto, parte.charsAcumulados)
        return callbacks.reproduzirParte(
            TrechoDeParte(parte, arquivo, partesDasFalas, pedido.speedVal, palavras, pedido.perfilVozPersonagem),
            aoIniciar
        )
    }

    private fun apagarArquivoComSidecar(arquivo: File) {
        runCatching {
            arquivo.delete()
            File("${arquivo.absolutePath}.words.json").delete()
        }
    }

    private fun publicarErro(pedido: PedidoInicioRapido, falhaSintese: Boolean, origemLog: String) {
        val motivo = if (falhaSintese) {
            pedido.synthesizer.ultimoErro() ?: "motivo desconhecido"
        } else {
            null
        }
        if (motivo != null) {
            CrashLogWriter.log(
                null, origemLog,
                "Falha ao sintetizar: index=${pedido.indice}, voz=${pedido.voz}, motor=edge, motivo=$motivo"
            )
        }
        val msgErro = if (motivo != null) {
            context.getString(TtsErrorMapper.toUserMessageRes(motivo))
        } else {
            context.getString(R.string.erro_arquivo_audio_nao_encontrado)
        }
        callbacks.publicarErro(pedido.indice, msgErro)
    }
}
