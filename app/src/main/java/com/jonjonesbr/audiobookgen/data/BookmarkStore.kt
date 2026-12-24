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

object BookmarkStore {
    // As funções que gravam são @Synchronized: leitura-alteração-gravação de duas telas ao mesmo tempo
    // não pode perder um registro.
    private const val PREFS = "audiobookgen_prefs"
    private const val KEY = "bookmarks"

    /** [versaoLimpeza]: versão da limpeza em que [indiceParagrafo] foi gravado (ausente = 1). */
    data class Bookmark(
        val id: String,
        val caminhoLivro: String,
        val nome: String,
        val indiceParagrafo: Int,
        val ts: Long,
        val versaoLimpeza: Int = 1,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val cache = CacheDeLista<Bookmark> { raw -> paraLista(JSONArray(raw)) }

    @Synchronized
    fun adicionar(ctx: Context, caminhoLivro: String, nome: String, indiceParagrafo: Int) {
        if (caminhoLivro.isBlank()) return
        val bookmark = Bookmark(
            id = UUID.randomUUID().toString(),
            caminhoLivro = caminhoLivro,
            nome = nome,
            indiceParagrafo = indiceParagrafo,
            ts = System.currentTimeMillis(),
            versaoLimpeza = VERSAO_DA_LIMPEZA,
        )
        val atuais = loadAll(ctx)
        save(ctx, atuais + bookmark)
    }

    /**
     * Migração da limpeza: os marcadores da [versaoAntiga] do livro passam para o parágrafo novo ([migrados], pelo id)
     * e para a versão atual. Marcador sem entrada em [migrados] fica como está.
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
        val novos = atuais.map { b ->
            val migrado = migrados[b.id]
            if (b.caminhoLivro == caminhoLivro && b.versaoLimpeza == versaoAntiga && migrado != null) {
                b.copy(indiceParagrafo = migrado.indice, versaoLimpeza = versaoNova)
            } else {
                b
            }
        }
        if (novos != atuais) save(ctx, novos)
    }

    @Synchronized
    fun remover(ctx: Context, id: String) {
        save(ctx, loadAll(ctx).filter { it.id != id })
    }

    /** Migração de caminho (livro foi para a biblioteca): os marcadores passam a apontar para [novo]. */
    @Synchronized
    fun renomearLivro(ctx: Context, antigo: String, novo: String) {
        val atuais = loadAll(ctx)
        val migrados = ChavesDeLivro.migrarLista(atuais, antigo, novo, { it.caminhoLivro }) { b, c -> b.copy(caminhoLivro = c) }
        if (migrados != atuais) save(ctx, migrados)
    }

    /** Migração da divisão do PDF: os marcadores do livro passam para o parágrafo proporcional. Nenhum é apagado. */
    @Synchronized
    fun reindexarParagrafos(ctx: Context, caminhoLivro: String, totalSalvo: Int, totalAtual: Int) {
        val atuais = loadAll(ctx)
        val doLivro = atuais.filter { it.caminhoLivro == caminhoLivro }
        if (doLivro.isEmpty()) return
        val reindexados = reindexarItensDoLivro(
            doLivro, { it.indiceParagrafo }, { b, indice -> b.copy(indiceParagrafo = indice) }, totalSalvo, totalAtual
        ).iterator()
        save(ctx, atuais.map { if (it.caminhoLivro == caminhoLivro) reindexados.next() else it })
    }

    /** Apaga os marcadores do livro (livro removido da biblioteca). */
    @Synchronized
    fun removerDoLivro(ctx: Context, caminhoLivro: String) {
        val atuais = loadAll(ctx)
        val restantes = atuais.filter { it.caminhoLivro != caminhoLivro }
        if (restantes.size != atuais.size) save(ctx, restantes)
    }

    fun listarPara(ctx: Context, caminhoLivro: String): List<Bookmark> =
        loadAll(ctx).filter { it.caminhoLivro == caminhoLivro }

    fun loadAll(ctx: Context): List<Bookmark> {
        val raw = prefs(ctx).getString(KEY, "[]") ?: "[]"
        return lerListaProtegida(prefs(ctx), KEY, raw, cache::obter)
    }

    /** JSON com todos os marcadores, para backup completo (Fase 5). */
    fun paraJson(ctx: Context): String = paraJsonArray(loadAll(ctx)).toString()

    /** Importa de um backup, mesclando: só adiciona marcadores cujo id ainda não existe localmente. */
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

    private fun paraLista(arr: JSONArray): List<Bookmark> =
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id", "")
            if (id.isBlank()) null else Bookmark(
                id = id,
                caminhoLivro = o.optString("caminhoLivro", ""),
                nome = o.optString("nome", ""),
                indiceParagrafo = o.optInt("indiceParagrafo", 0),
                ts = o.optLong("ts", 0L),
                versaoLimpeza = versaoDoJson(o),
            )
        }

    private fun paraJsonArray(list: List<Bookmark>): JSONArray {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject()
                .put("id", it.id)
                .put("caminhoLivro", it.caminhoLivro)
                .put("nome", it.nome)
                .put("indiceParagrafo", it.indiceParagrafo)
                .put("ts", it.ts)
                .put(CHAVE_VERSAO_LIMPEZA_JSON, it.versaoLimpeza))
        }
        return arr
    }

    private fun save(ctx: Context, list: List<Bookmark>) {
        prefs(ctx).edit().putString(KEY, paraJsonArray(list).toString()).apply()
    }
}
