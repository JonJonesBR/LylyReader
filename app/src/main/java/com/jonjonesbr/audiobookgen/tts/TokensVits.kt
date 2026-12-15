package com.jonjonesbr.audiobookgen.tts

import java.io.File
import java.io.IOException

/**
 * Lista de sons (tokens.txt) de um modelo Piper/VITS com espeak-ng, no formato "<símbolo> <id>" por linha.
 *
 * O leitor do sherpa-onnx para esses modelos aceita um único caractere por símbolo; uma linha como "aɪ 161" faz
 * o motor nativo encerrar o processo de síntese inteiro (não é uma exceção que o app consiga tratar). O pacote da
 * voz Helena traz cinco linhas assim (ditongos aɪ, aʊ, ɔɪ, eɪ, oʊ). O espeak-ng entrega cada som como caracteres
 * separados, então esses ids nunca seriam usados: tirar as linhas não muda a fala e deixa o motor abrir o modelo.
 */
internal object TokensVits {

    /** As linhas que o sherpa-onnx aceita: tira só as de símbolo com mais de um caractere; mantém os ids. */
    fun linhasAceitas(linhas: List<String>): List<String> = linhas.filter { linha ->
        val separador = linha.lastIndexOf(' ')
        if (separador <= 0) return@filter true
        val simbolo = linha.substring(0, separador)
        simbolo.codePointCount(0, simbolo.length) <= 1
    }

    /**
     * Regrava [arquivo] sem as linhas recusadas, quando houver alguma. Vale para pacotes baixados antes desta
     * correção, que já estão no aparelho. Devolve quantas linhas saíram (0 = arquivo intocado).
     */
    fun corrigir(arquivo: File): Int {
        if (!arquivo.isFile) return 0
        val linhas = arquivo.readLines(Charsets.UTF_8)
        val aceitas = linhasAceitas(linhas)
        val removidas = linhas.size - aceitas.size
        if (removidas > 0) regravar(arquivo, aceitas)
        return removidas
    }

    private fun regravar(arquivo: File, linhas: List<String>) {
        val temporario = File(arquivo.parentFile, "${arquivo.name}.tmp")
        temporario.writeText(linhas.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        if (!temporario.renameTo(arquivo)) {
            temporario.delete()
            throw IOException("Não foi possível regravar ${arquivo.name}.")
        }
    }
}
