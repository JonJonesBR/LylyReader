package com.jonjonesbr.audiobookgen.domain

import org.json.JSONException
import org.json.JSONObject
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/**
 * Estimativa de tempo da geração de audiolivro, com a velocidade medida neste aparelho.
 *
 * [medicoes] vem de `velocidade_motores.json` (gravado pelo lado Python): `ms_por_char` é o tempo
 * de parede da conversão dividido pelo número de caracteres. Motor sem medição usa valor de
 * referência aproximado ([REFERENCIA_MS_POR_CHAR]), marcado como aproximado para a UI.
 */
class EstimativaDeGeracao(private val medicoes: Map<String, MedicaoMotor>) {

    /** Duração estimada; [aproximada] é true quando veio do valor de referência, não de medição. */
    data class Estimativa(val duracao: Duration, val aproximada: Boolean)

    fun estimar(totalChars: Int, motor: String): Duration? {
        val medicao = medicoes[motor] ?: return null
        if (totalChars <= 0) return Duration.ZERO
        return (totalChars * medicao.msPorChar).milliseconds
    }

    /** Medição do aparelho quando existe; senão, a referência aproximada; null se o motor é desconhecido. */
    fun estimativa(totalChars: Int, motor: String): Estimativa? {
        estimar(totalChars, motor)?.let { return Estimativa(it, aproximada = false) }
        val referencia = REFERENCIA_MS_POR_CHAR[motor] ?: return null
        return Estimativa((totalChars.coerceAtLeast(0) * referencia).milliseconds, aproximada = true)
    }

    /** Indica se há ao menos um motor local com amostra real gravada neste aparelho. */
    fun temMedicoesLocaisReais(): Boolean =
        medicoes.any { (motor, medicao) -> motor in MOTORES_LOCAIS && medicao.amostras >= 1 }

    /**
     * Classificação curta de ritmo para um motor local já medido neste aparelho.
     * Retorna null para motores de nuvem ou quando ainda não há amostras reais (`amostras < 1`).
     */
    fun ritmoMedido(voz: String, ehGemini: Boolean = false): RitmoMedidoMotor? {
        val motor = motorDaVoz(voz, ehGemini)?.takeIf { it in MOTORES_LOCAIS }
        val medicao = motor?.let { medicoes[it] }?.takeIf { it.amostras >= 1 }
        return when {
            medicao == null -> null
            medicao.msPorChar <= MS_POR_CHAR_TEMPO_REAL -> RitmoMedidoMotor.TEMPO_REAL
            medicao.msPorChar <= MS_POR_CHAR_MODERADO -> RitmoMedidoMotor.MODERADO
            else -> RitmoMedidoMotor.LENTO
        }
    }

