package com.jonjonesbr.audiobookgen

import android.app.Activity
import android.content.ContentValues
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import com.jonjonesbr.audiobookgen.tts.EspeakDados
import com.jonjonesbr.audiobookgen.tts.NativeTinyVoca
import com.jonjonesbr.audiobookgen.tts.TinyVocaHapleTokens
import java.io.File
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SÓ build debug: mede RTF e RAM do Tiny-Voca PT-BR (M1a) no aparelho, sem tocar na tela (o MIUI bloqueia toque por adb).
 * Uso: am start -n com.jonjonesbr.audiobookgen.dev/com.jonjonesbr.audiobookgen.DebugTinyVoca [--ei threads 4] [--ei voz 0]
 * O modelo é baixado uma vez (Haple, Apache-2.0) para a pasta externa do app. Resultado em `logcat -s TinyVocaTeste`
 * e em tinyvoca/resultado.txt; os WAV gerados ficam na mesma pasta para ouvir.
 */
class DebugTinyVocaActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tela = TextView(this).apply { setPadding(32, 64, 32, 32); text = "Medindo o Tiny-Voca... aguarde (na 1ª vez baixa o modelo)." }
        setContentView(ScrollView(this).apply { addView(tela) })
        val threads = intent.getIntExtra("threads", 4)
        val voz = intent.getIntExtra("voz", 0)
        Thread {
            val linhas = mutableListOf<String>()
            fun reg(s: String) {
                Log.i(TAG, s); linhas += s
                runOnUiThread { tela.text = linhas.joinToString("\n\n") }
            }
            try {
                medir(threads, voz, ::reg)
            } catch (e: Throwable) {
                reg("ERRO: ${e.message}")
                Log.e(TAG, "falha", e)
            }
            val texto = linhas.joinToString("\n")
            File(getExternalFilesDir(null), "tinyvoca/resultado.txt").apply { parentFile?.mkdirs() }.writeText(texto)
            // Também em Downloads (MediaStore, sem permissão), para a sessão de desenvolvimento ler.
            // MediaStore.Downloads só existe a partir do Android 10.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching {
                val valores = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, "tinyvoca_resultado_${System.currentTimeMillis()}.txt")
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                }
                contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores)?.let { uri ->
                    contentResolver.openOutputStream(uri)?.use { it.write(texto.toByteArray()) }
                }
            }
            reg("FIM. Resultado salvo em Downloads (tinyvoca_resultado_*.txt).")
        }.start()
    }

    private fun medir(threads: Int, voz: Int, reg: (String) -> Unit) {
        val pasta = File(getExternalFilesDir(null), "tinyvoca").apply { mkdirs() }
        val modelo = File(pasta, "tiny-voca-ptbr.onnx")
        if (modelo.length() < 1_000_000) {
            reg("baixando modelo...")
            URL(MODELO_URL).openStream().use { e -> modelo.outputStream().use { e.copyTo(it) } }
        }
        reg("modelo ${modelo.length()} bytes; threads=$threads voz=$voz; RAM inicial: ${ram()}")
        val dados = EspeakDados.garantir(this)
        val erro = NativeTinyVoca.espeakIniciar(dados.absolutePath, "pt-br")
        check(erro.isEmpty()) { erro }
        val t0 = System.nanoTime()
        val h = NativeTinyVoca.criarSessao(modelo.absolutePath, threads)
        check(h != 0L) { "criarSessao falhou (ver logcat TinyVocaJni)" }
        reg("sessão criada em ${(System.nanoTime() - t0) / 1_000_000} ms; RAM: ${ram()}")
        var somaT = 0.0
        var somaA = 0.0
        // A 1ª frase é aquecimento e não entra na média.
        FRASES.forEachIndexed { i, frase ->
            val ini = System.nanoTime()
            val seq = sequencia(frase)
            if (seq == null) { reg("[$i] sem fala: $frase"); return@forEachIndexed }
            val tFon = (System.nanoTime() - ini) / 1e9
            val audio = NativeTinyVoca.sintetizar(h, seq.ids, seq.stress, voz, 1f)
            val t = (System.nanoTime() - ini) / 1e9
            if (audio == null) { reg("[$i] síntese falhou: $frase"); return@forEachIndexed }
            val dur = audio.size.toDouble() / TinyVocaHapleTokens.SAMPLE_RATE
            if (i > 0) { somaT += t; somaA += dur }
            reg("[$i] tokens=${seq.ids.size} desconhecidos=${seq.unknown} fonemização=${"%.3f".format(tFon)}s total=${"%.3f".format(t)}s áudio=${"%.2f".format(dur)}s RTF=${"%.3f".format(t / dur)} RAM: ${ram()}")
            salvarWav("tinyvoca_frase${i}_voz$voz.wav", audio)
            // A outra voz só para ouvir (fora da medição).
            NativeTinyVoca.sintetizar(h, seq.ids, seq.stress, 1 - voz, 1f)?.let { salvarWav("tinyvoca_frase${i}_voz${1 - voz}.wav", it) }
        }
        if (somaA > 0) reg("RTF MÉDIO (sem aquecimento): ${"%.3f".format(somaT / somaA)} | pico de RAM (VmHWM): ${pico()}")
        NativeTinyVoca.fecharSessao(h)
    }

    private fun sequencia(frase: String): TinyVocaHapleTokens.Sequencia? {
        val pecas = TinyVocaHapleTokens.fatiar(TinyVocaHapleTokens.normalizarPontuacao(frase)).mapNotNull { p ->
            when (p) {
                is TinyVocaHapleTokens.Peca.Pontuacao -> TinyVocaHapleTokens.PecaTokenizacao.Pontuacao(p.simbolo)
                is TinyVocaHapleTokens.Peca.Texto -> {
                    val saida = NativeTinyVoca.espeakFonemasSeparados(p.texto.toByteArray(Charsets.UTF_8))
                        ?.toString(Charsets.UTF_8) ?: return@mapNotNull null
                    TinyVocaHapleTokens.PecaTokenizacao.Palavras(TinyVocaHapleTokens.parseEspeak(saida))
                }
            }
        }
        return TinyVocaHapleTokens.tokenizar(pecas)
    }

    private fun ram(): String = campo("VmRSS")
    private fun pico(): String = campo("VmHWM")
    private fun campo(nome: String): String =
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("$nome:") }?.substringAfter(':')?.trim() ?: "?"

    /** Salva em Downloads (MediaStore, sem permissão) para ouvir e para a sessão de desenvolvimento ler. */
    private fun salvarWav(nome: String, pcm: FloatArray) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val valores = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, nome)
                put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
            }
            contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores)?.let { uri ->
                contentResolver.openOutputStream(uri)?.use { it.write(wavBytes(pcm)) }
            }
        }
    }

    private fun wavBytes(pcm: FloatArray): ByteArray {
        val bytes = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        val n = pcm.size * 2
        bytes.put("RIFF".toByteArray()).putInt(36 + n).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(TinyVocaHapleTokens.SAMPLE_RATE).putInt(TinyVocaHapleTokens.SAMPLE_RATE * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(n)
        pcm.forEach { bytes.putShort((it.coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
        return bytes.array()
    }

    private companion object {
        const val TAG = "TinyVocaTeste"
        const val MODELO_URL = "https://huggingface.co/Haple/tiny-voca-ptbr-kokoro/resolve/main/model/tiny-voca-ptbr.onnx"
        val FRASES = listOf(
            "Bom dia.",
            "Bom dia, tudo bem com você?",
            "Era uma vez, num reino muito distante, uma princesa que gostava de ler livros à noite.",
            "Ele abriu a porta devagar, olhou para os lados e perguntou: quem está aí?",
            "Em 1998, a cidade tinha cerca de 12 mil habitantes e uma única biblioteca pública.",
        )
    }
}
