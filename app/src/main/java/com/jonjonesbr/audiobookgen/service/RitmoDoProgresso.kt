package com.jonjonesbr.audiobookgen.service

/**
 * Intervalo do polling do progresso da leitura guiada. Com a tela acesa, 50 ms: o destaque acompanha a voz.
 * Apagada, 500 ms: ninguém vê o destaque, e cada tick acordaria a CPU à toa.
 *
 * A tela é perguntada ao sistema a cada [PASSOS_ENTRE_CONSULTAS] passos com ela acesa, e a cada passo quando
 * apagada, para o retorno da tela não demorar a ser percebido.
 */
internal class RitmoDoProgresso(private val telaAcesa: () -> Boolean) {
    // Começa no limite para a primeira chamada já consultar a tela.
    private var passosDesdeConsulta = PASSOS_ENTRE_CONSULTAS
    private var acesa = true

    /** Próximo intervalo, em milissegundos. */
    fun proximo(): Long {
        if (!acesa || passosDesdeConsulta >= PASSOS_ENTRE_CONSULTAS) {
            acesa = telaAcesa()
            passosDesdeConsulta = 0
        }
        passosDesdeConsulta++
        return if (acesa) INTERVALO_TELA_ACESA_MS else INTERVALO_TELA_APAGADA_MS
    }

    companion object {
        const val INTERVALO_TELA_ACESA_MS = 50L
        const val INTERVALO_TELA_APAGADA_MS = 500L
        const val PASSOS_ENTRE_CONSULTAS = 20
    }
}
