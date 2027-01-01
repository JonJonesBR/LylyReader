package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.jonjonesbr.audiobookgen.util.MarcaPalavraEdge
import java.io.File
import kotlin.math.roundToLong

/** Motor NeuTTS Mini 1 (`libneutts.so` via JNA) hospedado no processo isolado `:neutts`. */
class NeuTtsSynthService : ServicoDeVozIsolada(
    NOTIFICATION_ID,
    descartarEmErroInesperado = true,
    textoPadrao = MENSAGEM_ERRO_GENERICO,
) {
    private var modelo: NeuTtsNative? = null

    private val binder = object : INeuTtsSynthService.Stub() {
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            paraReproducao: Boolean,
        ): String = executar(paraReproducao, "síntese (voz=$voiceId)") {
            sintetizarNoMotor(text, voiceId, outPath)
            ""
        }

        override fun createVoice(
            wav24kPath: String,
            transcript: String,
            language: String,
            outMtvPath: String,
            paraReproducao: Boolean,
        ): String = executar(paraReproducao, "clonagem (idioma=$language)") {
            val avisos = criarVozNoMotor(wav24kPath, transcript, language, outMtvPath)
            if (avisos == 0) "" else "$PREFIXO_AVISO$avisos"
        }

        override fun preAquecer(voiceId: String): String =
            executar(false, "pré-aquecimento NeuTTS (voz=$voiceId)", entrarEmPrimeiroPlano = false) {
                preAquecerNoMotor(voiceId)
                ""
            }
    }

    override val nomeParaLog = TAG

    override fun onBind(intent: Intent?): IBinder = binder

    override fun temModeloCarregado(): Boolean = modelo != null

    override fun liberarModelo() {
        runCatching { modelo?.close() }
        modelo = null
    }

    // O protocolo do NeuTTS marca erros com o prefixo ERR: (e avisos com WARN:).
    override fun textoDoErroEsperado(mensagem: String?): String = PREFIXO_ERRO + super.textoDoErroEsperado(mensagem)

    override fun textoDoErroInesperado(error: Throwable): String = PREFIXO_ERRO + super.textoDoErroInesperado(error)

    private fun preAquecerNoMotor(voiceId: String) {
        cancelarAlivio()
        val voz = resolverVozNeuTts(this, voiceId)
        if (modelo == null && !NeuTtsModelManager.isModeloBasePronto(this)) {
            throw ErroDeSintese("o pacote NeuTTS Mini 1 não está instalado")
        }
        val motorAtivo = garantirModelo()
        motorAtivo.openVoice(voz.caminhoMtv, voz.transcricao, voz.idioma)
    }

    @Suppress("ThrowsCount")
    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String) {
        cancelarAlivio()
        val voz = resolverVozNeuTts(this, voiceId)
        if (modelo == null && !NeuTtsModelManager.isModeloBasePronto(this)) {
            throw ErroDeSintese("o pacote NeuTTS Mini 1 não está instalado")
        }
        val output = File(outPath)
        output.parentFile?.mkdirs()
        if (textoSemFala(text)) {
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
            NeuTtsWordMarks.sidecarDe(output).delete()
            return
        }
        val motorAtivo = garantirModelo()
        motorAtivo.openVoice(voz.caminhoMtv, voz.transcricao, voz.idioma)
        val marcas = mutableListOf<MarcaPalavraEdge>()
        val gerouAudio = gravarBlocosNeuTts(motorAtivo, voz.idioma, text, output, marcas)
        if (!gerouAudio) {
            output.delete()
            NeuTtsWordMarks.sidecarDe(output).delete()
            throw ErroDeSintese("o NeuTTS não gerou áudio válido")
        }
        conferirSaidaNeuTts(output)
        NeuTtsWordMarks.gravarSidecar(output, marcas)
    }

    @Suppress("ThrowsCount")
    private fun criarVozNoMotor(
        wav24kPath: String,
        transcript: String,
        language: String,
        outMtvPath: String,
    ): Int {
        cancelarAlivio()
        if (!NeuTtsModelManager.isModeloBasePronto(this)) {
            throw ErroDeSintese("baixe o modelo NeuTTS Mini 1 antes de clonar uma voz")
        }
        if (!NeuTtsModelManager.isEncoderReady(this)) {
            throw ErroDeSintese("baixe o encoder de voz do NeuTTS Mini 1 para clonar vozes")
        }
        val wavFile = File(wav24kPath)
        if (!wavFile.isFile) throw ErroDeSintese("arquivo de referência não encontrado")
        val amostras = runCatching { NeuTtsCustomVoices.wav24kParaFloats(wavFile.readBytes()) }
            .getOrElse { throw ErroDeSintese(it.message ?: "referência WAV inválida") }
        File(outMtvPath).parentFile?.mkdirs()
        val motorAtivo = garantirModelo()
        return motorAtivo.createVoice(
            encoderPath = NeuTtsModelManager.arquivoEncoder(this).absolutePath,
            samples = amostras,
            sampleRate = NeuTtsCustomVoices.SAMPLE_RATE,
            transcript = transcript,
            language = language,
            outPath = outMtvPath,
        )
    }

    private fun garantirModelo(): NeuTtsNative {
        modelo?.let { return it }
        val dataDir = NeuTtsModelManager.garantirDataDir(this)?.absolutePath
        val novo = NeuTtsNative(
            backbonePath = NeuTtsModelManager.arquivoBackbone(this).absolutePath,
            decoderPath = NeuTtsModelManager.arquivoDecoder(this).absolutePath,
            dataDir = dataDir,
        )
        modelo = novo
        return novo
    }

    companion object {
        const val NOTIFICATION_ID = 2013
        const val PREFIXO_AVISO = "WARN:"
        const val PREFIXO_ERRO = "ERR:"
        private const val TAG = "NeuTtsSynthService"
        private const val SILENCIO_MS = 400
        private const val MENSAGEM_ERRO_GENERICO = "erro na síntese NeuTTS"
    }
}

