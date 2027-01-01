package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.lerCabecalhoWav
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

private const val BYTES_POR_AMOSTRA = 2
private const val TAMANHO_CABECALHO = 44

/**
 * "Acabamento do áudio": na leitura guiada é sempre ligado; na conversão segue a preferência.
 * Cada trecho sintetizado por um motor local sai com o
 * mesmo volume médio, e, na leitura guiada, sem o silêncio que o motor deixa nas bordas (as pausas da leitura já
 * são inseridas pelo app). Só trata WAV PCM de 16 bits; qualquer outro arquivo fica como veio.
 *
 * Na geração do audiobook só o volume é igualado: sem FFmpeg no aparelho, o silêncio das bordas é o que separa
 * um bloco do outro no arquivo final.
 *
 * O volume não é mais achatado por completo: [ContrasteDeVolume] guarda o volume típico de cada voz, e o
 * trecho mais alto ou mais baixo que ele mantém parte dessa diferença, para não tirar a emoção da fala.
 */
object AcabamentoAudio {

    /** O que fazer com o trecho. O sufixo entra na chave do cache, para não misturar com o áudio cru. */
    enum class Modo(val sufixo: String) {
        NENHUM(""),
        VOLUME("-vol2"),
        COMPLETO("-acab3")
    }

    /** Volume médio alvo: cerca de -20 dBFS. */
    internal const val RMS_ALVO = 3_300.0
    private const val GANHO_MIN = 0.5
    private const val GANHO_MAX = 3.0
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
    internal const val MS_POR_SEGUNDO = 1_000
    private const val BLOCO_PCM_BYTES = 64 * 1024
    private const val BITS = 16
    private const val FORMATO_PCM: Short = 1
    private const val TAMANHO_FMT = 16
    private const val RIFF_SEM_DADOS = 36
    private const val TOLERANCIA_GANHO = 1e-4
    private val RIFF_BYTES = "RIFF".toByteArray(Charsets.US_ASCII)
    private val WAVE_BYTES = "WAVE".toByteArray(Charsets.US_ASCII)
    private val FMT_BYTES = "fmt ".toByteArray(Charsets.US_ASCII)
    private val DATA_BYTES = "data".toByteArray(Charsets.US_ASCII)

    /** Na leitura guiada o acabamento é sempre ligado (padrão fixo; o Ajustes deixou de oferecer a escolha). */
    fun modoNaLeitura(): Modo = Modo.COMPLETO

    fun modoNaConversao(context: Context): Modo {
        val ligado = runCatching { AppPrefs(context).acabamentoAudio }.getOrDefault(false)
        return if (ligado) Modo.VOLUME else Modo.NENHUM
    }

    /**
     * Aplica [modo] ao [arquivo] no lugar. Falha ou formato não tratado: o arquivo fica como estava.
     * Com [voz], o trecho mantém parte do contraste de volume em relação ao volume típico dessa voz.
     */
    fun aplicar(arquivo: File, modo: Modo, voz: String? = null) {
        aplicarPara(arquivo, arquivo, modo, voz)
    }

    /**
     * Lê PCM de [origem], aplica [modo] e grava diretamente em [destino], evitando cópia intermediária
     * e arquivo `.acab` quando [origem] e [destino] são distintos. Devolve `true` se gravou em [destino];
     * `false` para [Modo.NENHUM], arquivo não-WAV ou erro (o chamador pode copiar [origem] como veio).
     */
    fun aplicarPara(origem: File, destino: File, modo: Modo, voz: String? = null): Boolean {
        if (modo == Modo.NENHUM) return false
        return runCatching { processarArquivo(origem, destino, modo, voz) }.getOrDefault(false)
    }