    companion object {
        const val ARQUIVO = "velocidade_motores.json"
        // ~15 caracteres/s de fala (~66,7 ms de áudio por caractere): até 65 ms/char acompanha tempo real.
        internal const val MS_POR_CHAR_TEMPO_REAL = 65.0
        internal const val MS_POR_CHAR_MODERADO = 130.0

        /** Valores de referência (ms por caractere) usados quando o aparelho ainda não mediu o motor. */
        val REFERENCIA_MS_POR_CHAR: Map<String, Double> = mapOf(
            "edge" to 1.5,
            "android" to 15.0,
            "onnx" to 40.0,
            "piper" to 20.0,
            "kokoro" to 110.0,
            "pocket" to 60.0,
            "paradee" to 8.0,
            // Tiny-Voca (RTF ~0,07 Haple e ~0,12 SemFence; ms por caractere equivalentes).
            "tinyvoca-haple" to 5.0,
            "tinyvoca-semfence" to 8.0,
            // KittenTTS 2 (medido no Redmi: Pico 0,255; Nano 0,476).
            "kitten-pico" to 16.0,
            "kitten-nano" to 30.0,
            // Sem medição no aparelho ainda: valor provisório até o motor ser medido (velocidade_motores).
            "phonon" to 50.0,
            "moss" to 90.0,
            // NeuTTS Mini 1 (~RTF 0,13 em CPU ARM64; ~9 ms por caractere).
            "neutts" to 9.0,
            // ZONOS3-Mini medido no Helio G99 (62 ms por caractere, perto do tempo real).
            "zonos" to 62.0,
            // Pokka medido no Helio G99: Mini 27 ms por caractere; 421M 75 ms (este, lento, como o Kokoro).
            "pokka-mini" to 27.0,
            "pokka-421m" to 75.0
        )

        /** Motores que rodam no aparelho (sem rede). Para estes, uma geração longa merece aviso. */
        private val MOTORES_LOCAIS = setOf(
            "android", "onnx", "piper", "kokoro", "pocket", "paradee", "phonon", "moss", "neutts", "zonos",
            "pokka-mini", "pokka-421m",
            "tinyvoca-haple", "tinyvoca-semfence", "kitten-pico", "kitten-nano"
        )

        /**
         * Motor que sintetiza [voz], na mesma ordem de despacho de tts.py::converter_tts_auto.
         * "piper-" vem antes de "::" porque as vozes Piper são pacotes "piper-...::main-pt".
         * Null para motores de nuvem sem estimativa local (ElevenLabs, OpenRouter e Gemini).
         * Gemini não tem prefixo (as vozes são nomes como "Aoede"): quem chama informa com [ehGemini].
         */
        @Suppress("CyclomaticComplexMethod") // um `when` plano por prefixo de voz
        fun motorDaVoz(voz: String, ehGemini: Boolean = false): String? = when {
            ehGemini -> null
            voz.startsWith("android::") -> "android"
            voz.startsWith("supertonic-") -> "onnx"
            voz.startsWith("piper-") -> "piper"
            voz.startsWith("pocket-") -> "pocket"
            voz.startsWith("phonon-") -> "phonon"
            voz.startsWith("moss-ptbr-") -> "moss"
            voz.startsWith("neutts-") -> "neutts"
            voz.startsWith("zonos3-") -> "zonos"
            voz.startsWith("pokka-mini-") -> "pokka-mini"
            voz.startsWith("pokka-421m-") -> "pokka-421m"
            voz.startsWith("tinyvoca-haple") -> "tinyvoca-haple"
            voz.startsWith("tinyvoca-semfence") -> "tinyvoca-semfence"
            voz.startsWith("kitten-pico-") -> "kitten-pico"
            voz.startsWith("kitten-nano-") -> "kitten-nano"
            ParadeeVozes.ehParadee(ParadeeVozes.migrarVozKokoroRemovida(voz)) -> "paradee"
            "::" in voz -> "kokoro"
            voz.startsWith("elevenlabs-") ||
                voz.startsWith("openrouter-") ||
                voz.startsWith("openai-") ||
                voz.startsWith("azure-") -> null
            else -> "edge"
        }

        /** Aviso só para motor local com geração acima de uma hora. */
        fun deveAvisarLento(motor: String?, duracao: Duration): Boolean =
            motor != null && motor in MOTORES_LOCAIS && duracao > 1.hours

        private const val EDGE_MB_POR_CHAR = 0.0004

        /**
         * Consumo aproximado (em MB) do Edge TTS para [totalChars] caracteres.
         * Considera ~15 caracteres/s de fala e MP3 a 48 kbps (~0,4 KB/caractere).
         * Retorna null quando [motor] não é "edge" ou [totalChars] <= 0.
         */
        fun estimarConsumoEdgeMb(totalChars: Int, motor: String?): Int? {
            if (motor != "edge" || totalChars <= 0) return null
            return kotlin.math.ceil(totalChars * EDGE_MB_POR_CHAR).toInt().coerceAtLeast(1)
        }

        /**
         * Texto da duração, sem abreviações (o TalkBack lê "horas" e "minutos" por extenso).
         * Arredonda para o minuto mais próximo, com mínimo de 1 minuto.
         */
        fun formatar(
            duracao: Duration,
            rotuloHoras: (Int) -> String,
            rotuloMinutos: (Int) -> String,
            juntar: (String, String) -> String
        ): String {
            val minutosTotais = ((duracao.inWholeSeconds + 30) / 60).toInt().coerceAtLeast(1)
            val horas = minutosTotais / 60
            val minutos = minutosTotais % 60
            return when {
                horas == 0 -> rotuloMinutos(minutos)
                minutos == 0 -> rotuloHoras(horas)
                else -> juntar(rotuloHoras(horas), rotuloMinutos(minutos))
            }
        }

        /** Lê o arquivo de medições; arquivo ausente, vazio ou corrompido vira "sem medições". */
        @Suppress("TooGenericExceptionCaught", "SwallowedException") // arquivo ilegível vira estimativa vazia
        fun lerDoArquivo(arquivo: File): EstimativaDeGeracao {
            return try {
                if (!arquivo.isFile) EstimativaDeGeracao(emptyMap()) else parse(arquivo.readText())
            } catch (e: Exception) {
                EstimativaDeGeracao(emptyMap())
            }
        }

        /** Parse tolerante: entradas inválidas (sem número, zero, negativo) são ignoradas. */
        @Suppress("SwallowedException") // JSON inválido vira estimativa vazia, sem propagar o erro de parse
        fun parse(json: String?): EstimativaDeGeracao {
            if (json.isNullOrBlank()) return EstimativaDeGeracao(emptyMap())
            val raiz = try {
                JSONObject(json)
            } catch (e: JSONException) {
                return EstimativaDeGeracao(emptyMap())
            }
            val medicoes = mutableMapOf<String, MedicaoMotor>()
            for (motor in raiz.keys()) {
                val entrada = raiz.optJSONObject(motor) ?: continue
                val msPorChar = entrada.optDouble("ms_por_char", Double.NaN)
                if (!msPorChar.isFinite() || msPorChar <= 0.0) continue
                medicoes[motor] = MedicaoMotor(msPorChar, entrada.optInt("amostras", 0).coerceAtLeast(0))
            }
            return EstimativaDeGeracao(medicoes)
        }
    }
}

/** Medição de um motor: ms de conversão por caractere e quantas conversões entraram na média. */
data class MedicaoMotor(val msPorChar: Double, val amostras: Int)

/** Faixa de velocidade real medida para um motor local neste aparelho. */
enum class RitmoMedidoMotor {
    TEMPO_REAL,
    MODERADO,
    LENTO
}
