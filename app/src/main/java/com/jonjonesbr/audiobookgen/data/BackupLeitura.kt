package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.CHAVE_VERSAO_LIMPEZA_JSON
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.versaoDoJson
import org.json.JSONArray
import org.json.JSONObject

/** Usa o mesmo identificador de conteúdo da biblioteca. Nenhum caminho vem do ZIP. */
internal object BackupLeitura {
    private val idValido = Regex("[a-f0-9]{16}")
    private const val PENDENTE = "leitura_pendente_"

    /** [limpeza]: versão da limpeza da posição (ausente no backup = 1). */
    private data class Leitura(val posicao: Int, val total: Int, val limpeza: Int = 1) {
        fun json(id: String): JSONObject =
            JSONObject().put("id", id).put("posicao", posicao).put("total", total)
                .put(CHAVE_VERSAO_LIMPEZA_JSON, limpeza)
    }

    private fun decodificar(texto: String): Map<String, Leitura> {
        val lista = JSONArray(texto)
        val leituras = mutableMapOf<String, Leitura>()
        for (i in 0 until lista.length()) {
            val item = lista.getJSONObject(i)
            val id = item.get("id") as? String
            val posicao = item.get("posicao") as? Int
            val total = item.get("total") as? Int
            require(id != null && idValido.matches(id) && id !in leituras)
            require(posicao != null && total != null && posicao in 0 until total)
            leituras[id] = Leitura(posicao, total, versaoDoJson(item))
        }
        return leituras
    }

    fun valido(texto: String): Boolean = try {
        decodificar(texto)
        true
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: org.json.JSONException) {
        false
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE)

    // Recupera também uma interrupção entre a gravação de livro.json e a vinculação.
    private fun caminhos(ctx: Context) = BibliotecaStore.listarSincrono(ctx).associate {
        vincular(ctx, it)
        it.id to BibliotecaStore.arquivoDo(ctx, it).absolutePath
    }

    @Synchronized
    fun exportar(ctx: Context): String {
        val lista = JSONArray()
        val livros = caminhos(ctx)
        val app = AppPrefs(ctx)
        livros.forEach { (id, caminho) ->
            val posicao = app.posicaoLeitura(caminho, -1)
            val total = app.totalParagrafosLeitura(caminho)
            if (idValido.matches(id) && posicao in 0 until total) {
                lista.put(Leitura(posicao, total, app.versaoLimpeza(caminho)).json(id))
            }
        }
        prefs(ctx).all.forEach { (chave, valor) ->
            if (chave.startsWith(PENDENTE) && chave.removePrefix(PENDENTE) !in livros && valor is String) {
                lista.put(JSONObject(valor))
            }
        }
        return lista.toString()
    }

    /** O usuário pode restaurar o ZIP antes de transferir os arquivos dos livros. */
    @Synchronized
    fun importar(ctx: Context, texto: String): Int {
        val livros = caminhos(ctx)
        val app = AppPrefs(ctx)
        val prefs = prefs(ctx)
        val editor = prefs.edit()
        val novos = decodificar(texto).count { (id, leitura) ->
            val caminho = livros[id]
            when {
                prefs.contains(PENDENTE + id) -> false
                caminho == null -> {
                    editor.putString(PENDENTE + id, leitura.json(id).toString())
                    true
                }
                else -> app.restaurarLeitura(caminho, leitura.posicao, leitura.total, leitura.limpeza)
            }
        }
        editor.apply()
        return novos
    }

    @Synchronized
    fun vincular(ctx: Context, livro: LivroBiblioteca) {
        val chave = PENDENTE + livro.id
        val prefs = prefs(ctx)
        val json = prefs.getString(chave, null) ?: return
        val leitura = decodificar("[$json]").getValue(livro.id)
        val caminho = BibliotecaStore.arquivoDo(ctx, livro).absolutePath
        AppPrefs(ctx).restaurarLeitura(caminho, leitura.posicao, leitura.total, leitura.limpeza)
        prefs.edit().remove(chave).apply()
    }
}
