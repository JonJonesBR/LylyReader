package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Gradle roda os testes com o diretório do módulo (app/) como atual. */
class ImpressaoDasRegrasDeTextoTest {

    private val python = File("src/main/python")
    private val formatoDoCache = File("src/main/java/com/jonjonesbr/audiobookgen/domain/TextoExtraidoJson.kt")

    /** Módulos que decidem o texto do leitor. Só o que a extração e a limpeza chamam: a voz não entra. */
    private val modulos = listOf(
        "audiobook_android", "doc_extract", "fb2_extract", "formatacao_texto", "html_extract", "mobi_extract",
        "narration_normalizer", "pdf_extract", "smart_cleaner", "utils"
    )

    /** Estes também servem à voz e importam motores inteiros, que não mudam o texto do leitor. */
    private val modulosMistos = setOf("audiobook_android", "utils")

    private fun texto(arquivo: File) = arquivo.readText(Charsets.UTF_8).replace("\r\n", "\n")

    private fun bibliotecas(): List<String> =
        Regex("""install\("([^"]+)"\)""").findAll(texto(File("build.gradle.kts"))).map { it.groupValues[1] }
            .sorted().toList()

    private fun impressaoAtual(): String {
        val resumo = MessageDigest.getInstance("SHA-256")
        (modulos.map { File(python, "$it.py") } + formatoDoCache).forEach {
            resumo.update("${it.name}\n${texto(it)}\n".toByteArray(Charsets.UTF_8))
        }
        resumo.update(bibliotecas().joinToString("\n").toByteArray(Charsets.UTF_8))
        return resumo.digest().joinToString("") { "%02x".format(it) }.take(16)
    }

    @Test
    fun impressaoAcompanhaAsRegras() {
        assertEquals(
            "A extração, a limpeza, uma biblioteca do Python ou o formato do texto mudou. Atualize " +
                "IMPRESSAO_DAS_REGRAS_DE_TEXTO com o valor atual, para os textos guardados serem refeitos",
            impressaoAtual(),
            IMPRESSAO_DAS_REGRAS_DE_TEXTO
        )
    }

    @Test
    fun nenhumModuloDaExtracaoFicouDeFora() {
        val locais = python.listFiles().orEmpty().filter { it.extension == "py" }
            .map { it.nameWithoutExtension }.toSet()
        val importacao = Regex("""(?m)^\s*(?:from|import)\s+(\w+)""")
        val importados = (modulos - modulosMistos).flatMap { modulo ->
            importacao.findAll(texto(File(python, "$modulo.py"))).map { it.groupValues[1] }.toList()
        }
        val extratores = locais.filter { it.endsWith("_extract") }
        val faltando = (importados + extratores).filter { it in locais && it !in modulos }.toSet()
        assertEquals(emptySet<String>(), faltando)
    }

    @Test
    fun achaAsBibliotecasDoPython() {
        assertEquals(true, bibliotecas().any { it.startsWith("beautifulsoup4") })
    }
}
