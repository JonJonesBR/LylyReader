package com.jonjonesbr.audiobookgen.util

/** Escolhe o idioma recomendado sem alterar a voz selecionada. */
object IdiomaDoSeletor {
    fun resolver(
        voices: List<VoiceOption>, idiomaLivro: String?, idiomaVozDoLivro: String?, idiomaInterface: String
    ): String {
        // O detector identifica a língua, mas não distingue variantes regionais.
        val idiomaBase = idiomaLivro?.substringBefore('-')
        val candidatos = listOfNotNull(idiomaLivro, idiomaBase, idiomaVozDoLivro).distinct()
        return candidatos.firstOrNull { idioma ->
            VoiceCatalog.agruparPorIdiomaPreferido(voices, idioma).recomendadas.isNotEmpty()
        } ?: idiomaInterface
    }
}
