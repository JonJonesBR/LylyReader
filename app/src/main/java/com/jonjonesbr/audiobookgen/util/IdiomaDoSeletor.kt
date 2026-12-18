package com.jonjonesbr.audiobookgen.util

/** Escolhe o idioma recomendado sem alterar a voz selecionada. */
object IdiomaDoSeletor {
    fun resolver(
        voices: List<VoiceOption>, idiomaLivro: String?, idiomaVozDoLivro: String?, idiomaInterface: String
    ): String {
        val candidatos = listOf(idiomaLivro, idiomaVozDoLivro, idiomaInterface)
        return candidatos.firstOrNull { idioma ->
            idioma != null && VoiceCatalog.agruparPorIdiomaPreferido(voices, idioma).recomendadas.isNotEmpty()
        } ?: idiomaInterface
    }
}
