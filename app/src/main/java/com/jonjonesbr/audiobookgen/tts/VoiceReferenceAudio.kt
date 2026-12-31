package com.jonjonesbr.audiobookgen.tts

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Áudio de referência para a clonagem: grava pelo microfone ou converte um arquivo de áudio para
 * WAV 24 kHz mono (16 bits), o formato que o Pocket TTS espera. Tudo local; nada é enviado.
 */
object VoiceReferenceAudio {
    private const val TARGET_RATE = PocketCustomVoices.SAMPLE_RATE
    private const val MAX_SAMPLES = PocketCustomVoices.MAX_SECONDS * TARGET_RATE
    private const val FRAME_MS = 50
    private const val TAG = "VoiceReferenceAudio"

    data class Result(val seconds: Float)

    /** O que fazer com o retorno de `AudioRecord.read`: gravar as amostras, tentar de novo ou encerrar por erro. */
    internal enum class AcaoDaLeitura { GRAVAR, TENTAR_DE_NOVO, ENCERRAR }

    /**
     * Regra da leitura do microfone. Um código de erro (negativo, ex.: microfone tomado por uma ligação)
     * encerra a gravação; tratá-lo como "tentar de novo" deixava o laço girando sem fim.
     */
    internal fun acaoDaLeitura(n: Int): AcaoDaLeitura = when {
        n > 0 -> AcaoDaLeitura.GRAVAR
        n == 0 -> AcaoDaLeitura.TENTAR_DE_NOVO
        else -> AcaoDaLeitura.ENCERRAR
    }

