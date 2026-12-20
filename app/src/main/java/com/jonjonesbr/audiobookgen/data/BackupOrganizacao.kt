package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.ui.MAX_NOME_COLECAO
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val CAMPO_ID = "id"
private const val CAMPO_FAVORITO = "favorito"
private const val CAMPO_COLECAO = "colecao"
private val camposPermitidos = setOf(CAMPO_ID, CAMPO_FAVORITO, CAMPO_COLECAO)

/**
 * Contrato e armazenamento opcional de favoritos e coleções para backup.
 * Persiste apenas identificador de conteúdo, favorito e nome da coleção (sem caminhos, capas, arquivos ou autor).
 * Sem integração com o ZIP nem com a UI nesta etapa.
 */
internal object BackupOrganizacao {
    private const val PENDENTE = "organizacao_pendente_"

    internal data class OrganizacaoLivro(
        val id: String,
        val favorito: Boolean,
        val colecao: String?
    ) {
        val temOrganizacao: Boolean get() = favorito || colecao != null

        fun paraJson(): JSONObject = JSONObject().apply {
            put(CAMPO_ID, id)
            put(CAMPO_FAVORITO, favorito)
            if (colecao != null) put(CAMPO_COLECAO, colecao)
        }
    }

    internal data class PlanoImportacao(
        val pendentes: List<OrganizacaoLivro>,
        val aplicarNosLivros: List<OrganizacaoLivro>
    )

    internal fun decodificar(texto: String): Map<String, OrganizacaoLivro> {
        val lista = JSONArray(texto)
        val resultado = LinkedHashMap<String, OrganizacaoLivro>()
        for (i in 0 until lista.length()) {
            val item = lista.getJSONObject(i)
            val org = decodificarItem(item)
            require(org.id !in resultado) { "ID duplicado na organização: ${org.id}" }
            resultado[org.id] = org
        }
        return resultado
    }

    fun valido(texto: String): Boolean = try {
        decodificar(texto)
        true
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: JSONException) {
        false
    }

    /**
     * Regra conservadora de merge:
     * - Nunca desmarca favorito nem substitui coleção de um livro que já possui organização local.
     * - Em livro presente sem nenhuma organização, só aplica se houver confirmação explícita.
     * - Não confunde favorito=false / colecao=null com autorização para alterar preferência.
     */
    fun aplicarSeConservador(
        local: LivroBiblioteca,
        backup: OrganizacaoLivro,
        confirmadoSemOrganizacao: Boolean
    ): LivroBiblioteca {
        val localOrganizado = local.favorito || local.colecao != null
        val podeAplicar = !localOrganizado && confirmadoSemOrganizacao && backup.temOrganizacao
        return if (podeAplicar) {
            local.copy(favorito = backup.favorito, colecao = backup.colecao)
        } else {
            local
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE)

    fun exportar(ctx: Context): String {
        val lista = JSONArray()
        val presentes = HashSet<String>()
        BibliotecaStore.listarSincrono(ctx).forEach { livro ->
            presentes.add(livro.id)
            if (idDeLivroValido(livro.id) && (livro.favorito || livro.colecao != null)) {
                lista.put(OrganizacaoLivro(livro.id, livro.favorito, livro.colecao).paraJson())
            }
        }
        prefs(ctx).all.forEach { (chave, valor) ->
            decodificarPendente(chave, valor, presentes)?.let { org -> lista.put(org.paraJson()) }
        }
        return lista.toString()
    }

    fun planejarImportacao(
        ctx: Context,
        texto: String,
        confirmadoSemOrganizacao: Boolean
    ): PlanoImportacao {
        val livros = BibliotecaStore.listarSincrono(ctx).associateBy { it.id }
        val prefs = prefs(ctx)
        val pendentes = ArrayList<OrganizacaoLivro>()
        val aplicarNosLivros = ArrayList<OrganizacaoLivro>()
        decodificar(texto).forEach { (id, org) ->
            val local = livros[id]
            when {
                !org.temOrganizacao -> Unit
                local == null -> if (!prefs.contains(PENDENTE + id)) pendentes.add(org)
                confirmadoSemOrganizacao && !local.favorito && local.colecao == null -> aplicarNosLivros.add(org)
            }
        }
        return PlanoImportacao(pendentes = pendentes, aplicarNosLivros = aplicarNosLivros)
    }

    fun gravarPendentes(ctx: Context, lista: List<OrganizacaoLivro>): Int {
        val editor = prefs(ctx).edit()
        var gravados = 0
        lista.forEach { org ->
            if (idDeLivroValido(org.id) && org.temOrganizacao) {
                editor.putString(PENDENTE + org.id, org.paraJson().toString())
                gravados++
            }
        }
        if (gravados > 0) editor.apply()
        return gravados
    }

    fun pendente(ctx: Context, id: String): OrganizacaoLivro? =
        if (!idDeLivroValido(id)) {
            null
        } else {
            prefs(ctx).getString(PENDENTE + id, null)?.let { json ->
                runCatching { decodificar("[$json]")[id] }.getOrNull()
            }
        }

    fun removerPendente(ctx: Context, id: String) {
        if (!idDeLivroValido(id)) return
        prefs(ctx).edit().remove(PENDENTE + id).apply()
    }
}

private fun decodificarPendente(
    chave: String,
    valor: Any?,
    presentes: Set<String>
): BackupOrganizacao.OrganizacaoLivro? {
    val prefixo = "organizacao_pendente_"
    val id = chave.removePrefix(prefixo)
    val elegivel = chave.startsWith(prefixo) &&
        valor is String &&
        id !in presentes &&
        idDeLivroValido(id)
    return if (!elegivel) {
        null
    } else {
        runCatching { BackupOrganizacao.decodificar("[$valor]")[id] }.getOrNull()?.takeIf { it.temOrganizacao }
    }
}

private fun decodificarItem(item: JSONObject): BackupOrganizacao.OrganizacaoLivro {
    val chaves = item.keys()
    while (chaves.hasNext()) {
        require(chaves.next() in camposPermitidos) { "Campo não permitido na organização" }
    }
    val id = item.opt(CAMPO_ID) as? String
    require(id != null && idDeLivroValido(id)) { "ID de livro inválido" }
    val favorito = item.opt(CAMPO_FAVORITO) as? Boolean
    require(favorito != null) { "Campo favorito deve ser booleano" }
    val colecao = decodificarColecao(item)
    return BackupOrganizacao.OrganizacaoLivro(id = id, favorito = favorito, colecao = colecao)
}

private fun decodificarColecao(item: JSONObject): String? {
    if (!item.has(CAMPO_COLECAO) || item.isNull(CAMPO_COLECAO)) return null
    val bruto = item.opt(CAMPO_COLECAO) as? String
    require(bruto != null) { "Campo colecao deve ser texto" }
    val limpo = bruto.trim()
    require(limpo.isNotEmpty() && limpo.length <= MAX_NOME_COLECAO) {
        "Nome de coleção inválido"
    }
    return limpo
}
