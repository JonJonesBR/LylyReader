package com.jonjonesbr.audiobookgen.domain

/**
 * Impressão digital do que gera o texto guardado dos livros: a extração e a limpeza em Python, as bibliotecas delas e
 * o formato do JSON. Entra na chave do cache de texto (CacheDeTextoDoLivro): enquanto não muda, atualizar o app não
 * obriga a extrair os livros de novo. O ImpressaoDasRegrasDeTextoTest calcula o valor e falha, dizendo o novo, quando
 * um desses arquivos muda.
 */
const val IMPRESSAO_DAS_REGRAS_DE_TEXTO = "47644ac17691bb0e"
