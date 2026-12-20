package com.jonjonesbr.audiobookgen.domain

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/** Cobre remoção de documentos SAF incompletos e contagem fiel no lote de capítulos. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DocumentosSafTest {

    private val pastaUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ALivros/document/1")

    private class PortaSafFalsa(
        private val aoAbrir: (Uri) -> OutputStream? = { ByteArrayOutputStream() },
        private val aoRemover: (Uri) -> Boolean = { true },
        private val aoCriar: ((String) -> Uri?)? = null
    ) : PortaSaf {
        val criados = mutableMapOf<String, Uri>()
        val conteudos = mutableMapOf<Uri, ByteArrayOutputStream>()
        val removidos = mutableListOf<Uri>()
        private var seq = 0

        override fun criarDocumento(pastaUri: Uri, mimeType: String, nome: String): Uri? {
            val uri = if (aoCriar != null) {
                aoCriar.invoke(nome)
            } else {
                seq++
                Uri.parse("content://com.android.externalstorage.documents/document/doc_$seq")
            }
            if (uri != null) criados[nome] = uri
            return uri
        }

        override fun abrirSaida(uri: Uri): OutputStream? {
            val out = aoAbrir(uri) ?: return null
            if (out is ByteArrayOutputStream) conteudos[uri] = out
            return out
        }

        override fun removerDocumento(uri: Uri): Boolean {
            removidos.add(uri)
            return aoRemover(uri)
        }
    }

    @Test
    fun `lote de tres capitulos falhando no segundo preserva primeiro e terceiro e remove so o segundo`() {
        val arquivos = listOf(
            "cap1.txt" to "Primeiro capítulo",
            "cap2.txt" to "Segundo capítulo",
            "cap3.txt" to "Terceiro capítulo"
        )
        lateinit var porta: PortaSafFalsa
        porta = PortaSafFalsa(
            aoAbrir = { uri ->
                if (uri == porta.criados["cap2.txt"]) {
                    object : OutputStream() {
                        override fun write(b: Int) = throw IOException("falha no segundo")
                        override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("falha no segundo")
                    }
                } else {
                    ByteArrayOutputStream()
                }
            }
        )

        val resultado = exportarTextosViaPorta(porta, pastaUri, arquivos)

        assertEquals(ResultadoLoteSaf(gravados = 2, total = 3, falhas = 1, limpezasRecusadas = 0), resultado)
        assertEquals(listOf(porta.criados["cap2.txt"]), porta.removidos)
        assertEquals("Primeiro capítulo", porta.conteudos[porta.criados["cap1.txt"]]?.toString(Charsets.UTF_8))
        assertEquals("Terceiro capítulo", porta.conteudos[porta.criados["cap3.txt"]]?.toString(Charsets.UTF_8))
        assertFalse(pastaUri in porta.removidos)
    }

    @Test
    fun `stream nulo remove apenas o documento recem criado e preserva falha`() {
        val docUri = Uri.parse("content://com.android.externalstorage.documents/document/audio_1")
        val removidos = mutableListOf<Uri>()

        val erro = assertThrows(ExcecaoEscritaSaf::class.java) {
            gravarDocumentoSafRecemCriado(
                documentoCriado = docUri,
                abrirSaida = { null },
                removerDocumento = { removidos.add(it); true }
            ) { it.write(byteArrayOf(1, 2, 3)) }
        }

        assertFalse(erro.limpezaRecusada)
        assertEquals(listOf(docUri), removidos)
    }

    @Test
    fun `erro no close remove documento recem criado e preserva causa original`() {
        val docUri = Uri.parse("content://com.android.externalstorage.documents/document/audio_2")
        val removidos = mutableListOf<Uri>()
        val erroClose = IOException("falha no close")

        val erro = assertThrows(ExcecaoEscritaSaf::class.java) {
            gravarDocumentoSafRecemCriado(
                documentoCriado = docUri,
                abrirSaida = {
                    object : OutputStream() {
                        override fun write(b: Int) = Unit
                        override fun close() = throw erroClose
                    }
                },
                removerDocumento = { removidos.add(it); true }
            ) { it.write(byteArrayOf(1, 2, 3)) }
        }

        assertEquals(erroClose, erro.cause)
        assertFalse(erro.limpezaRecusada)
        assertEquals(listOf(docUri), removidos)
    }

    @Test
    fun `provedor sem exclusao sinaliza limpeza recusada sem mascarar causa`() {
        val docUri = Uri.parse("content://com.android.externalstorage.documents/document/audio_3")
        val erroEscrita = IOException("sem espaço")

        val erro = assertThrows(ExcecaoEscritaSaf::class.java) {
            gravarDocumentoSafRecemCriado(
                documentoCriado = docUri,
                abrirSaida = {
                    object : OutputStream() {
                        override fun write(b: Int) = throw erroEscrita
                        override fun write(b: ByteArray, off: Int, len: Int) = throw erroEscrita
                    }
                },
                removerDocumento = { throw SecurityException("exclusão recusada") }
            ) { it.write(byteArrayOf(1)) }
        }

        assertEquals(erroEscrita, erro.cause)
        assertTrue(erro.limpezaRecusada)
    }

    @Test
    fun `permissao revogada interrompe lote imediatamente com SecurityException`() {
        val arquivos = listOf("cap1.txt" to "Um", "cap2.txt" to "Dois")
        val porta = PortaSafFalsa(
            aoCriar = { throw SecurityException("autorização revogada") }
        )

        assertThrows(SecurityException::class.java) {
            exportarTextosViaPorta(porta, pastaUri, arquivos)
        }
    }

    @Test
    fun `cancelamento durante escrita remove parcial e propaga CancellationException`() {
        val docUri = Uri.parse("content://com.android.externalstorage.documents/document/cap_cancel")
        val removidos = mutableListOf<Uri>()

        assertThrows(CancellationException::class.java) {
            gravarDocumentoSafRecemCriado(
                documentoCriado = docUri,
                abrirSaida = { ByteArrayOutputStream() },
                removerDocumento = { removidos.add(it); true }
            ) { throw CancellationException("cancelado") }
        }

        assertEquals(listOf(docUri), removidos)
    }

    @Test
    fun `excecao nao verificada do provedor remove parcial e nao interrompe o lote`() {
        val arquivos = listOf(
            "cap1.txt" to "Um",
            "cap2.txt" to "Dois",
            "cap3.txt" to "Três"
        )
        lateinit var porta: PortaSafFalsa
        porta = PortaSafFalsa(
            aoAbrir = { uri ->
                if (uri == porta.criados["cap2.txt"]) {
                    throw UnsupportedOperationException("provedor não suporta escrita")
                }
                ByteArrayOutputStream()
            }
        )

        val resultado = exportarTextosViaPorta(porta, pastaUri, arquivos)

        assertEquals(ResultadoLoteSaf(gravados = 2, total = 3, falhas = 1, limpezasRecusadas = 0), resultado)
        assertEquals(listOf(porta.criados["cap2.txt"]), porta.removidos)
    }
}
