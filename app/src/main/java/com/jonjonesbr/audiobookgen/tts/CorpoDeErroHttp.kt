package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.util.ocultarSegredos
import java.io.InputStream

/** Quanto do corpo de um erro HTTP entra na mensagem: o motivo cabe aqui, uma página de erro inteira não. */
internal const val LIMITE_CORPO_ERRO_BYTES = 4 * 1024

/** Chave menor que isso não é trocada pelo valor: apagaria trechos comuns da mensagem. */
private const val MIN_CHARS_CHAVE = 6

/**
 * Lê no máximo [limite] bytes do corpo de erro como UTF-8 e fecha o fluxo. Fluxo nulo (sem corpo) devolve vazio.
 * Corpo maior (página de proxy, por exemplo) fica cortado: não vai inteiro para a memória nem para o log.
 * A [chave] usada no pedido vira "***": há servidor que a repete no erro, e um servidor próprio aceita chave de
 * qualquer formato, que [ocultarSegredos] sozinho não reconhece.
 */
internal fun lerCorpoDeErroHttp(
    fluxo: InputStream?,
    chave: String = "",
    limite: Int = LIMITE_CORPO_ERRO_BYTES
): String {
    if (fluxo == null) return ""
    return fluxo.use { entrada ->
        val buffer = ByteArray(limite)
        var lidos = 0
        while (lidos < limite) {
            val n = entrada.read(buffer, lidos, limite - lidos)
            if (n < 0) break
            lidos += n
        }
        val corpo = String(buffer, 0, lidos, Charsets.UTF_8)
        ocultarSegredos(if (chave.length >= MIN_CHARS_CHAVE) corpo.replace(chave, "***") else corpo)
    }
}
