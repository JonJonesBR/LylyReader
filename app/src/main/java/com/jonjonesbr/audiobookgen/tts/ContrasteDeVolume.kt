package com.jonjonesbr.audiobookgen.tts

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Contraste de volume do [AcabamentoAudio]: cada voz guarda uma referência do seu volume típico, e o trecho
 * que o motor gerou mais alto (um grito, uma exclamação) ou mais baixo (um sussurro) que essa referência
 * mantém parte dessa diferença, em vez de sair no mesmo volume de todos os outros.
 */
internal object ContrasteDeVolume {

    /** Parte da diferença de volume em relação à referência da voz que o trecho mantém (0 = tudo igual). */
    private const val FATOR_CONTRASTE = 0.5
    /** Quanto o trecho pode ficar acima ou abaixo do alvo, em dB, por causa do contraste. */
    private const val DESVIO_MAX_DB = 4.0
    /** Peso de cada trecho novo na referência da voz (média móvel). */
    private const val PESO_REFERENCIA = 0.2
    /** Trechos mais curtos que isto não mexem na referência (uma palavra solta engana a média). */
    private const val DURACAO_MIN_REFERENCIA_MS = 400
    /** Um trecho muito fora da curva entra na referência limitado a esta distância, em dB. */
    private const val SALTO_MAX_REFERENCIA_DB = 12.0
    private const val ESCALA_DB = 20.0
    private const val BASE_DB = 10.0
    /** Referência de volume típico por voz, só na memória (some quando o app fecha). */
    private val referencias = ConcurrentHashMap<String, Double>()

    /** Alvo de volume (RMS) do trecho com o contraste da [voz], e atualiza a referência dela. */
    fun alvo(voz: String, amostras: ShortArray, canais: Int, taxa: Int): Double {
        val rms = rmsDe(amostras)
        if (rms < 1.0) return AcabamentoAudio.RMS_ALVO
        val db = emDb(rms)
        val duracaoMs = if (canais > 0 && taxa > 0) {
            amostras.size.toLong() * AcabamentoAudio.MS_POR_SEGUNDO / (canais * taxa)
        } else {
            0L
        }
        var alvo = AcabamentoAudio.RMS_ALVO
        referencias.compute(voz) { _, anterior ->
            alvo = deDb(alvoComContraste(db, anterior))
            if (duracaoMs >= DURACAO_MIN_REFERENCIA_MS) novaReferencia(anterior, db) else anterior
        }
        return alvo
    }

    /**
     * Volume alvo (dBFS) de um trecho com volume [db], dada a [referencia] da voz. Sem referência (primeiro
     * trecho da voz), vai direto ao alvo; com ela, mantém [FATOR_CONTRASTE] da diferença, até [DESVIO_MAX_DB].
     */
    fun alvoComContraste(db: Double, referencia: Double?): Double {
        val alvoDb = emDb(AcabamentoAudio.RMS_ALVO)
        if (referencia == null) return alvoDb
        return alvoDb + (FATOR_CONTRASTE * (db - referencia)).coerceIn(-DESVIO_MAX_DB, DESVIO_MAX_DB)
    }

    /** Média móvel do volume típico da voz; um trecho fora da curva conta só até [SALTO_MAX_REFERENCIA_DB]. */
    fun novaReferencia(anterior: Double?, db: Double): Double {
        if (anterior == null) return db
        val limitado = db.coerceIn(anterior - SALTO_MAX_REFERENCIA_DB, anterior + SALTO_MAX_REFERENCIA_DB)
        return anterior + PESO_REFERENCIA * (limitado - anterior)
    }

    fun emDb(rms: Double): Double = ESCALA_DB * log10(rms / Short.MAX_VALUE)

    fun deDb(db: Double): Double = Short.MAX_VALUE * BASE_DB.pow(db / ESCALA_DB)

    private fun rmsDe(amostras: ShortArray): Double {
        if (amostras.isEmpty()) return 0.0
        var soma = 0.0
        for (a in amostras) soma += a.toDouble() * a
        return sqrt(soma / amostras.size)
    }
}