    private fun processarArquivo(origem: File, destino: File, modo: Modo, voz: String?): Boolean {
        val audio = lerPcm(origem) ?: return false
        val (amostras, canais, taxa) = audio
        val faixa = if (modo == Modo.COMPLETO) faixaComRampas(amostras, canais, taxa) else amostras.indices
        val temAudio = !faixa.isEmpty()
        if (temAudio) {
            val quantidade = faixa.last - faixa.first + 1
            ajustarVolume(amostras, faixa) { rms ->
                voz?.let { ContrasteDeVolume.alvo(it, rms, quantidade, canais, taxa) } ?: RMS_ALVO
            }
            gravarPcm(destino, audio, faixa, atomico = origem == destino)
        }
        return temAudio
    }

    internal fun aparar(amostras: ShortArray, canais: Int, taxa: Int): ShortArray =
        amostras.copyOf().let { it.sliceArray(faixaComRampas(it, canais, taxa)) }

    private fun picoAbsoluto(amostras: ShortArray): Int {
        var pico = 0
        for (i in amostras.indices) {
            val a = abs(amostras[i].toInt())
            if (a > pico) pico = a
        }
        return pico
    }

    private fun primeiroAcima(amostras: ShortArray, limiar: Int): Int {
        for (i in amostras.indices) {
            if (abs(amostras[i].toInt()) > limiar) return i
        }
        return -1
    }

    /** Tira o silêncio das bordas e aplica rampas nas extremidades da faixa mantida. */
    private fun faixaComRampas(amostras: ShortArray, canais: Int, taxa: Int): IntRange {
        val limiar = maxOf(LIMIAR_SILENCIO_MIN, picoAbsoluto(amostras) / FRACAO_DO_PICO)
        val primeira = if (canais > 0 && taxa > 0) primeiroAcima(amostras, limiar) else -1
        if (primeira < 0) return amostras.indices
        var ultima = amostras.size - 1
        while (ultima > primeira && abs(amostras[ultima].toInt()) <= limiar) {
            ultima--
        }
        val margemInicio = taxa * canais * MARGEM_INICIO_MS / MS_POR_SEGUNDO
        val margemFim = taxa * canais * MARGEM_FIM_MS / MS_POR_SEGUNDO
        // Corta em fronteira de quadro (todas as amostras de um instante juntas).
        val inicio = (primeira - margemInicio).coerceAtLeast(0).let { it - it % canais }
        val fim = (ultima + 1 + margemFim).coerceAtMost(amostras.size).let { it - it % canais }
        return if (fim <= inicio) {
            amostras.indices
        } else {
            val faixa = inicio until fim
            aplicarRampas(amostras, faixa, canais, taxa * RAMPA_MS / MS_POR_SEGUNDO)
            faixa
        }
    }

    /** Sobe de 0 nos primeiros [quadros] quadros e desce a 0 nos últimos. */
    private fun aplicarRampas(amostras: ShortArray, faixa: IntRange, canais: Int, quadros: Int) {
        val total = (faixa.last - faixa.first + 1) / canais
        val n = minOf(quadros, total / 2)
        for (q in 0 until n) {
            val ganho = q.toDouble() / n
            for (c in 0 until canais) {
                val ini = faixa.first + q * canais + c
                val fim = faixa.first + (total - 1 - q) * canais + c
                amostras[ini] = (amostras[ini] * ganho).toInt().toShort()
                amostras[fim] = (amostras[fim] * ganho).toInt().toShort()
            }
        }
    }

    /** Leva o volume médio a [rmsAlvo], sem passar do pico máximo e sem ganhos extremos. */
    internal fun igualarVolume(amostras: ShortArray, rmsAlvo: Double = RMS_ALVO): ShortArray =
        amostras.copyOf().also { ajustarVolume(it, it.indices) { rmsAlvo } }

