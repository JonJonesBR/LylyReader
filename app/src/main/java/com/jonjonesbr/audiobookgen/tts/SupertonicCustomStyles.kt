package com.jonjonesbr.audiobookgen.tts

import android.content.Context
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

    internal var substituirArquivo: (File, File) -> Unit = ::moverEstiloAtomicamente
    internal var removerArquivo: (File) -> Boolean = { it.delete() }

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

    private fun ler(context: Context): LeituraIndiceEstilos =
        lerIndiceEstilos(index(context), ::idValido) { file(context, it) != null }

    @Synchronized
    fun indiceDanificado(context: Context): Boolean = ler(context) is LeituraIndiceEstilos.Invalido

    @Synchronized
    fun list(context: Context): List<Style> = when (val leitura = ler(context)) {
        is LeituraIndiceEstilos.Ausente -> emptyList()
        is LeituraIndiceEstilos.Valido -> leitura.estilos
        is LeituraIndiceEstilos.Invalido -> leitura.validos
    }

    /** Valida e salva um JSON de estilo do Supertonic 3; devolve o registro criado. */
    @Synchronized
    fun add(context: Context, name: String, languageTag: String, isMale: Boolean, jsonBruto: String): Style {
        val validado = SupertonicCustomStyleValidator.validar(jsonBruto)
        val atuais = exigirIndiceEditavel(ler(context))
        val idiomaNormalizado = if (languageTag == LANG_MULTILINGUAL) LANG_MULTILINGUAL else LANG_PT
        val sufixo = if (idiomaNormalizado == LANG_PT) "-pt" else ""
        val id = PREFIX + UUID.randomUUID().toString().replace("-", "").take(ID_HEX_LEN) + sufixo
        val pasta = dir(context)
        val destino = File(pasta, "$id.json")
        gravarTextoEstiloAtomicamente(pasta, destino, validado.toString(), substituirArquivo)
        val estilo = Style(id, name.trim().ifEmpty { id }, idiomaNormalizado, isMale, System.currentTimeMillis())
        try {
            salvar(context, atuais + estilo)
        } catch (erro: Exception) {
            runCatching { removerArquivo(destino) }
            throw erro
        }
        return estilo
    }

    @Synchronized
    fun rename(context: Context, voiceId: String, newName: String) {
        val limpo = newName.trim()
        if (limpo.isEmpty()) return
        val atuais = exigirIndiceEditavel(ler(context))
        if (atuais.none { it.id == voiceId }) return
        salvar(context, atuais.map { if (it.id == voiceId) it.copy(name = limpo) else it })
    }

    /**
     * Remove o estilo persistindo primeiro o índice sem [voiceId] e só depois tentando remover
     * os arquivos. Devolve `false` se algum arquivo residual não pôde ser removido.
     */
    @Synchronized
    fun remove(context: Context, voiceId: String): Boolean {
        val atuais = exigirIndiceEditavel(ler(context))
        if (atuais.any { it.id == voiceId }) {
            salvar(context, atuais.filterNot { it.id == voiceId })
        }
        if (!idValido(voiceId)) return true
        val principal = File(dir(context), "$voiceId.json")
        val tmp = File(dir(context), "$voiceId.json.tmp")
        val okPrincipal = !principal.exists() || runCatching { removerArquivo(principal) }.getOrDefault(false)
        val okTmp = !tmp.exists() || runCatching { removerArquivo(tmp) }.getOrDefault(false)
        return okPrincipal && okTmp
    }

    private fun exigirIndiceEditavel(leitura: LeituraIndiceEstilos): List<Style> = when (leitura) {
        is LeituraIndiceEstilos.Ausente -> emptyList()
        is LeituraIndiceEstilos.Valido -> leitura.estilos
        is LeituraIndiceEstilos.Invalido ->
            throw IllegalStateException("Índice de estilos Supertonic 3 danificado.")
    }

    private fun salvar(context: Context, estilos: List<Style>) {
        gravarTextoEstiloAtomicamente(
            dir(context),
            index(context),
            serializarIndiceEstilos(estilos),
            substituirArquivo
        )
    }
}
