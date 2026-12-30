package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.PausasNaturais
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.TipoParagrafo
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.OracaoGuia
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Parâmetros fixos de um parágrafo em leitura, resolvidos uma vez no início do playJob. */
private data class ParagrafoEmLeitura(
    val index: Int,
    val automatico: Boolean,
    val ritmo: Int,
    val speedVal: Float,
    val vozNarrador: String,
    val motorNarrador: String,
    val motorEfetivoNarrador: String
)

/**
 * Corpo do playJob da leitura guiada: escolhe como tocar o parágrafo (separador, falantes, orações ou parágrafo
 * inteiro) e publica o erro se algo falhar. Saiu do [GuidedPlayerManager], que segue dono do job, da geração e do
 * índice; a ordem dos efeitos é a mesma de antes.
 */
@Suppress("LongParameterList") // as partes da leitura são passadas direto; são um assunto só
internal class LeituraDoParagrafo(
    private val context: Context,
    private val appPrefs: AppPrefs,
    private val diagnostico: DiagnosticoDaGuiada,
    private val sequencia: SequenciaDeTrechos,
    private val prefetchParagrafos: PrefetchDeParagrafos,
    private val antecipacao: AntecipacaoDeOracoes,
    private val reproducaoPorFalantes: ReproducaoPorFalantes,
    private val reproducaoPorOracoes: ReproducaoPorOracoes,
    private val reproducaoDeParagrafoInteiro: ReproducaoDeParagrafoInteiro,
    private val callbacks: Callbacks
) {
    private companion object {
        // Mesma tag do GuidedPlayerManager de antes: os logs deste caminho continuam saindo sob ela.
        const val TAG = "GuidedPlayerManager"
        // Mesmo ritmo base do GuidedPlayerManager (100 = normal).
        const val RITMO_BASE = 100f
    }

    /** Estado e ações do GuidedPlayerManager que a leitura consulta ou dispara. */
    @Suppress("LongParameterList")
    class Callbacks(
        val paragrafos: () -> List<Paragrafo>,
        val indiceAtual: () -> Int,
        val vozEMotorAtuais: () -> Pair<String, String>,
        val multiplicadorVelocidade: () -> Float,
        val sintetizadorPara: (motor: String) -> TtsSynthesizer,
        val agendarProximoComNarrador: (ritmo: Int) -> Unit,
        val aguardarRetomada: suspend () -> Unit,
        val aoConcluirParagrafo: () -> Unit,
        val estadoTocando: () -> Unit,
        val estadoDeErro: (indice: Int, mensagem: String) -> Unit
    )

    /** Toca o parágrafo [index] a partir da frase [inicioFrase]. O cancelamento sobe; outras falhas viram erro. */
    @Suppress("TooGenericExceptionCaught")
    suspend fun tocar(index: Int, automatico: Boolean, inicioFrase: Int) {
        diagnostico.playComecou()
        val ritmo = appPrefs.ritmo
        val speedVal = ritmo / RITMO_BASE

        val (vozNarrador, motorNarrador) = callbacks.vozEMotorAtuais()
        diagnostico.conferirConfig()
        diagnostico.configDaLeituraUmaVez(vozNarrador, motorNarrador)

        val motorEfetivoNarrador = VoiceCatalog.effectiveEngine(vozNarrador, motorNarrador)
        val leitura = ParagrafoEmLeitura(
            index, automatico, ritmo, speedVal, vozNarrador, motorNarrador, motorEfetivoNarrador
        )

        try {
            val paragrafoAtual = callbacks.paragrafos()[index]
            if (tipoEfetivoDe(paragrafoAtual) == TipoParagrafo.SEPARADOR) {
                tocarSeparador(leitura)
            } else {
                tocarTexto(leitura, inicioFrase, paragrafoAtual.texto)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            diagnostico.invalidar()
            Log.e(TAG, "Error in play workflow", e)
            CrashLogWriter.log(e, "play", "index=$index, voz=$vozNarrador, motor=$motorEfetivoNarrador")
            callbacks.estadoDeErro(index, context.getString(TtsErrorMapper.toUserMessageRes(e.message ?: "")))
        }
    }

    /** Separador de seção: não tem áudio, só a pausa; a leitura segue sozinha depois dela. */
    private suspend fun tocarSeparador(leitura: ParagrafoEmLeitura) {
        prefetchParagrafos.cancelar()
        val pausaSeparador = PausasNaturais.pausaDeSeparador(
            leitura.speedVal * callbacks.multiplicadorVelocidade(), fator = appPrefs.estiloDeRitmo.fator
        )
        callbacks.estadoTocando()
        callbacks.agendarProximoComNarrador(leitura.ritmo)
        delay(pausaSeparador.toLong())
        callbacks.aguardarRetomada()
        if (callbacks.indiceAtual() == leitura.index) callbacks.aoConcluirParagrafo()
    }

    /** Texto do parágrafo: primeiro as falas por personagem; sem elas, a voz única (ver [tocarPorVoz]). */
    private suspend fun tocarTexto(leitura: ParagrafoEmLeitura, inicioFrase: Int, texto: String) {
        sequencia.trechoInicial = iniciarNaFrase(
            texto, inicioFrase, reproducaoPorFalantes.planoMultiVoz(leitura.index, leitura.vozNarrador)
        )
        val paragraphText = sequencia.trechoInicial.texto
        val voicePlan = sequencia.trechoInicial.falas
        if (voicePlan != null) {
            prefetchParagrafos.cancelar()
            if (usaPipelineDeOracoes(leitura.motorEfetivoNarrador)) {
                antecipacao.prepararParaTocar(leitura.index, leitura.vozNarrador, leitura.ritmo)
            }
            reproducaoPorFalantes.tocar(
                PedidoPorFalantes(
                    segments = voicePlan,
                    paragraphText = paragraphText,
                    narratorVoice = leitura.vozNarrador,
                    fallbackEngine = leitura.motorEfetivoNarrador,
                    ritmo = leitura.ritmo,
                    speedVal = leitura.speedVal,
                    paragraphIndex = leitura.index
                )
            )
        } else {
            tocarPorVoz(leitura, paragraphText)
        }
    }

    /** Voz única (ou a do personagem): orações em pipeline quando o motor pede, senão o parágrafo inteiro. */
    private suspend fun tocarPorVoz(leitura: ParagrafoEmLeitura, paragraphText: String) {
        val index = leitura.index
        val vozPersonagem = reproducaoPorFalantes.vozUnicaDePersonagem(index, leitura.vozNarrador)
        val perfilPersonagem = reproducaoPorFalantes.perfilUnicoDePersonagem(index, leitura.vozNarrador)
        val ehVozDePersonagem = vozPersonagem != null || perfilPersonagem != null
        val voz = vozPersonagem ?: leitura.vozNarrador
        val motorEfetivo = VoiceCatalog.effectiveEngine(voz, leitura.motorNarrador)
        if (leitura.automatico) {
            prefetchParagrafos.concluirNaVirada(index, motorEfetivo, voz, leitura.ritmo, paragraphText)
        }
        val synthesizer = callbacks.sintetizadorPara(motorEfetivo)

        // O handoff pode ainda estar sintetizando quando o áudio anterior acaba.
        // Consome esse lote antes de consultar os caches, sem duplicar a síntese
        // nem cancelar a segunda oração ao disparar o handoff seguinte.
        if (usaPipelineDeOracoes(motorEfetivo)) {
            antecipacao.prepararParaTocar(index, leitura.vozNarrador, leitura.ritmo)
        }

        // Toca o parágrafo como sequência de orações sintetizadas em pipeline (a
        // seguinte sintetiza enquanto a atual toca) em vez de esperar o parágrafo
        // inteiro. Kokoro (RTF > 1) precisa disso pra não ficar em silêncio por
        // dezenas de segundos entre blocos; Supertonic (RTF ~0,57, mais rápido que
        // tempo real) não tem esse déficit, mas o pedido do usuário é a narração
        // contínua por frase (com as pausas naturais entre elas)
        // em vez de blocos de parágrafo inteiro. Orações muito curtas são agrupadas
        // na seguinte (rajada de unidades minúsculas deixava o pipeline sem áudio
        // pronto — silêncio a cada ponto final).
        val oracoes = if (usaPipelineDeOracoes(motorEfetivo)) {
            oracoesDoParagrafo(paragraphText, voz)
        } else {
            emptyList()
        }
        if (oracoes.size > 1) {
            aproveitarOracoesProntas(leitura, voz, oracoes)
            reproducaoPorOracoes.tocar(
                PedidoPorOracoes(
                    oracoes = oracoes,
                    paragraphText = paragraphText,
                    voz = voz,
                    ritmo = leitura.ritmo,
                    speedVal = leitura.speedVal,
                    synthesizer = synthesizer,
                    velocidadeDaReserva = leitura.speedVal * callbacks.multiplicadorVelocidade(),
                    aplicarTomDasFalas = !ehVozDePersonagem,
                    perfilVozPersonagem = perfilPersonagem
                )
            )
            return
        }

        reproducaoDeParagrafoInteiro.tocar(
            PedidoDeParagrafoInteiro(
                index = index,
                paragraphText = paragraphText,
                voz = voz,
                vozNarrador = leitura.vozNarrador,
                ritmo = leitura.ritmo,
                speedVal = leitura.speedVal,
                motorEfetivo = motorEfetivo,
                motorEfetivoNarrador = leitura.motorEfetivoNarrador,
                synthesizer = synthesizer,
                ehVozDePersonagem = ehVozDePersonagem,
                perfilPersonagem = perfilPersonagem
            )
        )
    }

    /** Põe no cache da sequência as duas primeiras orações, se a antecipação já as deixou prontas. */
    private suspend fun aproveitarOracoesProntas(leitura: ParagrafoEmLeitura, voz: String, oracoes: List<OracaoGuia>) {
        // Consome a 1ª oração pré-sintetizada durante o parágrafo ANTERIOR (se a
        // voz/ritmo/texto ainda conferem) — a virada de parágrafo não espera síntese.
        val index = leitura.index
        val primeiro = oracoes.first()
        antecipacao.consumirPrimeiraOracao(index, voz, leitura.ritmo, primeiro.textoParaSintese)?.let {
            reproducaoPorOracoes.registrarCache(0, it)
            Log.d(TAG, "Usando 1ª oração pré-sintetizada do parágrafo $index")
        }
        val segundo = oracoes.getOrNull(1)
        antecipacao.consumirSegundaOracao(index, voz, leitura.ritmo, segundo?.textoParaSintese)?.let {
            reproducaoPorOracoes.registrarCache(1, it)
            Log.d(TAG, "Usando 2ª oração pré-sintetizada do parágrafo $index")
        }
    }
}
