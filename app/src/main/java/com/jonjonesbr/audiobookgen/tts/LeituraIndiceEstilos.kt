package com.jonjonesbr.audiobookgen.tts

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal sealed class LeituraIndiceEstilos {
    data object Ausente : LeituraIndiceEstilos()
    data class Valido(val estilos: List<SupertonicCustomStyles.Style>) : LeituraIndiceEstilos()
    data class Invalido(val validos: List<SupertonicCustomStyles.Style>) : LeituraIndiceEstilos()
}

internal fun moverEstiloAtomicamente(origem: File, destino: File) {
    Files.move(
        origem.toPath(),
        destino.toPath(),
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING,
    )
}

internal fun gravarTextoEstiloAtomicamente(
    pasta: File,
    destino: File,
    conteudo: String,
    substituir: (File, File) -> Unit
) {
    pasta.mkdirs()
    val tmp = File(pasta, "${destino.name}.${UUID.randomUUID()}.tmp")
    try {
        FileOutputStream(tmp).use { stream ->
            stream.write(conteudo.toByteArray(Charsets.UTF_8))
            stream.flush()
            stream.fd.sync()
        }
        substituir(tmp, destino)
    } finally {
        if (tmp.exists()) runCatching { tmp.delete() }
    }
}

internal fun exigirIndiceEstilosEditavel(leitura: LeituraIndiceEstilos): List<SupertonicCustomStyles.Style> =
    when (leitura) {
        is LeituraIndiceEstilos.Ausente -> emptyList()
        is LeituraIndiceEstilos.Valido -> leitura.estilos
        is LeituraIndiceEstilos.Invalido -> error("Índice de estilos Supertonic 3 danificado.")
    }

internal fun lerIndiceEstilos(
    arquivo: File,
    idValido: (String) -> Boolean,
    arquivoEstiloExiste: (String) -> Boolean
): LeituraIndiceEstilos = if (!arquivo.isFile) {
    LeituraIndiceEstilos.Ausente
} else {
    val itens = runCatching { JSONArray(arquivo.readText(Charsets.UTF_8)) }.getOrNull()
    if (itens == null) {
        LeituraIndiceEstilos.Invalido(emptyList())
    } else {
        interpretarArrayEstilos(itens, idValido, arquivoEstiloExiste)
    }
}

private fun interpretarArrayEstilos(
    itens: JSONArray,
    idValido: (String) -> Boolean,
    arquivoEstiloExiste: (String) -> Boolean
): LeituraIndiceEstilos {
    val validos = mutableListOf<SupertonicCustomStyles.Style>()
    val idsVistos = mutableSetOf<String>()
    var houveInvalido = false
    for (i in 0 until itens.length()) {
        val obj = itens.optJSONObject(i)
        val estilo = obj?.let { interpretarEstilo(it, idValido, arquivoEstiloExiste) }
        val aceito = estilo != null && idsVistos.add(estilo.id)
        if (aceito) validos.add(estilo) else houveInvalido = true
    }
    return if (houveInvalido) LeituraIndiceEstilos.Invalido(validos) else LeituraIndiceEstilos.Valido(validos)
}

private fun interpretarEstilo(
    obj: JSONObject,
    idValido: (String) -> Boolean,
    arquivoEstiloExiste: (String) -> Boolean
): SupertonicCustomStyles.Style? {
    val id = obj.optString("id", "")
    val name = obj.optString("name", "").trim()
    val ok = id.isNotEmpty() && idValido(id) && name.isNotEmpty() && arquivoEstiloExiste(id)
    return if (!ok) {
        null
    } else {
        SupertonicCustomStyles.Style(
            id = id,
            name = name,
            languageTag = obj.optString("language", SupertonicCustomStyles.LANG_PT),
            isMale = obj.optBoolean("isMale", false),
            createdAt = obj.optLong("created")
        )
    }
}

internal fun serializarIndiceEstilos(estilos: List<SupertonicCustomStyles.Style>): String {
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
    return itens.toString()
}
