package com.jonjonesbr.audiobookgen.domain

import java.io.FileNotFoundException
import java.io.IOException

/** Por que um arquivo recebido de outro app não virou livro. Cada motivo tem a sua mensagem na tela. */
enum class MotivoFalhaImportacao { VAZIO, GRANDE, SEM_PERMISSAO, SEM_ESPACO, ILEGIVEL }

/**
 * Classifica a exceção da importação. Regra pura: as mensagens das IOException são as que o BibliotecaStore
 * escreve. Arquivo que o outro app não liberou (sem stream ou FileNotFound) conta como sem permissão.
 */
fun motivoDaFalhaDeImportacao(erro: Throwable): MotivoFalhaImportacao {
    val mensagem = erro.message.orEmpty()
    return when {
        // Antes do FileNotFound: criar o arquivo com o aparelho cheio também lança essa exceção
        "ENOSPC" in mensagem || "No space left" in mensagem -> MotivoFalhaImportacao.SEM_ESPACO
        erro is SecurityException || erro is FileNotFoundException -> MotivoFalhaImportacao.SEM_PERMISSAO
        erro !is IOException -> MotivoFalhaImportacao.ILEGIVEL
        "vazio" in mensagem -> MotivoFalhaImportacao.VAZIO
        "limite" in mensagem -> MotivoFalhaImportacao.GRANDE
        "abrir" in mensagem -> MotivoFalhaImportacao.SEM_PERMISSAO
        else -> MotivoFalhaImportacao.ILEGIVEL
    }
}
