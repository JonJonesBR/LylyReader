package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.CHAVE_VERSAO_LIMPEZA_JSON
import com.jonjonesbr.audiobookgen.domain.ChavesDeLivro
import com.jonjonesbr.audiobookgen.domain.ItemMigrado
import com.jonjonesbr.audiobookgen.domain.VERSAO_DA_LIMPEZA
import com.jonjonesbr.audiobookgen.domain.reindexarItensDoLivro
import com.jonjonesbr.audiobookgen.domain.versaoDoJson
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Destaques (highlights) de trechos de texto na leitura (T3.5). Mesmo padrão de
 * armazenamento do [BookmarkStore] (SharedPreferences + JSON) — lista pequena por livro,
 * não justifica Room.
 */
object HighlightStore {
    // As funções que gravam são @Synchronized: leitura-alteração-gravação de duas telas ao mesmo tempo
    // não pode perder um registro.
    private const val PREFS = "audiobookgen_prefs"
    private const val KEY = "highlights"

    /** Destaque feito na tela: [trecho] é a faixa (índices) dentro do parágrafo [indiceParagrafo]. */
    data class NovoDestaque(
        val indiceParagrafo: Int,
        val trecho: IntRange,
        val nota: String = "",
        val textoDoTrecho: String = "",
    )

