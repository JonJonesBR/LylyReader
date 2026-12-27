package com.jonjonesbr.audiobookgen.tts

/** Parâmetros fixos do bloco, compartilhados pela chave do cache e pelo motor. */
data class AjustesSintese(val passos: Int, val expressividade: Int? = null)
