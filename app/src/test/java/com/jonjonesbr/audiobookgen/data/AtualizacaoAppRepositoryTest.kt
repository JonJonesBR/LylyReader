package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.domain.InfoAtualizacao
import com.jonjonesbr.audiobookgen.tts.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class AtualizacaoAppRepositoryTest {

    @get:Rule val pasta = TemporaryFolder()

    @Test
    fun `copia tamanho exato N e valida digest`() = runBlocking {
        val conteudo = "apk-sintetico-exato".toByteArray()
        val parcial = pasta.newFile("exato.apk.part")
        val progressos = mutableListOf<Int>()

        AtualizacaoAppRepository.copiarComLimite(
            entrada = ByteArrayInputStream(conteudo),
            parcial = parcial,
            limiteBytes = conteudo.size.toLong(),
            totalProgresso = conteudo.size.toLong(),
            onProgresso = { progressos.add(it) }
        )

        val info = InfoAtualizacao(
            versao = "1.0.0",
            titulo = "",
            notas = "",
            urlApk = "",
            tamanhoBytes = conteudo.size.toLong(),
            urlPagina = "",
            sha256 = sha256Hex(parcial)
        )
        AtualizacaoAppRepository.conferirApkBaixado(parcial, info)
        assertArrayEquals(conteudo, parcial.readBytes())
        assertEquals(100, progressos.last())
    }

    @Test
    fun `aceita copia N menos 1 mas conferirApkBaixado rejeita`(): Unit = runBlocking {
        val n = 10L
        val conteudo = ByteArray((n - 1).toInt()) { 0x41 }
        val parcial = pasta.newFile("menor.apk.part")

        AtualizacaoAppRepository.copiarComLimite(
            entrada = ByteArrayInputStream(conteudo),
            parcial = parcial,
            limiteBytes = n,
            totalProgresso = n,
            onProgresso = {}
        )

        val info = InfoAtualizacao("1.0.0", "", "", "", n, "", sha256Hex(parcial))
        assertThrows(IOException::class.java) {
            AtualizacaoAppRepository.conferirApkBaixado(parcial, info)
        }
    }

    @Test
    fun `interrompe N mais 1 sem gravar alem do limite`() {
        val n = 10L
        val conteudo = ByteArray((n + 1).toInt()) { 0x42 }
        val parcial = pasta.newFile("maior.apk.part")

        assertThrows(IOException::class.java) {
            runBlocking {
                AtualizacaoAppRepository.copiarComLimite(
                    entrada = ByteArrayInputStream(conteudo),
                    parcial = parcial,
                    limiteBytes = n,
                    totalProgresso = n,
                    onProgresso = {}
                )
            }
        }

        assertTrue(parcial.length() <= n)
    }

    @Test
    fun `recusa tamanho desconhecido e content length incompativel`() {
        assertThrows(IOException::class.java) {
            AtualizacaoAppRepository.validarTamanhoEsperado(tamanhoEsperado = 0L, contentLength = 100L)
        }
        assertThrows(IOException::class.java) {
            AtualizacaoAppRepository.validarTamanhoEsperado(tamanhoEsperado = 100L, contentLength = 101L)
        }
        assertEquals(
            100L,
            AtualizacaoAppRepository.validarTamanhoEsperado(tamanhoEsperado = 100L, contentLength = -1L)
        )
    }

    @Test
    fun `propaga cancelamento e falha de rede durante copia`() {
        val parcial = pasta.newFile("erro.apk.part")
        val jobCancelado = Job().apply { cancel() }

        assertThrows(CancellationException::class.java) {
            runBlocking(jobCancelado) {
                AtualizacaoAppRepository.copiarComLimite(
                    entrada = ByteArrayInputStream(ByteArray(32)),
                    parcial = parcial,
                    limiteBytes = 32L,
                    totalProgresso = 32L,
                    onProgresso = {}
                )
            }
        }

        val streamQueFalha = object : InputStream() {
            override fun read(): Int = throw IOException("queda de rede simulada")
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                throw IOException("queda de rede simulada")
        }
        assertThrows(IOException::class.java) {
            runBlocking {
                AtualizacaoAppRepository.copiarComLimite(
                    entrada = streamQueFalha,
                    parcial = parcial,
                    limiteBytes = 32L,
                    totalProgresso = 32L,
                    onProgresso = {}
                )
            }
        }
    }

    @Test
    fun `conferirApkBaixado rejeita digest ausente ou diferente`() {
        val apk = pasta.newFile("digest.apk").apply { writeText("conteudo-sintetico") }
        val infoValida = InfoAtualizacao("1.0.0", "", "", "", apk.length(), "", sha256Hex(apk))

        assertThrows(IOException::class.java) {
            AtualizacaoAppRepository.conferirApkBaixado(apk, infoValida.copy(sha256 = null))
        }
        assertThrows(IOException::class.java) {
            AtualizacaoAppRepository.conferirApkBaixado(apk, infoValida.copy(sha256 = "0".repeat(64)))
        }
    }
}
