package com.jonjonesbr.audiobookgen.tts

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.IBinder
import android.util.Log
import java.io.File

/** Motor Paradee (espeak-ng + ONNX Runtime) hospedado no processo `:paradee`, fora da UI e do player. */
class ParadeeSynthService : ServicoDeVozIsolada(NOTIFICATION_ID) {
    // Uma sessão ONNX por voz, em ordem de uso (LRU): passando de MAX_SESSOES, a menos usada é fechada.
    private val sessoes = LinkedHashMap<String, Long>(CAPACIDADE_INICIAL, FATOR_DE_CARGA, true)
    private var vozEspeakAtual: String? = null

    private val binder = object : IParadeeSynthService.Stub() {
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            speed: Float,
            paraReproducao: Boolean
        ): String = executar(paraReproducao, "síntese Paradee (voz=$voiceId)") {
            sintetizarNoMotor(text, voiceId, outPath, speed)
            ""
        }

        override fun preAquecer(voiceId: String): String =
            executar(false, "pré-aquecimento Paradee (voz=$voiceId)", entrarEmPrimeiroPlano = false) {
                prepararVoz(voiceId)
                ""
            }
    }

    override val nomeParaLog = TAG

    override fun onBind(intent: Intent?): IBinder = binder

    override fun temModeloCarregado(): Boolean = sessoes.isNotEmpty()

    override fun liberarModelo() {
        sessoes.values.forEach { NativeParadee.fecharSessao(it) }
        sessoes.clear()
    }

    /** Valida a voz, inicia o espeak e garante a sessão ONNX carregada (chamar com a trava). */
    private fun prepararVoz(voiceId: String): ParadeeVozes.Spec {
        cancelarAlivio()
        val spec = ParadeeVozes.spec(voiceId) ?: throw ErroDeSintese("voz Paradee não reconhecida: $voiceId")
        if (spec.arquivo !in sessoes && !ParadeeModelManager.isReady(this, spec.pacoteId)) {
            throw ErroDeSintese("pacote Paradee não está instalado")
        }
        iniciarEspeak(spec)
        if (spec.arquivo !in sessoes) criarSessao(spec)
        return spec
    }

    /** Sintetiza no motor (chamar com a trava). Erros esperados saem como [ErroDeSintese]. */
    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String, speed: Float) {
        val spec = prepararVoz(voiceId)

        val velocidade = speed.coerceIn(VELOCIDADE_MIN, VELOCIDADE_MAX)
        // Blocos de até 250 tokens: o pico de memória cresce ~1 MB por token (510 tokens ≈ 600 MB no Redmi).
        val blocos = ParadeeTokens.blocos(text, { trecho -> fonemizar(trecho) }, LIMITE_TOKENS_POR_BLOCO)
        val output = File(outPath)
        output.parentFile?.mkdirs()
        if (blocos.isEmpty()) {
            // Nada falável no trecho: um silêncio curto no lugar do áudio.
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
        } else {
            escreverSintese(spec, blocos, velocidade, output)
        }
        conferirSaidaParadee(output)
    }

    private fun iniciarEspeak(spec: ParadeeVozes.Spec) {
        if (vozEspeakAtual == spec.vozEspeak) return
        val dadosEspeak = EspeakDados.garantir(this)
        val erro = NativeParadee.espeakIniciar(dadosEspeak.absolutePath, spec.vozEspeak)
        if (erro.isNotEmpty()) throw ErroDeSintese(erro)
        vozEspeakAtual = spec.vozEspeak
    }

    private fun escreverSintese(
        spec: ParadeeVozes.Spec,
        blocos: List<Bloco>,
        velocidade: Float,
        output: File
    ) {
        val handle = sessoes[spec.arquivo] ?: criarSessao(spec)
        val filtro = SuavizadorParadee.criarFiltro(ParadeeVozes.SAMPLE_RATE)
        var pausaScratch: FloatArray? = null
        GravadorWavMono(output, ParadeeVozes.SAMPLE_RATE).use { gravador ->
            blocos.forEachIndexed { indice, bloco ->
                val audio = NativeParadee.sintetizar(handle, bloco.ids, velocidade, spec.indiceVoz)
                    ?: throw ErroDeSintese("o Paradee não gerou áudio válido")
                // Corte suave bloco a bloco com estado contínuo (saída idêntica, sem juntar tudo em RAM).
                filtro.aplicarNoLugar(audio)
                gravador.escrever(audio)
                if (indice < blocos.lastIndex && bloco.pausaDepoisMs > 0) {
                    val amostrasPausa = bloco.pausaDepoisMs * ParadeeVozes.SAMPLE_RATE / MS_POR_SEGUNDO
                    val silencio = pausaScratch?.takeIf { it.size >= amostrasPausa }
                        ?: FloatArray(amostrasPausa).also { pausaScratch = it }
                    silencio.fill(0f, 0, amostrasPausa)
                    filtro.aplicarNoLugar(silencio, amostrasPausa)
                    gravador.escrever(silencio, amostrasPausa)
                }
            }
            gravador.finalizar()
        }
    }

    /** Fonemiza um trecho com o espeak nativo (já inicializado) e devolve o IPA. Em debug, registra no log. */
    private fun fonemizar(trecho: String): String {
        val ipa = NativeParadee.espeakFonemas(trecho.toByteArray(Charsets.UTF_8))
            ?.toString(Charsets.UTF_8).orEmpty()
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) Log.d(TAG_G2P, ipa)
        return ipa
    }

    private fun criarSessao(spec: ParadeeVozes.Spec): Long {
        val modelo = ParadeeModelManager.arquivo(this, spec)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(THREADS_MIN, THREADS_MAX)
        val handle = NativeParadee.criarSessao(modelo.absolutePath, threads)
        if (handle == 0L) throw ErroDeSintese("não foi possível criar a sessão do modelo Paradee")
        sessoes[spec.arquivo] = handle
        while (sessoes.size > MAX_SESSOES) {
            val maisAntiga = sessoes.keys.first()
            NativeParadee.fecharSessao(sessoes.remove(maisAntiga) ?: 0L)
        }
        return handle
    }

    private companion object {
        const val TAG = "ParadeeSynthService"
        const val TAG_G2P = "ParadeeG2P"
        const val NOTIFICATION_ID = 2004
        const val LIMITE_TOKENS_POR_BLOCO = 250
        const val MAX_SESSOES = 2
        const val CAPACIDADE_INICIAL = 16
        const val FATOR_DE_CARGA = 0.75f
        const val THREADS_MIN = 2
        const val THREADS_MAX = 4
        const val SILENCIO_MS = 400
        const val MS_POR_SEGUNDO = 1000
        const val VELOCIDADE_MIN = 0.5f
        const val VELOCIDADE_MAX = 2f
    }
}

private const val MIN_AUDIO_BYTES_PARADEE = 500L

private fun conferirSaidaParadee(output: File) {
    if (!output.isFile || output.length() < MIN_AUDIO_BYTES_PARADEE) {
        output.delete()
        throw ErroDeSintese("WAV Paradee inválido (size=${output.length()})")
    }
}
