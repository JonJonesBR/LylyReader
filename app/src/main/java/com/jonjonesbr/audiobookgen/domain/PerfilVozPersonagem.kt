package com.jonjonesbr.audiobookgen.domain

import java.util.Locale
import kotlin.math.pow

/**
 * Ajuste opcional de timbre e entonação aplicado sobre a voz base de um personagem.
 * Permite criar vozes distintas para cada personagem mesmo usando poucas vozes do mesmo motor TTS.
 *
 * - [tomMeiosTons]: deslocamento de tom em passos de meio semitom (`-6..+6` → `-3,0..+3,0` semitons).
 * - [agudosDb]: suavização de agudos em dB (`0..12`), útil para vozes mais quentes/graves.
 * - [velocidadePct]: variação relativa de ritmo/entonação em % (`-15..+15`).
 */
data class PerfilVozPersonagem(
    val tomMeiosTons: Int = 0,
    val agudosDb: Int = 0,
    val velocidadePct: Int = 0
) {
    val ativo: Boolean
        get() = tomMeiosTons != 0 || agudosDb != 0 || velocidadePct != 0

    val fatorDeTom: Float
        get() = 2.0.pow(tomMeiosTons / MEIOS_TONS_POR_OITAVA).toFloat()

    val fatorVelocidade: Float
        get() = (1f + velocidadePct / CEM_FLOAT).coerceIn(VELOCIDADE_FATOR_MIN, VELOCIDADE_FATOR_MAX)

    fun normalizado(): PerfilVozPersonagem = PerfilVozPersonagem(
        tomMeiosTons = tomMeiosTons.coerceIn(TOM_MIN, TOM_MAX),
        agudosDb = agudosDb.coerceIn(AGUDOS_MIN, AGUDOS_MAX),
        velocidadePct = velocidadePct.coerceIn(VELOCIDADE_MIN_PCT, VELOCIDADE_MAX_PCT)
    )

    /** Resumo compacto exibido junto ao nome da voz (ex.: `tom -1,0 st · -5%`), ou null se padrão. */
    fun resumoCurto(): String? {
        if (!ativo) return null
        val partes = mutableListOf<String>()
        if (tomMeiosTons != 0) {
            partes += String.format(Locale.getDefault(), "%+.1f st", tomMeiosTons / 2f)
        }
        if (velocidadePct != 0) {
            partes += String.format(Locale.getDefault(), "%+d%%", velocidadePct)
        }
        if (agudosDb > 0) {
            partes += "-${agudosDb} dB"
        }
        return partes.joinToString(" · ")
    }

    companion object {
        const val TOM_MIN = -6
        const val TOM_MAX = 6
        const val AGUDOS_MIN = 0
        const val AGUDOS_MAX = 12
        const val VELOCIDADE_MIN_PCT = -15
        const val VELOCIDADE_MAX_PCT = 15

        private const val MEIOS_TONS_POR_OITAVA = 24.0
        private const val CEM_FLOAT = 100f
        private const val VELOCIDADE_FATOR_MIN = 0.85f
        private const val VELOCIDADE_FATOR_MAX = 1.15f

        val PADRAO = PerfilVozPersonagem()

        /**
         * Variações sutis e naturais atribuídas automaticamente quando uma mesma voz base precisa
         * ser reaproveitada por mais de um personagem do mesmo gênero.
         */
        val VARIACOES_AUTOMATICAS: List<PerfilVozPersonagem> = listOf(
            PerfilVozPersonagem(tomMeiosTons = -2, agudosDb = 2, velocidadePct = -5),
            PerfilVozPersonagem(tomMeiosTons = 2, agudosDb = 0, velocidadePct = 6),
            PerfilVozPersonagem(tomMeiosTons = -4, agudosDb = 5, velocidadePct = -7),
            PerfilVozPersonagem(tomMeiosTons = 3, agudosDb = 0, velocidadePct = 4),
            PerfilVozPersonagem(tomMeiosTons = -1, agudosDb = 0, velocidadePct = 8),
            PerfilVozPersonagem(tomMeiosTons = 1, agudosDb = 4, velocidadePct = -8),
            PerfilVozPersonagem(tomMeiosTons = -5, agudosDb = 6, velocidadePct = -4),
            PerfilVozPersonagem(tomMeiosTons = 4, agudosDb = 2, velocidadePct = 2)
        )

        /**
         * Escolhe a variação automática para o [indiceUso]-ésimo personagem usando a mesma voz base.
         * Índice 0 mantém a voz natural; a partir de 1 alterna variações distintas de tom/ritmo.
         */
        fun variacaoParaUso(indiceUso: Int): PerfilVozPersonagem? =
            if (indiceUso <= 0) {
                null
            } else {
                VARIACOES_AUTOMATICAS[(indiceUso - 1) % VARIACOES_AUTOMATICAS.size]
            }
    }
}
