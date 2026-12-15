package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.lerCabecalhoWav
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * "Acabamento do áudio": na leitura guiada é sempre ligado; na conversão segue a preferência.
 * Cada trecho sintetizado por um motor local sai com o
 * mesmo volume médio, e, na leitura guiada, sem o silêncio que o motor deixa nas bordas (as pausas da leitura já
 * são inseridas pelo app). Só trata WAV PCM de 16 bits; qualquer outro arquivo fica como veio.
 *
 * Na geração do audiobook só o volume é igualado: sem FFmpeg no aparelho, o silêncio das bordas é o que separa
 * um bloco do outro no arquivo final.
 *
 * O volume não é mais achatado por completo: cada voz guarda uma referência do seu volume típico, e o trecho
 * que o motor gerou mais alto (um grito, uma exclamação) ou mais baixo (um sussurro) que essa referência
 * mantém parte dessa diferença. Antes todo trecho saía no mesmo volume, o que tirava a emoção da fala.
 */
object AcabamentoAudio {

    /** O que fazer com o trecho. O sufixo entra na chave do cache, para não misturar com o áudio cru. */
    enum class Modo(val sufixo: String) {
        NENHUM(""),
        VOLUME("-vol2"),
        COMPLETO("-acab3")
    }

    /** Volume médio alvo: cerca de -20 dBFS. */
    private const val RMS_ALVO = 3_300.0
    private const val GANHO_MIN = 0.5
    private const val GANHO_MAX = 3.0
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
    /** O pico depois do ganho não passa de ~-0,5 dBFS. */
    private const val PICO_MAX = 31_000.0
    /** Abaixo disto (em amplitude) é silêncio; ou 1/40 do pico, o que for maior. */
    private const val LIMIAR_SILENCIO_MIN = 120
    private const val FRACAO_DO_PICO = 40
    /**
     * Folga mantida antes da primeira e depois da última fala (respiração, fim de sílaba). No início ela também
     * absorve a partida do player (rampa de volume, ajuste de velocidade/tom), que com 30 ms caía na 1ª sílaba.
     */
    private const val MARGEM_INICIO_MS = 60
    private const val MARGEM_FIM_MS = 80
    /** Rampa nas bordas do corte: cortar no meio de um som deixava um estalo. */
    private const val RAMPA_MS = 5
    private const val MS_POR_SEGUNDO = 1_000
    private const val BYTES_POR_AMOSTRA = 2
    private const val TAMANHO_CABECALHO = 44
    private const val BITS = 16
    private const val FORMATO_PCM: Short = 1
    private const val TAMANHO_FMT = 16
    private const val RIFF_SEM_DADOS = 36

    /** Na leitura guiada o acabamento é sempre ligado (padrão fixo; o Ajustes deixou de oferecer a escolha). */
    fun modoNaLeitura(): Modo = Modo.COMPLETO

    fun modoNaConversao(context: Context): Modo =
        if (ligado(context)) Modo.VOLUME else Modo.NENHUM

    private fun ligado(context: Context): Boolean =
        runCatching { AppPrefs(context).acabamentoAudio }.getOrDefault(false)

    /**
     * Aplica [modo] ao [arquivo] no lugar. Falha ou formato não tratado: o arquivo fica como estava.
     * Com [voz], o trecho mantém parte do contraste de volume em relação ao volume típico dessa voz.
     */
    fun aplicar(arquivo: File, modo: Modo, voz: String? = null) {
        if (modo == Modo.NENHUM) return
        runCatching {
            lerPcm(arquivo)?.let { (amostras, canais, taxa) ->
                val aparado = if (modo == Modo.COMPLETO) aparar(amostras, canais, taxa) else amostras
                if (aparado.isNotEmpty()) {
                    val alvo = voz?.let { alvoDaVoz(it, aparado, canais, taxa) } ?: RMS_ALVO
                    gravarPcm(arquivo, igualarVolume(aparado, alvo), canais, taxa)
                }
            }
        }
    }

