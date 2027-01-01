package com.jonjonesbr.audiobookgen.tts

import android.content.Intent
import android.os.IBinder
import java.io.File

/**
 * Motor Tiny-Voca (ONNX Runtime; espeak-ng no Haple, dizione-ptbr no SemFence) hospedado no processo
 * `:tinyvoca`, fora da UI e do player.
 */
class TinyVocaSynthService : ServicoDeVozIsolada(NOTIFICATION_ID) {
    // Uma sessão ONNX por pacote, em ordem de uso (LRU): passando de MAX_SESSOES, a menos usada é fechada.
    private val sessoes = LinkedHashMap<String, Long>(CAPACIDADE_INICIAL, FATOR_DE_CARGA, true)
    private var espeakIniciado = false

    // Léxico e tabela do dizione-ptbr: lidos uma vez (lazy), só quando uma voz SemFence é usada.
    private val dizione: DizionePtbr by lazy {
        DizionePtbr(
            { assets.open("dizione-ptbr/lexicon.tsv") },
            { assets.open("dizione-ptbr/open_table.json") },
        )
    }

    private val binder = object : ITinyVocaSynthService.Stub() {
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            speed: Float,
            paraReproducao: Boolean
        ): String = executar(paraReproducao, "síntese Tiny-Voca (voz=$voiceId)") {
            sintetizarNoMotor(text, voiceId, outPath, speed)
            ""
        }

        override fun preAquecer(voiceId: String): String =
            executar(false, "pré-aquecimento Tiny-Voca (voz=$voiceId)", entrarEmPrimeiroPlano = false) {
                prepararVoz(voiceId)
                ""
            }
    }

    override val nomeParaLog = TAG

    override fun onBind(intent: Intent?): IBinder = binder

    override fun temModeloCarregado(): Boolean = sessoes.isNotEmpty()

    override fun liberarModelo() {
        sessoes.values.forEach { NativeTinyVoca.fecharSessao(it) }
        sessoes.clear()
    }

    private fun prepararVoz(voiceId: String): Pair<TinyVocaVozes.Spec, TinyVocaVozes.Pacote> {
        cancelarAlivio()
        val spec = TinyVocaVozes.spec(voiceId)
            ?: throw ErroDeSintese("voz Tiny-Voca não reconhecida: $voiceId")
        val pacote = TinyVocaVozes.pacote(spec.pacoteId)
            ?.takeIf { it.id in sessoes || TinyVocaModelManager.isReady(this, it.id) }
            ?: throw ErroDeSintese("pacote Tiny-Voca ausente ou não instalado")
        if (pacote.usaEspeak) iniciarEspeak() else dizione
        if (pacote.id !in sessoes) criarSessao(pacote)
        return spec to pacote
    }

    /** Sintetiza no motor (chamar com a trava). Erros esperados saem como [ErroDeSintese]. */
    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String, speed: Float) {
        val (spec, pacote) = prepararVoz(voiceId)

        val velocidade = speed.coerceIn(VELOCIDADE_MIN, VELOCIDADE_MAX)
        val output = File(outPath)
        output.parentFile?.mkdirs()
        val audios = dividirParaByom(text).mapNotNull { frase -> sintetizarFrase(pacote, spec, frase, velocidade) }
        if (audios.isEmpty()) {
            // Nada falável no trecho: um silêncio curto no lugar do áudio.
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
        } else {
            escreverComLimiteDePico(
                audios, TinyVocaVozes.SAMPLE_RATE, output, PAUSA_ENTRE_FRASES_MS, PICO_MAXIMO
            )
        }
        conferirSaidaTinyVoca(output)
    }

    private fun iniciarEspeak() {
        if (espeakIniciado) return
        val dadosEspeak = EspeakDados.garantir(this)
        val erro = NativeTinyVoca.espeakIniciar(dadosEspeak.absolutePath, VOZ_ESPEAK)
        if (erro.isNotEmpty()) throw ErroDeSintese(erro)
        espeakIniciado = true
    }

    /** Sintetiza uma frase; devolve null se ela não tem o que pronunciar. */
    private fun sintetizarFrase(
        pacote: TinyVocaVozes.Pacote,
        spec: TinyVocaVozes.Spec,
        frase: String,
        velocidade: Float
    ): FloatArray? {
        val (ids, acento) = (if (pacote.usaEspeak) sequenciaHaple(frase) else sequenciaSemFence(frase))
            ?: return null
        val handle = sessoes[pacote.id] ?: criarSessao(pacote)
        return NativeTinyVoca.sintetizar(handle, ids, acento, spec.indiceVoz, velocidade)
            ?: throw ErroDeSintese("o Tiny-Voca não gerou áudio válido")
    }

    private fun sequenciaHaple(frase: String): Pair<LongArray, LongArray>? {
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
        return TinyVocaHapleTokens.tokenizar(pecas)?.let { it.ids to it.stress }
    }

    @Suppress("SwallowedException")
    private fun sequenciaSemFence(frase: String): Pair<LongArray, LongArray>? =
        try {
            dizione.phonemize(frase).let { it.ids to it.tonica }
        } catch (e: NadaParaPronunciar) {
            null
        }

    private fun criarSessao(pacote: TinyVocaVozes.Pacote): Long {
        val modelo = TinyVocaModelManager.modelo(this, pacote)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(THREADS_MIN, THREADS_MAX)
        val handle = NativeTinyVoca.criarSessao(modelo.absolutePath, threads)
        if (handle == 0L) throw ErroDeSintese("não foi possível criar a sessão do modelo Tiny-Voca")
        sessoes[pacote.id] = handle
        while (sessoes.size > MAX_SESSOES) {
            val maisAntiga = sessoes.keys.first()
            NativeTinyVoca.fecharSessao(sessoes.remove(maisAntiga) ?: 0L)
        }
        return handle
    }

    private companion object {
        const val TAG = "TinyVocaSynthService"
        const val NOTIFICATION_ID = 2006
        const val VOZ_ESPEAK = "pt-br"
        const val MAX_SESSOES = 2
        const val CAPACIDADE_INICIAL = 16
        const val FATOR_DE_CARGA = 0.75f
        const val THREADS_MIN = 2
        const val THREADS_MAX = 4
        const val SILENCIO_MS = 400
        const val PAUSA_ENTRE_FRASES_MS = 250
        const val PICO_MAXIMO = 0.99f
        const val VELOCIDADE_MIN = 0.5f
        const val VELOCIDADE_MAX = 2f
    }
}

private const val MIN_AUDIO_BYTES_TINY_VOCA = 500L

private fun conferirSaidaTinyVoca(output: File) {
    if (!output.isFile || output.length() < MIN_AUDIO_BYTES_TINY_VOCA) {
        output.delete()
        throw ErroDeSintese("WAV Tiny-Voca inválido (size=${output.length()})")
    }
}