private const val MIN_AUDIO_BYTES = 500L
private const val SEMENTE = 42L
private const val MS_POR_SEGUNDO = 1_000L

private data class VozResolvidaNeuTts(val caminhoMtv: String, val transcricao: String, val idioma: String)

private fun gravarBlocosNeuTts(
    motorAtivo: NeuTtsNative,
    idioma: String,
    text: String,
    output: File,
    marcas: MutableList<MarcaPalavraEdge>,
): Boolean {
    val blocos = NeuTtsWordMarks.fatiarParaStream(text)
    var totalAmostras = 0L
    return GravadorWavMono(output, NeuTtsVozes.SAMPLE_RATE).use { gravador ->
        for (bloco in blocos) {
            val deslocamentoMs = (totalAmostras * MS_POR_SEGUNDO) / NeuTtsVozes.SAMPLE_RATE
            motorAtivo.synthesizeStream(
                text = bloco,
                language = idioma,
                seed = SEMENTE,
                onAudio = { pcm, quantidade ->
                    gravador.escrever(pcm, quantidade)
                    totalAmostras += quantidade
                    true
                },
                onWord = { _, palavra, inicioS, fimS ->
                    val inicioMs = deslocamentoMs + (inicioS * MS_POR_SEGUNDO).roundToLong()
                    val fimMs = deslocamentoMs + (fimS * MS_POR_SEGUNDO).roundToLong()
                    marcas += MarcaPalavraEdge(inicioMs.coerceAtLeast(0L), fimMs.coerceAtLeast(inicioMs), palavra)
                },
            )
        }
        if (gravador.temAmostras) {
            gravador.finalizar()
            true
        } else {
            false
        }
    }
}

@Suppress("ThrowsCount")
private fun resolverVozNeuTts(context: Context, voiceId: String): VozResolvidaNeuTts {
    val fixa = NeuTtsVozes.spec(voiceId)
    if (fixa != null) {
        val arquivo = NeuTtsModelManager.garantirVozFixa(context, fixa)
            ?: throw ErroDeSintese("arquivo da voz ${fixa.nome} não encontrado")
        return VozResolvidaNeuTts(arquivo.absolutePath, fixa.transcript, fixa.idioma)
    }
    val clonada = NeuTtsCustomVoices.find(context, voiceId)
        ?: throw ErroDeSintese("voz NeuTTS não reconhecida: $voiceId")
    val arquivo = NeuTtsCustomVoices.file(context, clonada.id)
        ?: throw ErroDeSintese("perfil clonado não encontrado: ${clonada.name}")
    return VozResolvidaNeuTts(arquivo.absolutePath, clonada.transcript, clonada.codigoIdioma)
}

private fun conferirSaidaNeuTts(output: File) {
    if (!output.isFile || output.length() < MIN_AUDIO_BYTES) {
        output.delete()
        NeuTtsWordMarks.sidecarDe(output).delete()
        throw ErroDeSintese("WAV NeuTTS inválido (size=${output.length()})")
    }
}
