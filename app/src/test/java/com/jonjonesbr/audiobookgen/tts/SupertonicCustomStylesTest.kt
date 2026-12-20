package com.jonjonesbr.audiobookgen.tts

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SupertonicCustomStylesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SupertonicCustomStyles.dir(context).deleteRecursively()
        SupertonicCustomStyles.substituirArquivo = ::moverEstiloAtomicamente
        SupertonicCustomStyles.removerArquivo = { it.delete() }
    }

    @After
    fun tearDown() {
        SupertonicCustomStyles.substituirArquivo = ::moverEstiloAtomicamente
        SupertonicCustomStyles.removerArquivo = { it.delete() }
        SupertonicCustomStyles.dir(context).deleteRecursively()
    }

    private fun matriz(d0: Int, d1: Int, d2: Int, valor: Double): JSONArray {
        val a0 = JSONArray()
        repeat(d0) {
            val a1 = JSONArray()
            repeat(d1) {
                val a2 = JSONArray()
                repeat(d2) { a2.put(valor) }
                a1.put(a2)
            }
            a0.put(a1)
        }
        return a0
    }

    private fun tensor(d0: Int, d1: Int, d2: Int, valor: Double): JSONObject =
        JSONObject()
            .put("dims", JSONArray(listOf(d0, d1, d2)))
            .put("type", "float32")
            .put("data", matriz(d0, d1, d2, valor))

    private fun estiloJson(valor: Double): String = JSONObject()
        .put("style_ttl", tensor(1, 50, 256, valor))
        .put("style_dp", tensor(1, 8, 16, valor))
        .toString()

    private fun arquivoIndice(): File = File(SupertonicCustomStyles.dir(context), "index.json")

    @Test
    fun `indice ausente devolve lista vazia e nao danificado`() {
        assertTrue(SupertonicCustomStyles.list(context).isEmpty())
        assertFalse(SupertonicCustomStyles.indiceDanificado(context))
    }

    @Test
    fun `indice truncado recusa mutacoes sem sobrescrever o arquivo`() {
        val pasta = SupertonicCustomStyles.dir(context).apply { mkdirs() }
        val truncado = "[{\"id\":\"supertonic-v3-custom-11111111-pt\""
        File(pasta, "index.json").writeText(truncado, Charsets.UTF_8)

        assertTrue(SupertonicCustomStyles.indiceDanificado(context))
        assertTrue(SupertonicCustomStyles.list(context).isEmpty())
        assertThrows(IllegalStateException::class.java) {
            SupertonicCustomStyles.add(context, "Novo", SupertonicCustomStyles.LANG_PT, false, estiloJson(0.2))
        }
        assertThrows(IllegalStateException::class.java) {
            SupertonicCustomStyles.rename(context, "supertonic-v3-custom-11111111-pt", "Renomeado")
        }
        assertThrows(IllegalStateException::class.java) {
            SupertonicCustomStyles.remove(context, "supertonic-v3-custom-11111111-pt")
        }
        assertEquals(truncado, arquivoIndice().readText(Charsets.UTF_8))
    }

    @Test
    fun `item malformado preserva estilo valido e bloqueia mutacoes`() {
        val estiloA = SupertonicCustomStyles.add(
            context, "Alfa", SupertonicCustomStyles.LANG_PT, false, estiloJson(0.1)
        )
        val pasta = SupertonicCustomStyles.dir(context)
        File(pasta, "supertonic-v3-custom-deadbeef.json").writeText(estiloJson(0.3), Charsets.UTF_8)
        val corrompido = JSONArray()
            .put(
                JSONObject()
                    .put("id", estiloA.id)
                    .put("name", estiloA.name)
                    .put("language", estiloA.languageTag)
                    .put("isMale", estiloA.isMale)
                    .put("created", estiloA.createdAt)
            )
            .put(JSONObject().put("id", "invalido").put("name", ""))
            .toString()
        arquivoIndice().writeText(corrompido, Charsets.UTF_8)

        assertTrue(SupertonicCustomStyles.indiceDanificado(context))
        val listados = SupertonicCustomStyles.list(context)
        assertEquals(listOf(estiloA.id), listados.map { it.id })
        assertThrows(IllegalStateException::class.java) {
            SupertonicCustomStyles.rename(context, estiloA.id, "Outro")
        }
        assertEquals(corrompido, arquivoIndice().readText(Charsets.UTF_8))
    }

    @Test
    fun `erro de troca ao salvar indice desfaz somente arquivo novo`() {
        val existente = SupertonicCustomStyles.add(
            context,
            "Alfa",
            SupertonicCustomStyles.LANG_PT,
            false,
            estiloJson(0.1)
        )
        val indiceAntes = arquivoIndice().readText(Charsets.UTF_8)
        SupertonicCustomStyles.substituirArquivo = { origem, destino ->
            if (destino.name == "index.json") throw IOException("falha simulada na troca")
            moverEstiloAtomicamente(origem, destino)
        }

        assertThrows(IOException::class.java) {
            SupertonicCustomStyles.add(context, "Beta", SupertonicCustomStyles.LANG_MULTILINGUAL, true, estiloJson(0.2))
        }

        SupertonicCustomStyles.substituirArquivo = ::moverEstiloAtomicamente
        assertEquals(indiceAntes, arquivoIndice().readText(Charsets.UTF_8))
        val jsons = SupertonicCustomStyles.dir(context).listFiles { f -> f.name.endsWith(".json") }
            ?.map { it.name }?.toSet()
        assertEquals(setOf("index.json", "${existente.id}.json"), jsons)
    }

    @Test
    fun `rename preserva metadados e conteudo e remove reporta residuo`() {
        val alfa = SupertonicCustomStyles.add(context, "Alfa", SupertonicCustomStyles.LANG_PT, false, estiloJson(0.1))
        val beta = SupertonicCustomStyles.add(
            context,
            "Beta",
            SupertonicCustomStyles.LANG_MULTILINGUAL,
            true,
            estiloJson(0.2)
        )
        val conteudoAlfa = requireNotNull(SupertonicCustomStyles.file(context, alfa.id)).readText(Charsets.UTF_8)

        SupertonicCustomStyles.rename(context, alfa.id, "Alfa Novo")

        val aposRename = SupertonicCustomStyles.list(context).first { it.id == alfa.id }
        assertEquals(alfa.id, aposRename.id)
        assertEquals("Alfa Novo", aposRename.name)
        assertEquals(alfa.languageTag, aposRename.languageTag)
        assertEquals(alfa.isMale, aposRename.isMale)
        assertEquals(alfa.createdAt, aposRename.createdAt)
        assertEquals(
            conteudoAlfa,
            requireNotNull(SupertonicCustomStyles.file(context, alfa.id)).readText(Charsets.UTF_8)
        )

        SupertonicCustomStyles.removerArquivo = { false }
        val limpo = SupertonicCustomStyles.remove(context, beta.id)

        assertFalse(limpo)
        assertFalse(SupertonicCustomStyles.indiceDanificado(context))
        assertEquals(listOf(alfa.id), SupertonicCustomStyles.list(context).map { it.id })
    }
}