    private inline fun ajustarVolume(amostras: ShortArray, faixa: IntRange, alvo: (Double) -> Double) {
        var soma = 0.0
        var pico = 0
        for (i in faixa) {
            val v = amostras[i].toInt()
            soma += v.toDouble() * v
            pico = maxOf(pico, abs(v))
        }
        val rms = if (faixa.isEmpty()) 0.0 else sqrt(soma / (faixa.last - faixa.first + 1))
        if (rms < 1.0 || pico == 0) return
        val ganho = (alvo(rms) / rms).coerceIn(GANHO_MIN, GANHO_MAX).coerceAtMost(PICO_MAX / pico)
        if (abs(ganho - 1.0) < TOLERANCIA_GANHO) return
        for (i in faixa) {
            amostras[i] = (amostras[i] * ganho).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    // A análise precisa das amostras, mas a conversão little-endian só precisa de um bloco por vez.
    private data class AudioPcm(val amostras: ShortArray, val canais: Int, val taxa: Int, val buffer: ByteBuffer)

    private fun lerPcm(arquivo: File): AudioPcm? =
        RandomAccessFile(arquivo, "r").use { raf ->
            val cab = lerCabecalhoWav(raf)?.takeIf { it.comprimivel } ?: return null
            require(cab.tamanhoDados <= Int.MAX_VALUE - RIFF_SEM_DADOS)
            val dados = cab.tamanhoDados.toInt()
            val amostras = ShortArray(dados / BYTES_POR_AMOSTRA)
            val buffer = ByteBuffer.allocate(TAMANHO_CABECALHO + minOf(dados, BLOCO_PCM_BYTES))
                .order(ByteOrder.LITTLE_ENDIAN)
            buffer.position(TAMANHO_CABECALHO)
            val pcm = buffer.asShortBuffer()
            raf.seek(cab.offsetDados)
            var inicio = 0
            while (inicio < amostras.size) {
                val n = minOf(amostras.size - inicio, pcm.capacity())
                raf.readFully(buffer.array(), TAMANHO_CABECALHO, n * BYTES_POR_AMOSTRA)
                pcm.rewind()
                pcm.get(amostras, inicio, n)
                inicio += n
            }
            AudioPcm(amostras, cab.canais, cab.taxa, buffer)
        }

    private fun gravarPcm(arquivo: File, audio: AudioPcm, faixa: IntRange, atomico: Boolean) {
        val (amostras, canais, taxa) = audio
        val buffer = audio.buffer
        val dados = (faixa.last - faixa.first + 1) * BYTES_POR_AMOSTRA
        buffer.rewind()
        buffer.put(RIFF_BYTES).putInt(RIFF_SEM_DADOS + dados)
        buffer.put(WAVE_BYTES)
        buffer.put(FMT_BYTES).putInt(TAMANHO_FMT)
        buffer.putShort(FORMATO_PCM).putShort(canais.toShort()).putInt(taxa)
        buffer.putInt(taxa * canais * BYTES_POR_AMOSTRA).putShort((canais * BYTES_POR_AMOSTRA).toShort())
        buffer.putShort(BITS.toShort())
        buffer.put(DATA_BYTES).putInt(dados)
        val pcm = buffer.asShortBuffer()
        if (!atomico) {
            escreverAmostras(arquivo, buffer, pcm, amostras, faixa)
            return
        }
        val temporario = File(arquivo.parentFile, arquivo.name + ".acab")
        var publicado = false
        try {
            escreverAmostras(temporario, buffer, pcm, amostras, faixa)
            publicado = temporario.renameTo(arquivo)
            if (!publicado) temporario.copyTo(arquivo, overwrite = true)
        } finally {
            if (!publicado) temporario.delete()
        }
    }
}

private fun escreverAmostras(
    arquivo: File, buffer: ByteBuffer, pcm: java.nio.ShortBuffer, amostras: ShortArray, faixa: IntRange
) {
    arquivo.outputStream().use { saida ->
        var inicio = faixa.first
        while (inicio <= faixa.last) {
            val n = minOf(faixa.last - inicio + 1, pcm.capacity())
            pcm.rewind()
            pcm.put(amostras, inicio, n)
            val de = if (inicio == faixa.first) 0 else TAMANHO_CABECALHO
            saida.write(buffer.array(), de, TAMANHO_CABECALHO + n * BYTES_POR_AMOSTRA - de)
            inicio += n
        }
    }
}