    /**
     * [trecho]: o texto destacado (guardado para conferir a migração da limpeza). [versaoLimpeza]: versão em que os
     * offsets foram gravados (ausente = 1).
     */
    data class Highlight(
        val id: String,
        val caminhoLivro: String,
        val indiceParagrafo: Int,
        val inicio: Int,
        val fim: Int,
        val nota: String,
        val ts: Long,
        val trecho: String = "",
        val versaoLimpeza: Int = 1,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val cache = CacheDeLista<Highlight> { raw -> paraLista(JSONArray(raw)) }

    /**
     * [trecho] é o intervalo de char offsets dentro do texto do parágrafo, EXCLUSIVO no fim
     * (construído com `inicio until fim`, no padrão de `String.substring`/`selectionEnd` do
     * Android) — NÃO um IntRange inclusive literal, que perderia o último caractere da marca.
     */
    @Synchronized
    fun adicionar(ctx: Context, caminhoLivro: String, novo: NovoDestaque) {
        if (caminhoLivro.isBlank() || novo.trecho.isEmpty()) return
        val highlight = Highlight(
            id = UUID.randomUUID().toString(),
            caminhoLivro = caminhoLivro,
            indiceParagrafo = novo.indiceParagrafo,
            inicio = novo.trecho.first,
            fim = novo.trecho.last + 1,
            nota = novo.nota,
            ts = System.currentTimeMillis(),
            trecho = novo.textoDoTrecho,
            versaoLimpeza = VERSAO_DA_LIMPEZA,
        )
        val atuais = loadAll(ctx)
        val mesclados = mesclarDestaque(atuais, highlight)
        if (mesclados != atuais) save(ctx, mesclados)
    }

    /**
     * Destaque igual a um existente (mesmo livro, parágrafo e intervalo) não vira outro. Com [novo] sem nota a lista
     * fica como está; com nota, a nota e a data do existente são trocadas e o id dele é mantido. Intervalos diferentes,
     * ainda que sobrepostos, continuam sendo destaques separados.
     */
    internal fun mesclarDestaque(atuais: List<Highlight>, novo: Highlight): List<Highlight> {
        val indice = atuais.indexOfFirst {
            it.caminhoLivro == novo.caminhoLivro && it.indiceParagrafo == novo.indiceParagrafo &&
                it.inicio == novo.inicio && it.fim == novo.fim
        }
        return when {
            indice < 0 -> atuais + novo
            novo.nota.isBlank() -> atuais
            else -> atuais.toMutableList().also { it[indice] = atuais[indice].copy(nota = novo.nota, ts = novo.ts) }
        }
    }

    /**
     * Migração da divisão do PDF: os destaques do livro passam para o parágrafo proporcional. Os offsets do trecho
     * ficam como estão (não há texto guardado para reencontrar o trecho); a leitura limita o intervalo ao parágrafo.
     * Nenhum destaque é apagado.
     */
    @Synchronized
    fun reindexarParagrafos(ctx: Context, caminhoLivro: String, totalSalvo: Int, totalAtual: Int) {
        val atuais = loadAll(ctx)
        val doLivro = atuais.filter { it.caminhoLivro == caminhoLivro }
        if (doLivro.isEmpty()) return
        val reindexados = reindexarItensDoLivro(
            doLivro, { it.indiceParagrafo }, { h, indice -> h.copy(indiceParagrafo = indice) }, totalSalvo, totalAtual
        ).iterator()
        save(ctx, atuais.map { if (it.caminhoLivro == caminhoLivro) reindexados.next() else it })
    }

    @Synchronized
    fun editarNota(ctx: Context, id: String, nota: String) {
        val atuais = loadAll(ctx)
        val indice = atuais.indexOfFirst { it.id == id }
        if (indice < 0 || atuais[indice].nota == nota) return
        val novos = atuais.toMutableList()
        novos[indice] = atuais[indice].copy(nota = nota, ts = System.currentTimeMillis())
        save(ctx, novos)
    }

    @Synchronized
    fun remover(ctx: Context, id: String) {
        save(ctx, loadAll(ctx).filter { it.id != id })
    }

    /**
     * Migração da limpeza: os destaques da [versaoAntiga] do livro passam para o parágrafo e os offsets novos
     * ([migrados], pelo id) e para a versão atual. Destaque sem entrada em [migrados] fica como está; nenhum é apagado.
     */
    @Synchronized
    fun aplicarMigracaoDaLimpeza(
        ctx: Context,
        caminhoLivro: String,
        versaoAntiga: Int,
        migrados: Map<String, ItemMigrado>,
        versaoNova: Int = VERSAO_DA_LIMPEZA,
    ) {
        val atuais = loadAll(ctx)
        val novos = atuais.map { h ->
            val migrado = migrados[h.id]
            if (h.caminhoLivro == caminhoLivro && h.versaoLimpeza == versaoAntiga && migrado != null) {
                h.copy(
                    indiceParagrafo = migrado.indice,
                    inicio = migrado.inicio,
                    fim = migrado.fim,
                    // Sem trecho novo (falha do Python), o trecho que já estava gravado fica: nunca grava vazio.
                    trecho = migrado.trecho.ifEmpty { h.trecho },
                    versaoLimpeza = versaoNova,
                )
            } else {
                h
            }
        }
        if (novos != atuais) save(ctx, novos)
    }

    /** Migração de caminho (livro foi para a biblioteca): os destaques passam a apontar para [novo]. */
    @Synchronized
    fun renomearLivro(ctx: Context, antigo: String, novo: String) {
        val atuais = loadAll(ctx)
        val migrados = ChavesDeLivro.migrarLista(atuais, antigo, novo, { it.caminhoLivro }) { h, c -> h.copy(caminhoLivro = c) }
        if (migrados != atuais) save(ctx, migrados)
    }

    /** Apaga os destaques do livro (livro removido da biblioteca). */
    @Synchronized
    fun removerDoLivro(ctx: Context, caminhoLivro: String) {
        val atuais = loadAll(ctx)
        val restantes = atuais.filter { it.caminhoLivro != caminhoLivro }
        if (restantes.size != atuais.size) save(ctx, restantes)
    }

    fun listarPara(ctx: Context, caminhoLivro: String): List<Highlight> =
        loadAll(ctx).filter { it.caminhoLivro == caminhoLivro }

    fun loadAll(ctx: Context): List<Highlight> {
        val raw = prefs(ctx).getString(KEY, "[]") ?: "[]"
        return lerListaProtegida(prefs(ctx), KEY, raw, cache::obter)
    }

    /** JSON com todos os destaques, para backup completo (Fase 5). */
    fun paraJson(ctx: Context): String = paraJsonArray(loadAll(ctx)).toString()

    /** Importa de um backup, mesclando: só adiciona destaques cujo id ainda não existe localmente. */
    @Synchronized
    fun importarMerge(ctx: Context, json: String) {
        val importados = try {
            paraLista(JSONArray(json))
        } catch (_: Exception) {
            return
        }
        val atuais = loadAll(ctx)
        val idsAtuais = atuais.map { it.id }.toSet()
        val novos = importados.filter { it.id !in idsAtuais }
        if (novos.isNotEmpty()) save(ctx, atuais + novos)
    }

    private fun paraLista(arr: JSONArray): List<Highlight> =
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id", "")
            if (id.isBlank()) null else Highlight(
                id = id,
                caminhoLivro = o.optString("caminhoLivro", ""),
                indiceParagrafo = o.optInt("indiceParagrafo", 0),
                inicio = o.optInt("inicio", 0),
                fim = o.optInt("fim", 0),
                nota = o.optString("nota", ""),
                ts = o.optLong("ts", 0L),
                trecho = o.optString("trecho", ""),
                versaoLimpeza = versaoDoJson(o),
            )
        }

    private fun paraJsonArray(list: List<Highlight>): JSONArray {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("caminhoLivro", it.caminhoLivro)
                    .put("indiceParagrafo", it.indiceParagrafo)
                    .put("inicio", it.inicio)
                    .put("fim", it.fim)
                    .put("nota", it.nota)
                    .put("ts", it.ts)
                    .put("trecho", it.trecho)
                    .put(CHAVE_VERSAO_LIMPEZA_JSON, it.versaoLimpeza)
            )
        }
        return arr
    }

    private fun save(ctx: Context, list: List<Highlight>) {
        prefs(ctx).edit().putString(KEY, paraJsonArray(list).toString()).apply()
    }
}
