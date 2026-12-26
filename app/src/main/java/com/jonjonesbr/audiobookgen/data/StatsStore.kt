package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.content.SharedPreferences
import com.jonjonesbr.audiobookgen.domain.ChavesDeLivro
import com.jonjonesbr.audiobookgen.domain.DIAS_RETIDOS
import com.jonjonesbr.audiobookgen.domain.TotaisArquivados
import com.jonjonesbr.audiobookgen.domain.mesclarImportacao
import com.jonjonesbr.audiobookgen.domain.podarParaArquivo
import com.jonjonesbr.audiobookgen.domain.sequenciaDeDias
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val PREFS = "audiobookgen_prefs"
private const val KEY_DIAS = "stats_dias"
private const val KEY_LIVROS_CONCLUIDOS = "stats_livros_concluidos"
private const val KEY_TOTAIS_ARQUIVADOS = "stats_totais_arquivados"

// DateTimeFormatter é imutável e seguro entre threads (o SimpleDateFormat compartilhado não era: o player,
// a leitura guiada e o leitor gravam de threads diferentes).
private val formatoData = DateTimeFormatter.ISO_LOCAL_DATE

/** Serializa leitura-alteração-gravação: duas telas somando minutos juntas não perdem um dos registros. */
private val travaStats = Any()

/**
 * Estatísticas de leitura/escuta 100% locais (nada é enviado a servidor algum).
 *
 * Acumula minutos ouvidos (audiolivro convertido + leitura guiada) e minutos lidos por dia
 * (chave "yyyy-MM-dd", fuso do aparelho), mais o conjunto de livros já concluídos. Os dias
 * mais antigos que a janela de [DIAS_RETIDOS] são somados em [TotaisArquivados], então o total
 * nunca encolhe. Mesmo padrão de storage JSON-em-prefs do [RecentReadingsStore].
 */
object StatsStore {
    private const val JANELA_GRAFICO_DIAS = 7

    data class DiaStats(val data: String, val minutosOuvidos: Int, val minutosLidos: Int)
    data class Totais(
        val totalMinutosOuvidos: Int,
        val totalMinutosLidos: Int,
        val livrosConcluidos: Int,
        val streakDias: Int
    )

    /** Pausa só o que é novo: renomear, ler e restaurar o histórico continuam valendo. */
    private fun registroLigado(ctx: Context) = AppPrefs(ctx).registroDeEstatisticas.ligado

    /** A escuta continua com a tela de estatísticas aberta. A função devolvida encerra a observação. */
    internal fun observarMinutos(ctx: Context, atualizar: () -> Unit): () -> Unit {
        val prefs = prefsDe(ctx)
        val ouvinte = SharedPreferences.OnSharedPreferenceChangeListener { _, chave ->
            if (chave == KEY_DIAS) atualizar()
        }
        prefs.registerOnSharedPreferenceChangeListener(ouvinte)
        return { prefs.unregisterOnSharedPreferenceChangeListener(ouvinte) }
    }

    fun registrarMinutosOuvidos(ctx: Context, minutos: Int) = acumularMinutos(ctx, ouvidos = minutos, lidos = 0)

    fun registrarMinutosLidos(ctx: Context, minutos: Int) = acumularMinutos(ctx, ouvidos = 0, lidos = minutos)

    private fun acumularMinutos(ctx: Context, ouvidos: Int, lidos: Int) {
        if ((ouvidos <= 0 && lidos <= 0) || !registroLigado(ctx)) return
        synchronized(travaStats) { somarHoje(ctx, ouvidos, lidos) }
    }

    /** Migração de caminho (livro foi para a biblioteca): o livro concluído passa a ser identificado por [novo]. */
    fun renomearLivroConcluido(ctx: Context, antigo: String, novo: String) = synchronized(travaStats) {
        val atuais = carregarLivrosConcluidos(ctx)
        val migrados = ChavesDeLivro.migrarCaminhos(atuais, antigo, novo)
        if (migrados != atuais) salvarLivrosConcluidos(ctx, migrados)
    }

    /** Idempotente — um livro já registrado não é contado de novo. */
    fun registrarLivroConcluido(ctx: Context, caminho: String) {
        if (caminho.isBlank() || !registroLigado(ctx)) return
        synchronized(travaStats) {
            val atuais = carregarLivrosConcluidos(ctx)
            if (caminho !in atuais) salvarLivrosConcluidos(ctx, atuais + caminho)
        }
    }

    /** Total = o que já foi arquivado + os dias ainda retidos, para o número não encolher com a poda. */
    fun totais(ctx: Context): Totais {
        val (dias, arquivado) = synchronized(travaStats) { carregarDias(ctx) to carregarArquivado(ctx) }
        return Totais(
            totalMinutosOuvidos = arquivado.ouvidos + dias.sumOf { it.minutosOuvidos },
            totalMinutosLidos = arquivado.lidos + dias.sumOf { it.minutosLidos },
            livrosConcluidos = carregarLivrosConcluidos(ctx).size,
            streakDias = calcularStreak(dias)
        )
    }

