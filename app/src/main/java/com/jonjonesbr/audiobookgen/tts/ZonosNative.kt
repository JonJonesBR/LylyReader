package com.jonjonesbr.audiobookgen.tts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Ponte JNI do ZONOS3-Mini (`zonos_jni.cpp`). Erro nativo chega como IllegalStateException. */
internal object ZonosJni {
    init {
        System.loadLibrary("zonos_jni")
    }

    external fun supported(): Boolean
    external fun convert(origem: ByteArray, destino: ByteArray)
    external fun open(linguagem: ByteArray, decodificador: ByteArray, linhas: Int): Long
    external fun speak(motor: Long, texto: ByteArray, idioma: ByteArray, voz: FloatArray, semente: Int): FloatArray
    external fun close(motor: Long)
}

private const val MEMORIA_MINIMA_KB = 5_000_000L
private val REGEX_MEMTOTAL = Regex("""MemTotal:\s+(\d+)\s*kB""")

/** Aparelhos vendidos com 6 GB têm cerca de 5,7 milhões de kB em `MemTotal`. Sem a linha, não atende. */
internal fun memoriaServe(meminfo: String): Boolean {
    val kb = REGEX_MEMTOTAL.find(meminfo)?.groupValues?.get(1)?.toLongOrNull() ?: return false
    return kb >= MEMORIA_MINIMA_KB
}

/** Processador com ARMv8.2 (dotprod e fp16) e memória suficiente. Fora disso o pacote some das listas. */
internal object ZonosCompatibilidade {
    val suportado: Boolean by lazy {
        // A memória primeiro: em aparelho sem memória, a biblioteca nativa nem carrega no processo principal.
        memoriaServe(runCatching { File("/proc/meminfo").readText() }.getOrDefault("")) &&
            runCatching { ZonosJni.supported() }.getOrDefault(false)
    }

    /** Versão suspensa para evitar leitura de `/proc/meminfo` e carga de JNI na thread principal. */
    suspend fun verificar(): Boolean = withContext(Dispatchers.IO) { suportado }
}

private const val LIMITE_TRECHO_ZONOS = 480
private const val MINIMO_CORTE_PONTUACAO = 120
private const val FIM_DE_FRASE = ".!?…"
private const val PAUSAS_DA_FRASE = ";:,"
private const val PAUSA_ENTRE_TRECHOS_MS = 150
private const val MS_POR_SEGUNDO = 1_000
private const val FECHAMENTOS = "\"'”’»)]"
private const val SEMENTE = 1
private const val SEMENTE_RESERVA = 2
private const val LINHAS_MAXIMAS = 4

/** Último sinal de pontuação antes dos fechamentos (aspas e parênteses) e dos espaços finais; ' ' se não houver. */
private fun ultimoSinal(trecho: String): Char =
    trecho.trimEnd { it.isWhitespace() || it in FECHAMENTOS }.lastOrNull() ?: ' '

/** Maior corte em espaço, até o limite, logo depois de um dos [sinais]; só a partir de [MINIMO_CORTE_PONTUACAO]. */
private fun corteDepoisDe(texto: String, sinais: String): Int? =
    (LIMITE_TRECHO_ZONOS downTo MINIMO_CORTE_PONTUACAO).firstOrNull { corte ->
        texto[corte].isWhitespace() && ultimoSinal(texto.substring(0, corte)) in sinais
    }

/**
 * Ponto de corte do texto mais longo que [LIMITE_TRECHO_ZONOS]: o índice onde começa o próximo trecho.
 * Prefere fim de frase, depois `;`, `:` ou `,`, depois espaço, e por último o limite, sem separar par substituto.
 */
private fun pontoDeCorte(texto: String): Int =
    corteDepoisDe(texto, FIM_DE_FRASE)
        ?: corteDepoisDe(texto, PAUSAS_DA_FRASE)
        ?: (LIMITE_TRECHO_ZONOS downTo 1).firstOrNull { texto[it].isWhitespace() }
        ?: if (texto[LIMITE_TRECHO_ZONOS - 1].isHighSurrogate()) LIMITE_TRECHO_ZONOS - 1 else LIMITE_TRECHO_ZONOS

/** Parte o texto em trechos de até 480 caracteres, sem perder nenhuma palavra. Texto vazio vira lista vazia. */
internal fun trechosZonos(texto: String): List<String> {
    val trechos = mutableListOf<String>()
    var restante = texto.trimStart()
    while (restante.isNotEmpty()) {
        if (restante.length <= LIMITE_TRECHO_ZONOS) {
            trechos += restante.trimEnd()
            break
        }
        val corte = pontoDeCorte(restante)
        trechos += restante.substring(0, corte).trimEnd()
        restante = restante.substring(corte).trimStart()
    }
    return trechos
}

