package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.content.SharedPreferences
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.VelocidadePorVoz

/**
 * Persiste a última voz/motor/velocidade usados na leitura guiada de cada livro (perfil por
 * documento), permitindo reaplicar ao reabrir em vez de depender só das preferências globais.
 *
 * A chave é o `caminho` do livro — mesmo padrão de [PlaybackProgressStore]. Formato
 * armazenado: "voz|motor|velocidade".
 */
object GuidedBookPrefsStore {
    private const val PREFS = "guided_book_prefs"
    /** Marca da passagem única das velocidades dos livros para o padrão de cada família de vozes. */
    private const val CHAVE_VELOCIDADE_POR_VOZ = "__velocidade_por_voz_v1"

    data class BookPrefs(val voz: String, val motor: String, val speedMult: Float)

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also(::passarParaVelocidadePorVoz)

    /**
     * Uma vez só: a velocidade gravada em cada livro vira o padrão da família da voz dele ([VelocidadePorVoz]).
     * Antes, todo livro gravava a velocidade única do app ao escolher a voz, mesmo sem ninguém mexer nela; sem
     * esta passagem, os livros já abertos nunca chegariam às velocidades novas. Depois dela, o ajuste vale.
     */
    private fun passarParaVelocidadePorVoz(sp: SharedPreferences) {
        if (sp.getBoolean(CHAVE_VELOCIDADE_POR_VOZ, false)) return
        val e = sp.edit().putBoolean(CHAVE_VELOCIDADE_POR_VOZ, true)
        sp.all.forEach { (caminho, valor) ->
            val partes = (valor as? String)?.split("|").orEmpty()
            val voz = partes.getOrNull(0).orEmpty()
            val motor = partes.getOrNull(1).orEmpty()
            if (voz.isNotBlank() && motor.isNotBlank() && partes.getOrNull(2)?.toFloatOrNull() != null) {
                e.putString(caminho, "$voz|$motor|${VelocidadePorVoz.padrao(motor, voz)}")
            }
        }
        e.apply()
    }

    /**
     * Velocidade do livro ao trocar a voz dele: a que ele já tinha, se a voz nova é da mesma família de vozes;
     * senão, a da família nova (a última ajustada nela, ou o padrão dela).
     */
    fun velocidadeAoTrocarVoz(atual: BookPrefs?, motor: String, voz: String, appPrefs: AppPrefs): Float {
        val familiaNova = VelocidadePorVoz.familia(motor, voz)
        return atual?.takeIf { VelocidadePorVoz.familia(it.motor, it.voz) == familiaNova }?.speedMult
            ?: appPrefs.guidedSpeedMultPara(motor, voz)
    }

    fun save(ctx: Context, caminho: String, voz: String, motor: String, speedMult: Float) {
        if (caminho.isBlank() || voz.isBlank() || motor.isBlank()) return
        prefs(ctx).edit().putString(caminho, "$voz|$motor|$speedMult").apply()
    }

    fun load(ctx: Context, caminho: String): BookPrefs? {
        if (caminho.isBlank()) return null
        val parts = prefs(ctx).getString(caminho, null)?.split("|") ?: emptyList()
        val voz = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
            ?.let(com.jonjonesbr.audiobookgen.tts.ParadeeVozes::migrarVozKokoroRemovida)
        val motor = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        val speedMult = parts.getOrNull(2)?.toFloatOrNull()
        return if (voz != null && motor != null && speedMult != null) {
            BookPrefs(voz, motor, speedMult)
        } else {
            null
        }
    }

    /** Remove o perfil de um livro — chamado quando o audiolivro é apagado da biblioteca. */
    fun remover(ctx: Context, caminho: String) {
        prefs(ctx).edit().remove(caminho).apply()
    }

    /** Migração de caminho (livro foi para a biblioteca): copia o perfil para [novo] sem sobrescrever o que já existe. */
    fun renomear(ctx: Context, antigo: String, novo: String) {
        val valor = prefs(ctx).getString(antigo, null) ?: return
        if (antigo != novo && !prefs(ctx).contains(novo)) prefs(ctx).edit().putString(novo, valor).apply()
    }

    /** Todos os perfis salvos (caminho -> "voz|motor|velocidade"), para backup. */
    fun exportarTudo(ctx: Context): Map<String, String> =
        prefs(ctx).all.mapNotNull { (chave, valor) -> (valor as? String)?.let { chave to it } }.toMap()

    /** Importa de um backup, sem sobrescrever perfis locais já existentes pro mesmo livro. */
    fun importarMerge(ctx: Context, entradas: Map<String, String>) {
        val local = prefs(ctx)
        entradas.forEach { (caminho, valor) ->
            if (!local.contains(caminho)) prefs(ctx).edit().putString(caminho, valor).apply()
        }
    }
}