    /** Decodifica qualquer áudio que o Android abra (mp3, m4a, ogg, wav, flac…) para o WAV de referência. */
    fun converterArquivo(context: Context, uri: Uri, destino: File): Result {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val faixa = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalArgumentException("O arquivo não tem áudio.")
            extractor.selectTrack(faixa)
            val formato = extractor.getTrackFormat(faixa)
            val mime = formato.getString(MediaFormat.KEY_MIME)!!
            // Taxa e canais declarados na faixa; sem eles, assume o WAV de referência (24 kHz mono).
            val taxa = if (formato.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                formato.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                TARGET_RATE
            }
            val canais = if (formato.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                formato.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                1
            }
            return decodificarESalvar(
                decodificacao = Decodificacao(
                    decodificador = decodificadorDoAndroid(MediaCodec.createDecoderByType(mime), formato),
                    fonte = fonteDoExtractor(extractor),
                    taxaInicial = taxa,
                    canaisInicial = canais
                ),
                destino = destino
            )
        } finally {
            extractor.release()
        }
    }

    /**
     * Decodifica e grava o WAV de referência. O decodificador é parado e liberado uma única vez aqui,
     * em `finally` separados, mesmo quando o laço lança no meio (codec nativo preso é limitado por processo).
     */
    internal fun decodificarESalvar(
        decodificacao: Decodificacao,
        destino: File,
        relogio: () -> Long = { SystemClock.elapsedRealtime() }
    ): Result {
        try {
            decodificacao.decodificador.iniciar()
            val audio = DecodificadorDeAudio.decodificar(decodificacao, relogio)
            val curtas = ByteBuffer.wrap(audio.pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val amostras = ShortArray(curtas.remaining()).also { curtas.get(it) }
            return salvar(mono(amostras, audio.canais), audio.taxa, destino)
        } finally {
            // Separados de propósito: um falhando não impede o outro de devolver o codec ao sistema.
            runCatching { decodificacao.decodificador.parar() }
            runCatching { decodificacao.decodificador.liberar() }
        }
    }

    private fun mono(amostras: ShortArray, canais: Int): ShortArray {
        if (canais <= 1) return amostras
        return ShortArray(amostras.size / canais) { i ->
            var soma = 0
            for (c in 0 until canais) soma += amostras[i * canais + c]
            (soma / canais).toShort()
        }
    }

    private fun reamostrar(entrada: ShortArray, de: Int, para: Int): ShortArray {
        if (de == para || entrada.isEmpty()) return entrada
        val saida = ShortArray((entrada.size.toLong() * para / de).toInt())
        val passo = de.toDouble() / para
        for (i in saida.indices) {
            val pos = i * passo
            val a = pos.toInt().coerceAtMost(entrada.size - 1)
            val b = (a + 1).coerceAtMost(entrada.size - 1)
            val frac = pos - a
            saida[i] = (entrada[a] * (1 - frac) + entrada[b] * frac).toInt().toShort()
        }
        return saida
    }

    /**
     * Devolve o trecho de [MAX_SAMPLES] com mais fala: o motor só comporta ~10 s de referência, e um
     * trecho cheio de pausas ou ruído clona pior. Pontua janelas deslizantes (passo de 0,5 s) pela
     * quantidade de quadros de 50 ms com voz e começa a janela no início de um trecho falado.
     */
    internal fun melhorTrecho(dados: ShortArray): ShortArray {
        if (dados.size <= MAX_SAMPLES) return dados
        val quadro = TARGET_RATE * FRAME_MS / 1000
        val nQuadros = dados.size / quadro
        val rms = DoubleArray(nQuadros) { q ->
            var soma = 0.0
            for (i in q * quadro until (q + 1) * quadro) soma += dados[i].toDouble() * dados[i]
            Math.sqrt(soma / quadro)
        }
        val ordenado = rms.sortedArray()
        val limiar = ordenado[(ordenado.size * 0.9).toInt().coerceAtMost(ordenado.lastIndex)] * 0.25
        val voz = BooleanArray(nQuadros) { rms[it] > limiar }
        val janela = MAX_SAMPLES / quadro
        val passo = 500 / FRAME_MS
        var melhor = 0
        var melhorPontos = -1
        var inicio = 0
        while (inicio + janela <= nQuadros) {
            var pontos = 0
            for (q in inicio until inicio + janela) if (voz[q]) pontos++
            if (pontos > melhorPontos) { melhorPontos = pontos; melhor = inicio }
            inicio += passo
        }
        // recua/avança até o começo de um trecho falado (primeiro quadro com voz depois de uma pausa)
        var ajustado = melhor
        for (q in melhor until (melhor + passo * 2).coerceAtMost(nQuadros - janela)) {
            if (voz[q] && (q == 0 || !voz[q - 1])) { ajustado = q; break }
        }
        val de = ajustado * quadro
        return dados.copyOfRange(de, (de + MAX_SAMPLES).coerceAtMost(dados.size))
    }

    /** Reduz um WAV de referência longo (24 kHz mono PCM16) ao melhor trecho, reescrevendo o arquivo. */
    @Suppress("TooGenericExceptionCaught") // fronteira com o áudio: sem aparar a referência segue utilizável
    fun aparar(arquivo: File) {
        try {
            if (arquivo.length() <= 44L + MAX_SAMPLES * 2L + TARGET_RATE) return
            val bytes = arquivo.readBytes()
            val curtas = ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val amostras = ShortArray(curtas.remaining()).also { curtas.get(it) }
            escreverWav(arquivo, melhorTrecho(amostras), TARGET_RATE)
        } catch (e: Exception) {
            // Sem aparar, a referência continua longa mas utilizável; o erro fica no log para diagnóstico.
            Log.w(TAG, "Não foi possível aparar a referência de voz: ${arquivo.name}", e)
        }
    }

    /** Reamostra para 24 kHz, escolhe o melhor trecho de 10 s, normaliza o volume e grava o WAV de referência. */
    fun salvar(monoAmostras: ShortArray, taxa: Int, destino: File): Result {
        val dados = melhorTrecho(reamostrar(monoAmostras, taxa, TARGET_RATE)).copyOf()
        val pico = dados.maxOfOrNull { abs(it.toInt()) } ?: 0
        if (pico in 1..20_000) {
            // só sobe volumes baixos (até 3×), sem estourar o pico
            val ganho = (24_000.0 / pico).coerceAtMost(3.0)
            for (i in dados.indices) dados[i] = (dados[i] * ganho).toInt().coerceIn(-32768, 32767).toShort()
        }
        escreverWav(destino, dados, TARGET_RATE)
        return Result(dados.size.toFloat() / TARGET_RATE)
    }

    /**
     * Grava o WAV num `.tmp` ao lado e só depois troca o arquivo final. Se o app fechar no meio da escrita,
     * a referência anterior continua intacta, em vez de ficar com um WAV cortado.
     */
    fun escreverWav(arquivo: File, amostras: ShortArray, taxa: Int) {
        arquivo.parentFile?.mkdirs()
        val temporario = File(arquivo.path + ".tmp")
        try {
            RandomAccessFile(temporario, "rw").use { f ->
                f.setLength(0)
                val dadosBytes = amostras.size * 2
                f.write(cabecalhoPcmMono(taxa, dadosBytes))
                val bytes = ByteArray(minOf(DEFAULT_BUFFER_SIZE, dadosBytes))
                val curtas = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                var posicao = 0
                while (posicao < amostras.size) {
                    val n = minOf(curtas.capacity(), amostras.size - posicao)
                    curtas.rewind()
                    curtas.put(amostras, posicao, n)
                    f.write(bytes, 0, n * Short.SIZE_BYTES)
                    posicao += n
                }
            }
            if (!temporario.renameTo(arquivo)) {
                throw IOException("Não foi possível trocar ${arquivo.name} pelo WAV novo")
            }
        } finally {
            // Depois do rename o .tmp não existe mais; se algo falhou no meio, ele é descartado.
            if (temporario.exists()) temporario.delete()
        }
    }

    /**
     * Uma captura: o microfone e a thread que o lê. Cada uma tem o próprio estado, para uma captura antiga
     * (que não saiu a tempo do join) não mexer na nova. O microfone só é liberado com a thread fora do read().
     */
    private class Sessao(val rec: AudioRecord) {
        @Volatile var gravando = true
        @Volatile var thread: Thread? = null
        private val trava = Any()
        private var threadTerminou = false // guardado por trava
        private var liberarAoSair = false // guardado por trava

        /**
         * Chamado pela própria thread ao sair do laço. Libera o microfone se quem parou pediu e não pôde liberar.
         */
        fun aoSairDaThread() {
            synchronized(trava) {
                threadTerminou = true
                if (liberarAoSair) liberarMicrofone()
            }
        }

        /** Chamado depois do join: libera agora se a thread já saiu; senão, deixa a liberação para ela. */
        fun liberarQuandoSair() {
            synchronized(trava) {
                if (threadTerminou) liberarMicrofone() else liberarAoSair = true
            }
        }

        private fun liberarMicrofone() {
            runCatching { rec.release() }
        }
    }

    /** Gravação pelo microfone (exige a permissão RECORD_AUDIO já concedida). */
    class Gravador {
        /** Captura em andamento; null quando não há gravação ativa. */
        private var sessao: Sessao? = null
        private val acumulado = ByteArrayOutputStream()
        private var taxa = TARGET_RATE
        @Volatile var nivel = 0f
            private set

        val segundos: Float get() = acumulado.size() / 2f / taxa

        @SuppressLint("MissingPermission")
        fun iniciar(): Boolean {
            for (tentativa in intArrayOf(TARGET_RATE, 16_000, 44_100)) {
                val minimo = AudioRecord.getMinBufferSize(tentativa, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minimo <= 0) continue
                val rec = AudioRecord(
                    MediaRecorder.AudioSource.MIC, tentativa, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, minimo * 4
                )
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    rec.release()
                    continue
                }
                taxa = tentativa
                synchronized(acumulado) { acumulado.reset() }
                val nova = Sessao(rec)
                // Falha ao abrir o microfone: libera aqui, porque sem thread a sessão não teria quem liberasse.
                try {
                    rec.startRecording()
                } catch (e: IllegalStateException) {
                    rec.release()
                    throw e
                }
                sessao = nova
                nova.thread = Thread { lacoDeLeitura(nova) }.also { it.start() }
                return true
            }
            return false
        }

        /** Laço da thread de gravação. Usa só a [Sessao] recebida, nunca a atual do Gravador. */
        private fun lacoDeLeitura(s: Sessao) {
            val buf = ShortArray(2048)
            val bytes = ByteBuffer.allocate(buf.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            try {
                while (s.gravando) {
                    val n = s.rec.read(buf, 0, buf.size)
                    when (acaoDaLeitura(n)) {
                        AcaoDaLeitura.TENTAR_DE_NOVO -> Unit
                        AcaoDaLeitura.ENCERRAR -> encerrarPorErro(s, n)
                        AcaoDaLeitura.GRAVAR -> gravarAmostras(s, buf, bytes, n)
                    }
                }
            } finally {
                s.aoSairDaThread()
            }
        }

        /** Fim do laço pela leitura: ao parar de propósito o gravando já está false; só erro real vai para o log. */
        private fun encerrarPorErro(s: Sessao, codigo: Int) {
            if (s.gravando) Log.w(TAG, "Leitura do microfone falhou (código $codigo); gravação encerrada")
            s.gravando = false
        }

        /**
         * Junta as [n] amostras lidas ao áudio. Uma captura já encerrada (thread antiga que não saiu a
         * tempo do join) não grava nada: o teste de [Sessao.gravando] fica dentro da trava, junto com o
         * reset feito por [iniciar].
         */
        private fun gravarAmostras(s: Sessao, buf: ShortArray, bytes: ByteBuffer, n: Int) {
            var pico = 0
            bytes.clear()
            for (i in 0 until n) {
                bytes.putShort(buf[i])
                pico = maxOf(pico, abs(buf[i].toInt()))
            }
            synchronized(acumulado) {
                if (!s.gravando) return
                acumulado.write(bytes.array(), 0, bytes.position())
            }
            nivel = pico / 32768f
            if (segundos >= PocketCustomVoices.MAX_RECORD_SECONDS) s.gravando = false
        }

        /**
         * Para a captura: marca o fim, desbloqueia `read()` com `stop()` e só então espera a thread.
         * O microfone é liberado aqui se a thread já saiu; senão, a própria thread o libera ao sair.
         */
        private fun encerrarCaptura() {
            val s = sessao ?: return
            s.gravando = false
            runCatching { s.rec.stop() }
            s.thread?.join(1500)
            s.liberarQuandoSair()
            sessao = null
        }

        /** Terminou sozinha: a gravação acabou (limite ou erro do microfone) sem o usuário apertar Parar. */
        val terminouSozinho: Boolean get() = sessao?.let { !it.gravando } ?: false

        fun parar(destino: File): Result? {
            encerrarCaptura()
            val bytes = synchronized(acumulado) { acumulado.toByteArray() }
            if (bytes.size < 2) return null
            val curtas = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val amostras = ShortArray(curtas.remaining()).also { curtas.get(it) }
            return salvar(amostras, taxa, destino)
        }

        fun cancelar() {
            encerrarCaptura()
        }

        /** Taxa em que o áudio está sendo gravado (pode não ser 24 kHz, conforme o aparelho). */
        val taxaAmostragem: Int get() = taxa

        /** Cópia do que foi gravado até agora, na taxa de [taxaAmostragem]. Não encerra a gravação. */
        fun copiaAmostras(): ShortArray {
            val bytes = synchronized(acumulado) { acumulado.toByteArray() }
            val curtas = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return ShortArray(curtas.remaining()).also { curtas.get(it) }
        }

        /** Para a captura sem salvar nada; o áudio continua disponível em [copiaAmostras]. */
        fun pararCaptura() {
            encerrarCaptura()
        }

        /** Descarta o que foi gravado e começa uma captura nova. Devolve false se o microfone não abrir. */
        fun reiniciar(): Boolean {
            cancelar()
            return iniciar()
        }
    }
}
