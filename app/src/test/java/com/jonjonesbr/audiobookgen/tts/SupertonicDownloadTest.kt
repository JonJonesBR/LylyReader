package com.jonjonesbr.audiobookgen.tts

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.apoio.ServidorHttpLocal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.random.Random

/**
 * Download do Supertonic contra um servidor HTTP local (rede simulada): baixa, confere tamanho e SHA-256,
 * apaga o que não confere, retoma de um .part e marca a versão como pronta só quando tudo bate.
 * Cobre no CI o passo "baixar o Supertonic" do teste manual, sem depender do Hugging Face.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SupertonicDownloadTest {

    private val versao = "teste_download"
    private val arquivos = listOf("onnx/modelo.onnx", "voice_styles/F1.json")
    private val conteudos = mapOf(
        "onnx/modelo.onnx" to Random(1).nextBytes(200_000),
        "voice_styles/F1.json" to """{"estilo": [0.1, 0.2]}""".toByteArray(),
    )
    private val specs = conteudos.mapValues { (_, bytes) ->
        SupertonicArquivos.Spec(bytes.size.toLong(), sha(bytes))
    }

    private lateinit var contexto: Context
    private lateinit var servidor: ServidorHttpLocal
    private lateinit var pasta: File
    private val progresso = mutableListOf<Pair<String, Float>>()

    @Before
    fun preparar() {
        contexto = ApplicationProvider.getApplicationContext()
        pasta = File(contexto.filesDir, versao).apply { deleteRecursively() }
        servidor = ServidorHttpLocal()
        conteudos.forEach { (caminho, bytes) -> servidor.arquivo("/$caminho", bytes) }
    }

    @After
    fun encerrar() {
        servidor.close()
        pasta.deleteRecursively()
    }

    private fun baixar(especificacoes: Map<String, SupertonicArquivos.Spec> = specs) = runBlocking {
        SupertonicAssetManager.downloadVersion(
            contexto, versao, servidor.base, arquivos, especificacoes
        ) { msg, f, _, _ -> progresso += msg to f }
    }

    @Test
    fun `baixa todos os arquivos, confere e marca a versao como pronta`() {
        baixar()

        conteudos.forEach { (caminho, bytes) -> assertArrayEquals(bytes, File(pasta, caminho).readBytes()) }
        assertTrue(File(pasta, ".ready").exists())
        assertEquals("Ready" to 1f, progresso.last())
        assertTrue("o progresso nunca passa de 100%", progresso.all { it.second in 0f..1f })
    }

    @Test
    fun `arquivo que nao confere com o SHA-256 e apagado e a versao nao fica pronta`() {
        val errada = specs + ("onnx/modelo.onnx" to SupertonicArquivos.Spec(200_000L, "0".repeat(64)))

        assertThrows(IOException::class.java) { baixar(errada) }

        assertFalse(File(pasta, "onnx/modelo.onnx").exists())
        assertFalse(File(pasta, ".ready").exists())
    }

    @Test
    fun `arquivo antigo corrompido no aparelho e trocado pelo certo`() {
        File(pasta, "onnx/modelo.onnx").apply { parentFile?.mkdirs() }.writeBytes(ByteArray(10))

        baixar()

        assertArrayEquals(conteudos["onnx/modelo.onnx"], File(pasta, "onnx/modelo.onnx").readBytes())
        assertTrue(File(pasta, ".ready").exists())
    }

    @Test
    fun `arquivo ja presente e correto nao e baixado de novo`() {
        val certo = conteudos.getValue("onnx/modelo.onnx")
        File(pasta, "onnx/modelo.onnx").apply { parentFile?.mkdirs() }.writeBytes(certo)

        baixar()

        assertEquals(0, servidor.vezes("/onnx/modelo.onnx"))
        assertTrue(File(pasta, ".ready").exists())
    }

    @Test
    fun `download interrompido continua de onde parou`() {
        val inteiro = conteudos.getValue("onnx/modelo.onnx")
        File(pasta, "onnx/modelo.onnx.part").apply { parentFile?.mkdirs() }.writeBytes(inteiro.copyOf(50_000))

        baixar()

        assertArrayEquals(inteiro, File(pasta, "onnx/modelo.onnx").readBytes())
        val pedidos = servidor.requisicoes.filter { it.caminho == "/onnx/modelo.onnx" }.map { it.cabecalhos["range"] }
        assertTrue("pediu só o que faltava: $pedidos", "bytes=50000-" in pedidos)
        assertFalse(File(pasta, "onnx/modelo.onnx.part").exists())
    }

    @Test
    fun `servidor fora do ar falha sem marcar a versao como pronta`() {
        val vazio = ServidorHttpLocal()
        val base = vazio.base
        vazio.close()

        assertThrows(Exception::class.java) {
            runBlocking {
                SupertonicAssetManager.downloadVersion(contexto, versao, base, arquivos, specs) { _, _, _, _ -> }
            }
        }

        assertFalse(File(pasta, ".ready").exists())
    }

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
