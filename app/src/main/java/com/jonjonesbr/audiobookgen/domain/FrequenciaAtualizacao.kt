package com.jonjonesbr.audiobookgen.domain

private const val DIAS_AO_ABRIR = 0
private const val DIAS_DIARIA = 1
private const val DIAS_DOIS = 2
private const val DIAS_CINCO = 5
private const val DIAS_SEMANA = 7
private const val DIAS_NUNCA = -1
private const val UM_DIA_MS = 24L * 60L * 60L * 1000L

/**
 * De quanto em quanto tempo o app procura sozinho uma versão nova no GitHub. [dias] é o valor gravado nas
 * preferências; a ordem das entradas é a ordem da lista em Ajustes (`atualizacao_frequencia_opcoes`).
 */
enum class FrequenciaAtualizacao(val dias: Int) {
    /** Uma vez a cada vez que o app é aberto (início do processo). */
    AO_ABRIR(DIAS_AO_ABRIR),
    DIARIA(DIAS_DIARIA),
    A_CADA_2_DIAS(DIAS_DOIS),
    A_CADA_5_DIAS(DIAS_CINCO),
    SEMANAL(DIAS_SEMANA),

    /** Checagem automática desligada: só o botão de procurar atualizações consulta o GitHub. */
    NUNCA(DIAS_NUNCA);

    /** Intervalo mínimo entre duas checagens automáticas; nulo quando a checagem automática está desligada. */
    val intervaloMs: Long?
        get() = if (this == NUNCA) null else dias * UM_DIA_MS

    companion object {
        val PADRAO = A_CADA_2_DIAS

        /** Valor gravado → frequência; qualquer valor desconhecido volta ao padrão. */
        fun deDias(dias: Int): FrequenciaAtualizacao = entries.firstOrNull { it.dias == dias } ?: PADRAO
    }
}
