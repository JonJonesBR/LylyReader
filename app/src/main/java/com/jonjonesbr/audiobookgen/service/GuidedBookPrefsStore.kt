package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.content.SharedPreferences
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.VelocidadePorVoz
import kotlin.math.abs

/**
 * Persiste a última voz/motor/velocidade usados na leitura guiada de cada livro (perfil por
 * documento), permitindo reaplicar ao reabrir em vez de depender só das preferências globais.
 *
 * A chave é o `caminho` do livro — mesmo padrão de [PlaybackProgressStore]. Formato
 * armazenado: "voz|motor|velocidade|v2" (sem o "|v2", um perfil anterior à velocidade por família).
 */
object GuidedBookPrefsStore {
    private const val PREFS = "guided_book_prefs"
    /**
     * Quarto campo dos perfis gravados com a velocidade por família de vozes. Um perfil sem ele é anterior: a
     * velocidade dele pode ser só a velocidade única que o app gravava ao escolher a voz (ver [velocidadeDoLegado]).
     */
    private const val MARCA_POR_FAMILIA = "v2"
    private const val CAMPO_MARCA = 3
    private const val PADRAO_ANTIGO = 0.9f
    private const val PADRAO_ANTIGO_POCKET = 0.85f
    private const val TOLERANCIA = 1e-4f

    data class BookPrefs(val voz: String, val motor: String, val speedMult: Float)

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Velocidade de um perfil anterior à velocidade por família. Antes, todo livro gravava a velocidade única do
     * app ao escolher a voz, mesmo sem ninguém mexer nela: essa (0,9, a 0,85 do Pocket ou a única gravada) vira a
     * da família da voz. Outro valor foi escolhido para o livro e fica. Vale também para perfis de backups antigos.
     */
    private fun velocidadeDoLegado(ctx: Context, voz: String, motor: String, velocidade: Float): Float {
        val appPrefs = AppPrefs(ctx)
        val automaticas = listOfNotNull(
            PADRAO_ANTIGO,
            PADRAO_ANTIGO_POCKET.takeIf { VelocidadePorVoz.familia(motor, voz) == VelocidadePorVoz.POCKET },
            appPrefs.velocidadeGuiadaUnicaAntiga
        )
        val automatica = automaticas.any { abs(it - velocidade) < TOLERANCIA }
        return if (automatica) appPrefs.guidedSpeedMultPara(motor, voz) else velocidade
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
        prefs(ctx).edit().putString(caminho, "$voz|$motor|$speedMult|$MARCA_POR_FAMILIA").apply()
    }

    fun load(ctx: Context, caminho: String): BookPrefs? {
        val parts = if (caminho.isBlank()) emptyList() else prefs(ctx).getString(caminho, null)?.split("|").orEmpty()
        val voz = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
            ?.let(com.jonjonesbr.audiobookgen.tts.ParadeeVozes::migrarVozKokoroRemovida)
            ?.let(com.jonjonesbr.audiobookgen.util.VoiceCatalog::migrarVozEdgeRemovida)
        val motor = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        val gravada = parts.getOrNull(2)?.toFloatOrNull()
        if (voz == null || motor == null || gravada == null) return null
        val speedMult = if (parts.getOrNull(CAMPO_MARCA) == MARCA_POR_FAMILIA) {
            gravada
        } else {
            velocidadeDoLegado(ctx, voz, motor, gravada).also { save(ctx, caminho, voz, motor, it) }
        }
        return BookPrefs(voz, motor, speedMult)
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
