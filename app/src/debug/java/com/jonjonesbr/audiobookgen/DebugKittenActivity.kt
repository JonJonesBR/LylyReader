package com.jonjonesbr.audiobookgen

import android.app.Activity
import android.content.ContentValues
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import com.jonjonesbr.audiobookgen.tts.EspeakDados
import com.jonjonesbr.audiobookgen.tts.KittenTokens
import com.jonjonesbr.audiobookgen.tts.KittenVozesNpz
import com.jonjonesbr.audiobookgen.tts.NativeKitten
import java.io.File
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SÓ build debug: mede RTF e RAM do KittenTTS 2 PT-BR (Nano 17M / Mini 82M) no aparelho.
 * Uso: am start -n com.jonjonesbr.audiobookgen.dev/com.jonjonesbr.audiobookgen.DebugKitten [--es modelo nano] [--es voz juliana] [--ei threads 4]
 */
class DebugKittenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tela = TextView(this).apply {
            setPadding(32, 64, 32, 32)
            text = "Medindo KittenTTS 2... aguarde (na 1ª vez baixa o modelo)."
        }
        setContentView(ScrollView(this).apply { addView(tela) })
        val modeloNome = intent.getStringExtra("modelo")?.lowercase() ?: "nano"
        val ehMini = modeloNome == "mini" || modeloNome == "mini-int4"
        val voz = intent.getStringExtra("voz")?.lowercase()
            ?: if (ehMini) "beatriz" else "juliana"
        val threads = intent.getIntExtra("threads", 4)
        val xnnpack = intent.getBooleanExtra("xnnpack", false)
        val arena = intent.getBooleanExtra("arena", false)
        Thread {
            val linhas = mutableListOf<String>()
            fun reg(s: String) {
                Log.i(TAG, s)
                linhas += s
                runOnUiThread { tela.text = linhas.joinToString("\n\n") }
            }
            try {
                medir(modeloNome, voz, threads, xnnpack, arena, ::reg)
            } catch (e: Throwable) {
                reg("ERRO: ${e.message}")
                Log.e(TAG, "falha", e)
            }
            val texto = linhas.joinToString("\n")
            File(getExternalFilesDir(null), "kittentts2/$modeloNome/resultado.txt")
                .apply { parentFile?.mkdirs() }
                .writeText(texto)
            runCatching {
                val valores = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, "kitten_resultado_${modeloNome}_${System.currentTimeMillis()}.txt")
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                }
                contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores)?.let { uri ->
                    contentResolver.openOutputStream(uri)?.use { it.write(texto.toByteArray()) }
                }
            }
            reg("FIM. Resultado salvo em Downloads (kitten_resultado_*.txt).")
        }.start()
    }

    private fun medir(
        modeloNome: String,
        voz: String,
        threads: Int,
        xnnpack: Boolean,
        arena: Boolean,
        reg: (String) -> Unit,
    ) {
        val (repo, arqOnnx) = when (modeloNome) {
            "pico" -> "KittenML/kitten-tts-2-pico" to "kitten_tts_2_pico_pt.onnx"
            "mini" -> "KittenML/kitten-tts-2-mini" to "kitten_tts_2_mini.onnx"
            "mini-int4" -> "KittenML/kitten-tts-2-mini" to "kitten_tts_2_mini_int4.onnx"
            else -> "KittenML/kitten-tts-2-nano" to "kitten_tts_2_nano_pt.onnx"
        }
        val baseUrl = "https://huggingface.co/$repo/resolve/main"
        val pasta = File(getExternalFilesDir(null), "kittentts2/$modeloNome").apply { mkdirs() }

        val vocabFile = baixarSeFaltar(File(pasta, "vocab.json"), "$baseUrl/vocab.json", 500, reg)
        val voicesFile = baixarSeFaltar(File(pasta, "voices_pt.npz"), "$baseUrl/voices_pt.npz", 100_000, reg)
        val onnxFile = baixarSeFaltar(File(pasta, arqOnnx), "$baseUrl/$arqOnnx", 1_000_000, reg)

        reg(
            "modelo=$modeloNome (${onnxFile.length()} bytes) voz=$voz threads=$threads " +
                "xnnpack=$xnnpack arena=$arena; RAM inicial: ${ram()}"
        )
        val vocab = KittenTokens.lerVocab(vocabFile.readText(Charsets.UTF_8))
        val (estilos, nLinhas) = KittenVozesNpz.carregarEstilo(voicesFile, voz)

        val dadosEspeak = EspeakDados.garantir(this)
        val erro = NativeKitten.espeakIniciar(dadosEspeak.absolutePath, "pt-br")
        check(erro.isEmpty()) { erro }

        val t0 = System.nanoTime()
        val h = NativeKitten.criarSessaoOpcoes(onnxFile.absolutePath, threads, xnnpack, arena)
        check(h != 0L) { "criarSessao falhou (ver logcat KittenJni)" }
        reg("sessão criada em ${(System.nanoTime() - t0) / 1_000_000} ms; RAM: ${ram()}")

        var somaT = 0.0
        var somaA = 0.0
        FRASES.forEachIndexed { i, frase ->
            val ini = System.nanoTime()
            val norm = KittenTokens.fonemizarPreservandoPontuacao(frase) { trecho ->
                NativeKitten.espeakFonemas(trecho.toByteArray(Charsets.UTF_8))
                    ?.toString(Charsets.UTF_8).orEmpty()
            }
            val ids = KittenTokens.tokenizar(norm, vocab)
            if (ids == null) {
                reg("[$i] sem fala: $frase")
                return@forEachIndexed
            }
            val styleIdx = KittenTokens.indiceEstilo(ids.size, nLinhas)
            val style = KittenVozesNpz.extrairLinha(estilos, styleIdx)
            val wav = NativeKitten.sintetizar(h, ids, style, 1.0f, true)
                ?: error("sintetizar retornou null na frase $i")
            val dt = (System.nanoTime() - ini) / 1e9
            val dur = wav.size.toDouble() / KittenTokens.SAMPLE_RATE
            if (i > 0) {
                somaT += dt
                somaA += dur
            }
            val arq = File(pasta, "frase_$i.wav")
            gravarWav(arq, wav)
            reg("[$i] ${"%.2f".format(dur)}s em ${"%.2f".format(dt)}s (RTF=${"%.3f".format(dt / dur)}) | RAM: ${ram()}")
        }
        NativeKitten.fecharSessao(h)
        reg("MÉDIA (sem aquecimento): RTF=${"%.3f".format(somaT / somaA)} (${"%.2f".format(somaA)}s em ${"%.2f".format(somaT)}s)")
    }

    private fun baixarSeFaltar(destino: File, url: String, minBytes: Long, reg: (String) -> Unit): File {
        if (destino.length() < minBytes) {
            reg("baixando ${destino.name}...")
            val tmp = File(destino.parentFile, "${destino.name}.part")
            URL(url).openStream().use { e -> tmp.outputStream().use { e.copyTo(it) } }
            tmp.renameTo(destino)
        }
        return destino
    }

    private fun ram(): String {
        val rt = Runtime.getRuntime()
        val javaMb = (rt.totalMemory() - rt.freeMemory()) / 1_048_576
        val vmRss = runCatching {
            File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS:") }
                ?.replace("VmRSS:", "")?.trim()
        }.getOrNull() ?: "?"
        return "java=${javaMb}MB rss=$vmRss"
    }

    private fun gravarWav(arq: File, samples: FloatArray) {
        val pcm = ByteArray(samples.size * 2)
        val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) bb.putShort((s.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        arq.outputStream().use { o ->
            val sr = KittenTokens.SAMPLE_RATE
            val dr = pcm.size
            val rr = 36 + dr
            o.write(byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte()))
            o.write(intLe(rr))
            o.write(byteArrayOf('W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte()))
            o.write(byteArrayOf('f'.code.toByte(), 'm'.code.toByte(), 't'.code.toByte(), ' '.code.toByte()))
            o.write(intLe(16))
            o.write(shortLe(1))
            o.write(shortLe(1))
            o.write(intLe(sr))
            o.write(intLe(sr * 2))
            o.write(shortLe(2))
            o.write(shortLe(16))
            o.write(byteArrayOf('d'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 'a'.code.toByte()))
            o.write(intLe(dr))
            o.write(pcm)
        }
    }

    private fun intLe(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun shortLe(v: Short) = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v).array()

    private companion object {
        const val TAG = "KittenTeste"
        val FRASES = listOf(
            "Olá! Esta é uma frase curta de aquecimento.",
            "No meio do caminho, a chuva fina começou a cair sobre as árvores antigas da praça.",
            "Quando o leitor abre um capítulo longo, a voz precisa soar firme, clara e sem pausas bruscas.",
            "A leitura em voz alta transforma qualquer texto em companhia tranquila durante a viagem.",
        )
    }
}
