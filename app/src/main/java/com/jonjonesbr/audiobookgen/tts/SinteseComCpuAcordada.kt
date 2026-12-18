package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.util.OracaoGuia

/**
 * Mantém a CPU acordada enquanto um trecho é sintetizado. Sem isso, de tela apagada e sem áudio tocando (o começo da
 * leitura guiada, ou a próxima frase ainda não pronta), o aparelho dormia no meio da síntese e ela só seguia quando a
 * tela voltava. A trava real ([com.jonjonesbr.audiobookgen.util.SynthesisWakeLock]) vale para o aparelho todo, então
 * cobre também o processo isolado do motor (:phonon, :sherpa, :pocket etc.). Ela conta os usos, então sínteses ao
 * mesmo tempo (reprodução e antecipação) só soltam a trava quando a última termina.
 *
 * [segurar] e [soltar] entram por fora para o teste rodar sem Android.
 */
internal class SinteseComCpuAcordada(
    internal val inner: TtsSynthesizer,
    private val segurar: () -> Unit,
    private val soltar: () -> Unit
) : TtsSynthesizer {
    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? =
        comTrava { inner.synthesize(texto, voz, ritmo) }

    override suspend fun sintetizarOracao(oracao: OracaoGuia, voz: String, ritmo: Int): String? =
        comTrava { inner.sintetizarOracao(oracao, voz, ritmo) }

    private inline fun comTrava(sintese: () -> String?): String? {
        // Se a trava for negada, sintetiza mesmo assim, como antes, e não solta o que não segurou.
        val segurou = runCatching(segurar).isSuccess
        return try {
            sintese()
        } finally {
            if (segurou) runCatching(soltar)
        }
    }

    override fun ultimoErro(): String? = inner.ultimoErro()
}
