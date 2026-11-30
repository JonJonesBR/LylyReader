package com.jonjonesbr.audiobookgen.util

/**
 * Resultado da divisão de um parágrafo longo para início rápido do Edge TTS (etapa E1a):
 * a 1ª frase (ou grupo curto de abertura) começa a tocar enquanto o restante sintetiza.
 */
data class DivisaoInicioRapido(
    val primeira: OracaoGuia,
    val restante: OracaoGuia
)

/**
 * Divide um parágrafo em abertura + restante para reduzir o tempo até o 1º som na leitura
 * guiada via Edge TTS, reutilizando as fronteiras de [DivisorDeOracoes].
 *
 * Só divide quando há 2+ orações, o parágrafo tem tamanho suficiente para compensar duas
 * chamadas ([MIN_PARAGRAFO_CHARS]) e tanto a abertura quanto o restante têm conteúdo falável
 * acima do piso mínimo (evita 1ª frase minúscula que acabe antes do restante ficar pronto,
 * ou sobra só de pontuação/aspas). Função pura — sem estado, sem dependência de Android.
 */
object InicioRapidoEdge {

    internal const val MIN_PARAGRAFO_CHARS = 180
    internal const val MIN_ABERTURA_CHARS = 30
    internal const val TETO_ABERTURA_CHARS = 220
    internal const val MIN_RESTANTE_CHARS = 40

    fun dividir(texto: String): DivisaoInicioRapido? {
        val oracoes = if (texto.length >= MIN_PARAGRAFO_CHARS) {
            DivisorDeOracoes.dividirEmOracoes(texto)
        } else {
            emptyList()
        }
        var resultado: DivisaoInicioRapido? = null
        if (oracoes.size >= 2) {
            val inicioAbertura = oracoes[0].charsAcumulados
            var ultima = 0
            while (ultima + 1 < oracoes.lastIndex) {
                val fimAtual = oracoes[ultima].charsAcumulados + oracoes[ultima].texto.length
                val prox = oracoes[ultima + 1]
                val fimProx = prox.charsAcumulados + prox.texto.length
                if (fimAtual - inicioAbertura >= MIN_ABERTURA_CHARS ||
                    fimProx - inicioAbertura > TETO_ABERTURA_CHARS
                ) {
                    break
                }
                ultima++
            }
            val fimAbertura = oracoes[ultima].charsAcumulados + oracoes[ultima].texto.length
            val primeiraTexto = texto.substring(inicioAbertura, fimAbertura).trim()
            val inicioRestante = oracoes[ultima + 1].charsAcumulados
            val restanteTexto = texto.substring(inicioRestante).trim()
            if (trechoValido(primeiraTexto, MIN_ABERTURA_CHARS) &&
                trechoValido(restanteTexto, MIN_RESTANTE_CHARS)
            ) {
                resultado = DivisaoInicioRapido(
                    primeira = OracaoGuia(primeiraTexto, inicioAbertura),
                    restante = OracaoGuia(restanteTexto, inicioRestante)
                )
            }
        }
        return resultado
    }

    private fun trechoValido(trecho: String, minimoChars: Int): Boolean =
        trecho.length >= minimoChars && trecho.any { it.isLetterOrDigit() }
}
