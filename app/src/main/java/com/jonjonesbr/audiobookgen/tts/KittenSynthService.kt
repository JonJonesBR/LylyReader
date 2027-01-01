package com.jonjonesbr.audiobookgen.tts

import android.content.Intent
import android.os.IBinder
import java.io.File

/**
 * Motor KittenTTS 2 (ONNX Runtime + espeak-ng 1.52) hospedado no processo `:kitten`,
 * fora da UI e do player.
 */
class KittenSynthService : ServicoDeVozIsolada(NOTIFICATION_ID) {
    private val sessoes = LinkedHashMap<String, Long>(CAPACIDADE_INICIAL, FATOR_DE_CARGA, true)
    private val vocabs = HashMap<String, Map<Char, Long>>()
    private val estilos = HashMap<String, Pair<FloatArray, Int>>()
    private var vozEspeakAtual: String? = null

    private class VozKittenPreparada(
        val pacote: KittenVozes.Pacote,
        val vocab: Map<Char, Long>,
        val dadosEstilo: FloatArray,
        val nLinhas: Int,
    )

    private val binder = object : IKittenSynthService.Stub() {
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            speed: Float,
            paraReproducao: Boolean,
        ): String = executar(paraReproducao, "síntese KittenTTS 2 (voz=$voiceId)") {
            sintetizarNoMotor(text, voiceId, outPath, speed)
            ""
        }

        override fun preAquecer(voiceId: String): String =
            executar(false, "pré-aquecimento KittenTTS 2 (voz=$voiceId)", entrarEmPrimeiroPlano = false) {
                prepararVoz(voiceId)
                ""
            }
    }

    override val nomeParaLog = TAG

    override fun onBind(intent: Intent?): IBinder = binder

    override fun temModeloCarregado(): Boolean =
        sessoes.isNotEmpty() || vocabs.isNotEmpty() || estilos.isNotEmpty()

    override fun liberarModelo() {
        sessoes.values.forEach { NativeKitten.fecharSessao(it) }
        sessoes.clear()
        vocabs.clear()
        estilos.clear()
    }

    private fun prepararVoz(voiceId: String): VozKittenPreparada {
        cancelarAlivio()
        val spec = KittenVozes.spec(voiceId)
            ?: throw ErroDeSintese("voz KittenTTS 2 não reconhecida: $voiceId")
        val pacote = KittenVozes.pacote(spec.pacoteId)
            ?.takeIf { it.id in sessoes || KittenModelManager.isReady(this, it.id) }
            ?: throw ErroDeSintese("pacote KittenTTS 2 ausente ou não instalado")

        iniciarEspeak(spec.vozEspeak)
        val vocab = vocabs.getOrPut(pacote.id) {
            val arq = KittenModelManager.arquivo(this, pacote, ARQUIVO_VOCAB)
            KittenTokens.lerVocab(arq.readText(Charsets.UTF_8))
        }
        val chaveEstilo = "${pacote.id}:${spec.chaveVoz}:${spec.arquivoVozes}"
        val (dadosEstilo, nLinhas) = estilos.getOrPut(chaveEstilo) {
            val npz = KittenModelManager.arquivo(this, pacote, spec.arquivoVozes)
            KittenVozesNpz.carregarEstilo(npz, spec.chaveVoz)
        }
        if (pacote.id !in sessoes) criarSessao(pacote)
        return VozKittenPreparada(pacote, vocab, dadosEstilo, nLinhas)
    }

    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String, speed: Float) {
        val preparada = prepararVoz(voiceId)

        val velocidade = speed.coerceIn(VELOCIDADE_MIN, VELOCIDADE_MAX)
        val output = File(outPath)
        output.parentFile?.mkdirs()
        val frases = dividirParaByom(text)
        val estiloScratch = FloatArray(KittenTokens.DIM_ESTILO)
        val audios = frases.mapIndexedNotNull { idx, frase ->
            sintetizarFrase(
                preparada.pacote,
                preparada.vocab,
                preparada.dadosEstilo,
                preparada.nLinhas,
                estiloScratch,
                frase,
                velocidade,
                manterInicio = idx == 0,
            )
        }
        if (audios.isEmpty()) {
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
        } else {
            escreverComLimiteDePico(
                audios, KittenVozes.SAMPLE_RATE, output, KittenTokens.PAUSA_ENTRE_FRASES_MS, PICO_MAXIMO
            )
        }
        conferirSaida(output)
    }

    private fun iniciarEspeak(vozEspeak: String) {
        if (vozEspeakAtual == vozEspeak) return
        val dadosEspeak = EspeakDados.garantir(this)
        val erro = NativeKitten.espeakIniciar(dadosEspeak.absolutePath, vozEspeak)
        if (erro.isNotEmpty()) throw ErroDeSintese(erro)
        vozEspeakAtual = vozEspeak
    }

    @Suppress("LongParameterList")
    private fun sintetizarFrase(
        pacote: KittenVozes.Pacote,
        vocab: Map<Char, Long>,
        dadosEstilo: FloatArray,
        nLinhas: Int,
        estiloScratch: FloatArray,
        frase: String,
        velocidade: Float,
        manterInicio: Boolean,
    ): FloatArray? {
        val norm = KittenTokens.fonemizarPreservandoPontuacao(frase) { trecho ->
            NativeKitten.espeakFonemas(trecho.toByteArray(Charsets.UTF_8))
                ?.toString(Charsets.UTF_8).orEmpty()
        }
        val ids = KittenTokens.tokenizar(norm, vocab) ?: return null
        val styleIdx = KittenTokens.indiceEstilo(ids.size, nLinhas)
        KittenVozesNpz.copiarLinha(dadosEstilo, styleIdx, estiloScratch)
        val handle = sessoes[pacote.id] ?: criarSessao(pacote)
        return NativeKitten.sintetizar(handle, ids, estiloScratch, velocidade, manterInicio)
            ?: throw ErroDeSintese("o KittenTTS 2 não gerou áudio válido")
    }

    private fun conferirSaida(output: File) {
        if (!output.isFile || output.length() < MIN_AUDIO_BYTES) {
            output.delete()
            throw ErroDeSintese("WAV KittenTTS 2 inválido (size=${output.length()})")
        }
    }

    private fun criarSessao(pacote: KittenVozes.Pacote): Long {
        val modelo = KittenModelManager.modelo(this, pacote)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(THREADS_MIN, pacote.threads)
        val handle = NativeKitten.criarSessaoOpcoes(
            modelo.absolutePath, threads, usarXnnpack = false, usarArena = pacote.usarArena,
        )
        if (handle == 0L) throw ErroDeSintese("não foi possível criar a sessão do modelo KittenTTS 2")
        sessoes[pacote.id] = handle
        while (sessoes.size > MAX_SESSOES) {
            val maisAntiga = sessoes.keys.first()
            NativeKitten.fecharSessao(sessoes.remove(maisAntiga) ?: 0L)
        }
        return handle
    }

    private companion object {
        const val TAG = "KittenSynthService"
        const val NOTIFICATION_ID = 2007
        const val ARQUIVO_VOCAB = "vocab.json"
        const val MIN_AUDIO_BYTES = 500L
        const val MAX_SESSOES = 2
        const val THREADS_MIN = 2
        const val CAPACIDADE_INICIAL = 16
        const val FATOR_DE_CARGA = 0.75f
        const val SILENCIO_MS = 400
        const val PICO_MAXIMO = 0.99f
        const val VELOCIDADE_MIN = 0.5f
        const val VELOCIDADE_MAX = 2f
    }
}
