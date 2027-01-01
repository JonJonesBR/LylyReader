package com.jonjonesbr.audiobookgen.tts

import android.content.Intent
import android.os.IBinder
import android.util.Log
import java.io.File

/** Persistent, serialized native Pocket engine hosted outside the UI/player process. */
class PocketSynthService : ServicoDeVozIsolada(NOTIFICATION_ID, IDLE_RELEASE_DELAY_MS) {
    private var activePackId: String? = null
    private var activeHasEncoder = false
    private var activeLsdSteps = DEFAULT_LSD_STEPS
    private var activeTemperature = DEFAULT_TEMPERATURE
    private var activeThreads = PocketThreads.PADRAO
    private var engine: NativePocketTts? = null

    // rb-37: o primeiro plano usa mediaPlayback quando a leitura guiada está ativa (paraReproducao).
    private val binder = object : IPocketSynthService.Stub() {
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            lsdSteps: Int,
            temperature: Float,
            threads: Int,
            paraReproducao: Boolean
        ): String = executar(paraReproducao, "síntese Pocket (voz=$voiceId)") {
            sintetizarNoMotor(text, voiceId, outPath, lsdSteps, temperature, threads)
            ""
        }

        override fun preAquecer(voiceId: String, lsdSteps: Int, temperature: Float, threads: Int): String =
            executar(false, "pré-aquecimento Pocket (voz=$voiceId)", entrarEmPrimeiroPlano = false) {
                prepararMotor(voiceId, lsdSteps, temperature, threads)
                ""
            }
    }

    override val nomeParaLog = TAG

    override fun onBind(intent: Intent?): IBinder = binder

    override fun temModeloCarregado(): Boolean = engine != null

    override fun liberarModelo() {
        engine?.close()
        engine = null
        activePackId = null
    }

    @Suppress("ThrowsCount")
    private fun prepararMotor(
        voiceId: String,
        lsdSteps: Int,
        temperature: Float,
        threads: Int
    ): Pair<NativePocketTts, File> {
        val spec = PocketTtsModelManager.specForVoice(voiceId)
            ?: throw ErroDeSintese("voz Pocket não reconhecida: $voiceId")
        val pronto = activePackId == spec.id ||
            PocketTtsModelManager.isReady(this, spec.id)
        if (!pronto) {
            throw ErroDeSintese("pacote Pocket ${spec.languageTag} não está instalado")
        }
        val pack = PocketTtsModelManager.packDir(this, spec.id)
            ?: throw ErroDeSintese("diretório do pacote Pocket inválido")
        val custom = PocketCustomVoices.isCustom(voiceId)
        val voice = if (custom) {
            val arquivoVoz = PocketCustomVoices.file(this, voiceId)
                ?: throw ErroDeSintese("a voz clonada não foi encontrada no aparelho")
            if (!PocketEncoderManager.installInto(this, spec.languageTag, pack)) {
                throw ErroDeSintese("prepare a clonagem deste idioma (Ajustes → Vozes clonadas)")
            }
            arquivoVoz
        } else {
            File(File(pack, "voices"), spec.voiceFile)
        }
        return getEngine(spec.id, pack, lsdSteps, temperature, threads) to voice
    }

    /** Sintetiza no motor (chamar com a trava). Erros esperados saem como [ErroDeSintese]. */
    @Suppress("LongParameterList")
    private fun sintetizarNoMotor(
        text: String,
        voiceId: String,
        outPath: String,
        lsdSteps: Int,
        temperature: Float,
        threads: Int
    ) {
        val (native, voice) = prepararMotor(voiceId, lsdSteps, temperature, threads)
        val output = File(outPath)
        output.parentFile?.mkdirs()
        if (!native.synthesize(text, voice.absolutePath, output.absolutePath)) {
            output.delete()
            throw ErroDeSintese("o Pocket TTS não gerou áudio válido")
        }
        if (!output.isFile || output.length() < MIN_AUDIO_BYTES) {
            output.delete()
            throw ErroDeSintese("WAV Pocket inválido (size=${output.length()})")
        }
    }

    private fun getEngine(
        packId: String,
        root: File,
        lsdSteps: Int,
        temperature: Float,
        threads: Int
    ): NativePocketTts {
        cancelarAlivio()
        // Passos, temperatura e threads só valem na criação do motor: mudar um deles recria o motor.
        val temCodificador = File(File(root, "models"), PocketEncoderManager.FILE_NAME).isFile
        engine?.takeIf {
            activePackId == packId && activeLsdSteps == lsdSteps && activeTemperature == temperature &&
                activeThreads == threads && activeHasEncoder == temCodificador
        }?.let { return it }
        engine?.close()
        Log.i(TAG, "Criando motor Pocket: threads=$threads, passos=$lsdSteps")
        engine = NativePocketTts(
            modelsDir = File(root, "models").absolutePath,
            voicesDir = File(root, "voices").absolutePath,
            precision = "int8",
            temperature = temperature,
            lsdSteps = lsdSteps,
            threads = threads,
            sentencePauseMs = SENTENCE_PAUSE_MS
        ).also {
            activePackId = packId
            activeLsdSteps = lsdSteps
            activeTemperature = temperature
            activeThreads = threads
            activeHasEncoder = temCodificador
        }
        return engine!!
    }

    private companion object {
        const val TAG = "PocketSynthService"
        const val NOTIFICATION_ID = 2003
        const val MIN_AUDIO_BYTES = 500L
        const val DEFAULT_LSD_STEPS = 1
        const val DEFAULT_TEMPERATURE = 0.1f
        // Pausa entre frases DENTRO de um mesmo trecho (a guiada agrupa frases curtas). Igual ao
        // padrão de "Pausa entre frases" dos Ajustes; este serviço roda em outro processo e não
        // acompanha o slider.
        const val SENTENCE_PAUSE_MS = 500
        const val IDLE_RELEASE_DELAY_MS = 60_000L
    }
}