/** Um áudio volta como está; vários ganham [PAUSA_ENTRE_TRECHOS_MS] de silêncio entre eles. */
internal fun juntarTrechosZonos(audios: List<FloatArray>): FloatArray {
    if (audios.size <= 1) return audios.firstOrNull() ?: FloatArray(0)
    val silencio = PAUSA_ENTRE_TRECHOS_MS * ZonosVozes.SAMPLE_RATE / MS_POR_SEGUNDO
    val saida = FloatArray(audios.sumOf { it.size } + silencio * (audios.size - 1))
    var pos = 0
    audios.forEachIndexed { idx, parte ->
        parte.copyInto(saida, pos)
        pos += parte.size
        if (idx < audios.lastIndex) pos += silencio
    }
    return saida
}

/**
 * Sintetiza e grava os [trechos] em fluxo direto para [destino], sem concatenar todos os
 * FloatArrays em RAM. Devolve `false` se nenhum trecho produziu áudio.
 */
internal fun gravarTrechosZonos(
    trechos: List<String>,
    destino: File,
    falarTrecho: (String) -> FloatArray,
): Boolean = when (trechos.size) {
    0 -> false
    1 -> {
        val pcm = falarTrecho(trechos[0])
        if (pcm.isNotEmpty()) escreverWav16BitMono(pcm, ZonosVozes.SAMPLE_RATE, destino)
        pcm.isNotEmpty()
    }
    else -> gravarVariosTrechosZonos(trechos, destino, falarTrecho)
}

private fun gravarVariosTrechosZonos(
    trechos: List<String>,
    destino: File,
    falarTrecho: (String) -> FloatArray,
): Boolean {
    val silencio = PAUSA_ENTRE_TRECHOS_MS * ZonosVozes.SAMPLE_RATE / MS_POR_SEGUNDO
    val temFala = try {
        GravadorWavMono(destino, ZonosVozes.SAMPLE_RATE).use { gravador ->
            escreverTrechosZonos(gravador, trechos, silencio, falarTrecho)
        }
    } catch (@Suppress("TooGenericExceptionCaught") t: Throwable) {
        destino.delete()
        throw t
    }
    if (!temFala) destino.delete()
    return temFala
}

private fun escreverTrechosZonos(
    gravador: GravadorWavMono,
    trechos: List<String>,
    silencio: Int,
    falarTrecho: (String) -> FloatArray,
): Boolean {
    var temFala = false
    for (trecho in trechos) {
        val pcm = falarTrecho(trecho)
        if (pcm.isEmpty()) continue
        if (temFala) gravador.escreverSilencio(silencio)
        temFala = true
        gravador.escrever(pcm)
    }
    if (temFala) gravador.finalizar()
    return temFala
}

/** Acesso ao motor nativo pelo serviço isolado `:zonos`. O motor é aberto uma vez e fechado em [close]. */
internal class ZonosNative(pasta: File) : AutoCloseable {
    private var motor: Long = ZonosJni.open(
        File(pasta, "linguagem.gguf").absolutePath.toByteArray(),
        File(pasta, "decodificador.gguf").absolutePath.toByteArray(),
        Runtime.getRuntime().availableProcessors().coerceIn(1, LINHAS_MAXIMAS),
    ).also { check(it != 0L) { "ZONOS3-Mini não abriu os pesos" } }

    fun synthesize(texto: String, idioma: String, voz: FloatArray): FloatArray {
        check(motor != 0L) { "ZONOS3-Mini já foi fechado" }
        val partes = trechosZonos(texto).map { falar(it, idioma, voz) }
        return juntarTrechosZonos(partes)
    }

    /** Sintetiza e grava diretamente em [destino], sem acumular todos os trechos na RAM. */
    fun sintetizarParaWav(texto: String, idioma: String, voz: FloatArray, destino: File): Boolean {
        check(motor != 0L) { "ZONOS3-Mini já foi fechado" }
        return gravarTrechosZonos(trechosZonos(texto), destino) { falar(it, idioma, voz) }
    }

    // Uma nova tentativa com outra semente, só quando o motor acusa erro (a mesma semente repete a mesma fala).
    private fun falar(trecho: String, idioma: String, voz: FloatArray): FloatArray =
        try {
            ZonosJni.speak(motor, trecho.toByteArray(), idioma.toByteArray(), voz, SEMENTE)
        } catch (_: IllegalStateException) {
            ZonosJni.speak(motor, trecho.toByteArray(), idioma.toByteArray(), voz, SEMENTE_RESERVA)
        }

    override fun close() {
        if (motor != 0L) ZonosJni.close(motor)
        motor = 0L
    }
}