    /** Últimos 7 dias, mais antigo primeiro, zero-preenchidos onde não houve atividade. */
    fun ultimosSeteDias(ctx: Context): List<DiaStats> {
        val porData = carregarDias(ctx).associateBy { it.data }
        val hoje = LocalDate.now()
        return (JANELA_GRAFICO_DIAS - 1 downTo 0).map { offset ->
            val data = formatoData.format(hoje.minusDays(offset.toLong()))
            porData[data] ?: DiaStats(data, 0, 0)
        }
    }

    /** JSON com dias, livros concluídos e totais arquivados, para backup completo (Fase 5). */
    fun paraJson(ctx: Context): String = synchronized(travaStats) {
        JSONObject()
            .put("dias", diasParaJsonArray(carregarDias(ctx)))
            .put("livrosConcluidos", JSONArray(carregarLivrosConcluidos(ctx)))
            .put("totaisArquivados", arquivadoParaJson(carregarArquivado(ctx)))
            .toString()
    }

    /**
     * Importa de um backup sem perder nem dobrar histórico: vale o arquivo com `ate` mais recente
     * (ver [mesclarImportacao]). Livros concluídos vira união dos dois conjuntos. Backup antigo,
     * sem `totaisArquivados`, conta como arquivo zerado e não apaga o que já existe aqui.
     */
    fun importarMerge(ctx: Context, json: String) {
        val obj = try { JSONObject(json) } catch (_: Exception) { return }
        synchronized(travaStats) { mesclarBackup(ctx, obj) }
    }
}

private fun prefsDe(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

/** Dias consecutivos com pelo menos 1 minuto ouvido ou lido (ver [sequenciaDeDias]). */
private fun calcularStreak(dias: List<StatsStore.DiaStats>): Int {
    val comAtividade = dias.filter { it.minutosOuvidos > 0 || it.minutosLidos > 0 }
        .mapNotNull { runCatching { LocalDate.parse(it.data, formatoData) }.getOrNull() }
        .toSet()
    return sequenciaDeDias(comAtividade, LocalDate.now())
}

private fun carregarDias(ctx: Context): List<StatsStore.DiaStats> {
    val raw = prefsDe(ctx).getString(KEY_DIAS, "[]") ?: "[]"
    return lerListaProtegida(prefsDe(ctx), KEY_DIAS, raw) {
        diasDeJsonArray(JSONArray(raw))
    }
}

private fun carregarArquivado(ctx: Context): TotaisArquivados {
    val raw = prefsDe(ctx).getString(KEY_TOTAIS_ARQUIVADOS, null) ?: return TotaisArquivados(0, 0, null)
    return lerListaProtegida(prefsDe(ctx), KEY_TOTAIS_ARQUIVADOS, raw) {
        listOf(arquivadoDeJson(JSONObject(raw)))
    }.firstOrNull() ?: TotaisArquivados(0, 0, null)
}

/** Dias e arquivo na mesma edição: a poda nunca grava um sem o outro. */
private fun salvarEstado(ctx: Context, dias: List<StatsStore.DiaStats>, arquivado: TotaisArquivados) {
    prefsDe(ctx).edit()
        .putString(KEY_DIAS, diasParaJsonArray(dias).toString())
        .putString(KEY_TOTAIS_ARQUIVADOS, arquivadoParaJson(arquivado).toString())
        .apply()
}

private fun carregarLivrosConcluidos(ctx: Context): List<String> {
    val raw = prefsDe(ctx).getString(KEY_LIVROS_CONCLUIDOS, "[]") ?: "[]"
    return lerListaProtegida(prefsDe(ctx), KEY_LIVROS_CONCLUIDOS, raw) {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf { s -> s.isNotBlank() } }
    }
}

private fun salvarLivrosConcluidos(ctx: Context, livros: List<String>) {
    prefsDe(ctx).edit().putString(KEY_LIVROS_CONCLUIDOS, JSONArray(livros).toString()).apply()
}

private fun somarHoje(ctx: Context, ouvidos: Int, lidos: Int) {
    val dias = carregarDias(ctx).toMutableList()
    val hoje = formatoData.format(LocalDate.now())
    val idx = dias.indexOfFirst { it.data == hoje }
    if (idx >= 0) {
        val atual = dias[idx]
        dias[idx] = atual.copy(
            minutosOuvidos = atual.minutosOuvidos + ouvidos,
            minutosLidos = atual.minutosLidos + lidos
        )
    } else {
        dias.add(StatsStore.DiaStats(hoje, ouvidos, lidos))
    }
    val poda = podarParaArquivo(dias, DIAS_RETIDOS, carregarArquivado(ctx))
    salvarEstado(ctx, poda.retidos, poda.arquivado)
}

private fun mesclarBackup(ctx: Context, obj: JSONObject) {
    val importados = diasDeJsonArray(obj.optJSONArray("dias") ?: JSONArray())
    val arquivoImportado = arquivadoDeJson(obj.optJSONObject("totaisArquivados"))
    val poda = mesclarImportacao(carregarDias(ctx), carregarArquivado(ctx), importados, arquivoImportado)
    salvarEstado(ctx, poda.retidos, poda.arquivado)

    val livrosArr = obj.optJSONArray("livrosConcluidos") ?: JSONArray()
    val livrosImportados = (0 until livrosArr.length()).mapNotNull {
        livrosArr.optString(it, "").takeIf { s -> s.isNotBlank() }
    }
    salvarLivrosConcluidos(ctx, (carregarLivrosConcluidos(ctx) + livrosImportados).distinct())
}
