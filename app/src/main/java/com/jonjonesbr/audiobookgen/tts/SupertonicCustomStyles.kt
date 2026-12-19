package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Estilos de voz personalizados (`.json`) importados pelo usuário para o Supertonic 3.
 *
 * Ficam em pasta própria (`filesDir/supertonic_custom_styles`), separada do pacote `v3`,
 * para que apagar ou baixar o modelo de novo nunca remova os estilos importados.
 * O sufixo `-pt` no id faz [com.jonjonesbr.audiobookgen.domain.idiomaNativoSupertonic] forçar `lang="pt"`;
 * sem sufixo, o idioma é detectado pelo texto (multilíngue).
 */
object SupertonicCustomStyles {
    const val PREFIX = "supertonic-v3-custom-"
    const val LANG_PT = "pt-BR"
    const val LANG_MULTILINGUAL = "multilingual"
    private const val INDEX_FILE = "index.json"
    private const val ID_HEX_LEN = 8
    private val ID_REGEX = Regex("^${PREFIX}[a-f0-9]{$ID_HEX_LEN}(-pt)?$")

    data class Style(
        val id: String,
        val name: String,
        val languageTag: String,
        val isMale: Boolean,
        val createdAt: Long
    )

    fun isCustom(voiceId: String): Boolean = voiceId.startsWith(PREFIX)

    fun idValido(voiceId: String): Boolean = ID_REGEX.matches(voiceId)

    fun dir(context: Context): File = File(context.filesDir, "supertonic_custom_styles")

    private fun index(context: Context): File = File(dir(context), INDEX_FILE)

    fun file(context: Context, voiceId: String): File? {
        if (!idValido(voiceId)) return null
        return File(dir(context), "$voiceId.json").takeIf { it.isFile && it.length() > 0L }
    }

    @Synchronized
    fun list(context: Context): List<Style> {
        val arquivo = index(context)
        if (!arquivo.isFile) return emptyList()
        return runCatching {
            val itens = JSONArray(arquivo.readText(Charsets.UTF_8))
            (0 until itens.length()).mapNotNull { i ->
                val o = itens.getJSONObject(i)
                val estilo = Style(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    languageTag = o.optString("language", LANG_PT),
                    isMale = o.optBoolean("isMale", false),
                    createdAt = o.optLong("created")
                )
                estilo.takeIf { file(context, it.id) != null }
            }
        }.getOrDefault(emptyList())
    }

    /** Valida e salva um JSON de estilo do Supertonic 3; devolve o registro criado. */
    @Synchronized
    fun add(context: Context, name: String, languageTag: String, isMale: Boolean, jsonBruto: String): Style {
        val validado = SupertonicCustomStyleValidator.validar(jsonBruto)
        val idiomaNormalizado = if (languageTag == LANG_MULTILINGUAL) LANG_MULTILINGUAL else LANG_PT
        val sufixo = if (idiomaNormalizado == LANG_PT) "-pt" else ""
        val id = PREFIX + UUID.randomUUID().toString().replace("-", "").take(ID_HEX_LEN) + sufixo
        val pasta = dir(context).apply { mkdirs() }
        val destino = File(pasta, "$id.json")
        val tmp = File(pasta, "$id.json.tmp")
        tmp.writeText(validado.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(destino)) {
            tmp.copyTo(destino, overwrite = true)
            tmp.delete()
        }
        val estilo = Style(id, name.trim().ifEmpty { id }, idiomaNormalizado, isMale, System.currentTimeMillis())
        salvar(context, list(context) + estilo)
        return estilo
    }

    @Synchronized
    fun rename(context: Context, voiceId: String, newName: String) {
        val limpo = newName.trim()
        if (limpo.isEmpty()) return
        salvar(context, list(context).map { if (it.id == voiceId) it.copy(name = limpo) else it })
    }

    @Synchronized
    fun remove(context: Context, voiceId: String) {
        if (idValido(voiceId)) {
            File(dir(context), "$voiceId.json").delete()
            File(dir(context), "$voiceId.json.tmp").delete()
        }
        salvar(context, list(context).filterNot { it.id == voiceId })
    }

    private fun salvar(context: Context, estilos: List<Style>) {
        val itens = JSONArray()
        estilos.forEach {
            itens.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("language", it.languageTag)
                    .put("isMale", it.isMale)
                    .put("created", it.createdAt)
            )
        }
        dir(context).mkdirs()
        index(context).writeText(itens.toString(), Charsets.UTF_8)
    }
}
