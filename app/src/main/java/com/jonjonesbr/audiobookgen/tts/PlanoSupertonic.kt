package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.domain.NarracaoV3
import com.jonjonesbr.audiobookgen.domain.lerCabecalhoWav
import com.jonjonesbr.audiobookgen.util.OracaoGuia
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Mesmo perfil para a chave e para todas as chamadas, mesmo se os ajustes mudarem durante a síntese. */
internal class PlanoSupertonic(private val texto: String, private val voz: String, ajuste: NarracaoV3) {
    private val perfil = ajuste.para(voz, texto)
    val chave = perfil?.let { it.assinatura + "\u0000" + texto } ?: texto

    suspend fun sintetizar(engine: OnnxTtsEngine, destino: File, ritmo: Int? = null): Result<File> {
        val partes = partes()
        return if (partes.size == 1) {
            engine.synthesize(partes.first().textoParaSintese, voz, destino, ritmo)
        } else {
            juntarPartes(partes, destino) { fala, arquivo -> engine.synthesize(fala, voz, arquivo, ritmo) }
        }
    }

    internal fun partes(): List<OracaoGuia> {
        val ajuste = perfil ?: return listOf(OracaoGuia(texto, 0))
        // A vírgula acrescentada na leitura guiada não conta para o limite.
        val unidades = if (texto.trimEnd().removeSuffix(",").length <= ajuste.contexto) {
            listOf(OracaoGuia(texto, 0))
        } else {
            PortuguesV3.dividir(TextoSupertonic.preparar(texto), ajuste).ifEmpty { listOf(OracaoGuia(texto, 0)) }
        }
        return unidades.map { it.copy(textoParaSintese = PortuguesV3.pronunciar(it.textoParaSintese)) }
    }
}

private const val TAXA_V3 = 44_100

/** Audiobook ou bloco que cresceu após a normalização. Mantém só uma parte em memória por vez. */
internal suspend fun juntarPartes(
    partes: List<OracaoGuia>,
    destino: File,
    gerar: suspend (String, File) -> Result<File>
): Result<File> {
    return try {
        val montagem = File.createTempFile("montagem-", ".tmp", destino.parentFile)
        try {
            val audio = montarWav(partes, montagem, gerar)
            audio.map {
                Files.move(it.toPath(), destino.toPath(), StandardCopyOption.REPLACE_EXISTING)
                destino
            }
        } finally {
            montagem.delete()
        }
    } catch (erro: IOException) {
        Result.failure(erro)
    }
}

private suspend fun montarWav(
    partes: List<OracaoGuia>,
    montagem: File,
    gerar: suspend (String, File) -> Result<File>
): Result<File> {
    val temporario = File.createTempFile("trecho-", ".wav", montagem.parentFile)
    try {
        escreverWavSupertonic(
            partes.size, TAXA_V3, montagem,
            pausarApos = { TrechosSupertonic.terminaComPausa(partes[it].texto) }
        ) { i ->
            val parte = partes[i]
            val audio = gerar(parte.textoParaSintese, temporario)
            if (audio.isFailure) return audio
            pcmDaParte(temporario, parte)
        }
        return Result.success(montagem)
    } finally {
        temporario.delete()
    }
}

private fun pcmDaParte(arquivo: File, parte: OracaoGuia): ByteArray {
    val pcm = RandomAccessFile(arquivo, "r").use { entrada ->
        val cab = lerCabecalhoWav(entrada)?.takeIf { it.comprimivel && it.canais == 1 && it.taxa == TAXA_V3 }
            ?: throw IOException("Formato de áudio inesperado no Supertonic 3")
        entrada.seek(cab.offsetDados)
        ByteArray(cab.tamanhoDados.toInt()).also { entrada.readFully(it) }
    }
    val margens = parte.margens ?: return pcm
    val amostras = ShortArray(pcm.size / Short.SIZE_BYTES)
    ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(amostras)
    val faixa = PortuguesV3.recorte(amostras, TAXA_V3, margens)
    return pcm.copyOfRange(faixa.first * Short.SIZE_BYTES, (faixa.last + 1) * Short.SIZE_BYTES)
}
