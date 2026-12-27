package com.jonjonesbr.audiobookgen.domain

import java.io.File

/**
 * Arquivos de um único pedido. O MP3 do Python já é exclusivo e fica registrado antes da
 * volta à UI, inclusive se o cancelamento descartar o resultado. O cache dos outros motores
 * é compartilhado: cada fala fica com uma cópia própria até acabar a sequência.
 */
internal class ArquivosDaPrevia(private val pasta: File) {
    private val proprios = mutableSetOf<File>()

    fun registrarPython(caminho: String) {
        proprios.add(File(caminho))
    }

    fun reservar(caminho: String): String {
        val origem = File(caminho)
        if (origem in proprios) return caminho
        val copia = File.createTempFile("elenco_", ".audio", pasta)
        proprios.add(copia)
        origem.copyTo(copia, overwrite = true)
        return copia.absolutePath
    }

    fun limpar() {
        proprios.forEach { it.delete() }
        proprios.clear()
    }
}
