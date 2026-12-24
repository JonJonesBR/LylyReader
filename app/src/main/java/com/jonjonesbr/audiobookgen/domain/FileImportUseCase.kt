package com.jonjonesbr.audiobookgen.domain

object ImportedFileNamePolicy {
    fun safeCacheName(rawName: String, fallbackName: String, mimeType: String?): String {
        val base = rawName
            .ifBlank { fallbackName }
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim()
            .let { if (it.all { c -> c == '.' }) "" else it }  // "." e ".." apontariam para pastas
            .ifBlank { "documento" }
        if (ehFormatoSuportado(base)) return base

        val mimeExtension = formatoDe("", mimeType)?.extensoes?.first()
        return if (mimeExtension != null) "$base.$mimeExtension" else base
    }
}