    /** Alvo de volume do trecho com o contraste da [voz], e atualiza a referência dela. */
    private fun alvoDaVoz(voz: String, amostras: ShortArray, canais: Int, taxa: Int): Double {
        val rms = rmsDe(amostras)
        if (rms < 1.0) return RMS_ALVO
        val db = emDb(rms)
        val duracaoMs = if (canais > 0 && taxa > 0) amostras.size.toLong() * MS_POR_SEGUNDO / (canais * taxa) else 0L
        var alvo = RMS_ALVO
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
    internal fun alvoComContraste(db: Double, referencia: Double?): Double {
        val alvoDb = emDb(RMS_ALVO)
        if (referencia == null) return alvoDb
        return alvoDb + (FATOR_CONTRASTE * (db - referencia)).coerceIn(-DESVIO_MAX_DB, DESVIO_MAX_DB)
    }

    /** Média móvel do volume típico da voz; um trecho fora da curva conta só até [SALTO_MAX_REFERENCIA_DB]. */
    internal fun novaReferencia(anterior: Double?, db: Double): Double {
        if (anterior == null) return db
        val limitado = db.coerceIn(anterior - SALTO_MAX_REFERENCIA_DB, anterior + SALTO_MAX_REFERENCIA_DB)
        return anterior + PESO_REFERENCIA * (limitado - anterior)
    }

    internal fun emDb(rms: Double): Double = ESCALA_DB * log10(rms / Short.MAX_VALUE)

    internal fun deDb(db: Double): Double = Short.MAX_VALUE * BASE_DB.pow(db / ESCALA_DB)

    private fun rmsDe(amostras: ShortArray): Double {
        if (amostras.isEmpty()) return 0.0
        var soma = 0.0
        for (a in amostras) soma += a.toDouble() * a
        return sqrt(soma / amostras.size)
    }

    /** Tira o silêncio das bordas, mantendo uma folga curta. Sem fala detectada, devolve o original. */
    internal fun aparar(amostras: ShortArray, canais: Int, taxa: Int): ShortArray {
        val pico = amostras.maxOfOrNull { abs(it.toInt()) } ?: 0
        val limiar = maxOf(LIMIAR_SILENCIO_MIN, pico / FRACAO_DO_PICO)
        val primeira = amostras.indexOfFirst { abs(it.toInt()) > limiar }
        if (primeira < 0 || canais <= 0 || taxa <= 0) return amostras
        val ultima = amostras.indexOfLast { abs(it.toInt()) > limiar }
        val margemInicio = taxa * canais * MARGEM_INICIO_MS / MS_POR_SEGUNDO
        val margemFim = taxa * canais * MARGEM_FIM_MS / MS_POR_SEGUNDO
        // Corta em fronteira de quadro (todas as amostras de um instante juntas).
        val inicio = (primeira - margemInicio).coerceAtLeast(0).let { it - it % canais }
        val fim = (ultima + 1 + margemFim).coerceAtMost(amostras.size).let { it - it % canais }
        if (fim <= inicio) return amostras
        val aparado = amostras.copyOfRange(inicio, fim)
        aplicarRampas(aparado, canais, taxa * RAMPA_MS / MS_POR_SEGUNDO)
        return aparado
    }

    /** Sobe de 0 nos primeiros [quadros] quadros e desce a 0 nos últimos. */
    private fun aplicarRampas(amostras: ShortArray, canais: Int, quadros: Int) {
        val total = amostras.size / canais
        val n = minOf(quadros, total / 2)
        for (q in 0 until n) {
            val ganho = q.toDouble() / n
            for (c in 0 until canais) {
                val ini = q * canais + c
                val fim = (total - 1 - q) * canais + c
                amostras[ini] = (amostras[ini] * ganho).toInt().toShort()
                amostras[fim] = (amostras[fim] * ganho).toInt().toShort()
            }
        }
    }

    /** Leva o volume médio a [rmsAlvo], sem passar do pico máximo e sem ganhos extremos. */
    internal fun igualarVolume(amostras: ShortArray, rmsAlvo: Double = RMS_ALVO): ShortArray {
        var soma = 0.0
        var pico = 0
        for (a in amostras) {
            val v = a.toInt()
            soma += v.toDouble() * v
            pico = maxOf(pico, abs(v))
        }
        val rms = if (amostras.isEmpty()) 0.0 else sqrt(soma / amostras.size)
        if (rms < 1.0 || pico == 0) return amostras
        val ganho = (rmsAlvo / rms).coerceIn(GANHO_MIN, GANHO_MAX).coerceAtMost(PICO_MAX / pico)
        return ShortArray(amostras.size) { i ->
            (amostras[i] * ganho).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun lerPcm(arquivo: File): Triple<ShortArray, Int, Int>? =
        RandomAccessFile(arquivo, "r").use { raf ->
            val cab = lerCabecalhoWav(raf)?.takeIf { it.comprimivel } ?: return null
            val bytes = ByteArray(cab.tamanhoDados.toInt() - cab.tamanhoDados.toInt() % BYTES_POR_AMOSTRA)
            raf.seek(cab.offsetDados)
            raf.readFully(bytes)
            val amostras = ShortArray(bytes.size / BYTES_POR_AMOSTRA)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(amostras)
            Triple(amostras, cab.canais, cab.taxa)
        }

    private fun gravarPcm(arquivo: File, amostras: ShortArray, canais: Int, taxa: Int) {
        val dados = amostras.size * BYTES_POR_AMOSTRA
        val buffer = ByteBuffer.allocate(TAMANHO_CABECALHO + dados).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(RIFF_SEM_DADOS + dados)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(TAMANHO_FMT)
        buffer.putShort(FORMATO_PCM).putShort(canais.toShort()).putInt(taxa)
        buffer.putInt(taxa * canais * BYTES_POR_AMOSTRA).putShort((canais * BYTES_POR_AMOSTRA).toShort())
        buffer.putShort(BITS.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII)).putInt(dados)
        amostras.forEach { buffer.putShort(it) }
        val temporario = File(arquivo.parentFile, arquivo.name + ".acab")
        temporario.writeBytes(buffer.array())
        if (!temporario.renameTo(arquivo)) {
            temporario.copyTo(arquivo, overwrite = true)
            temporario.delete()
        }
    }
}
