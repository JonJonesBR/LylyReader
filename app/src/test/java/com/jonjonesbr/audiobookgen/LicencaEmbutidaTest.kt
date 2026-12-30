package com.jonjonesbr.audiobookgen

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Os textos de licença que o app mostra (Ajustes > Sobre > licença) são cópias embutidas nos assets.
 * A GPL-3.0 e a exceção §7 (NeuTTS) precisam bater byte a byte com os arquivos da raiz, e os avisos do
 * NeuTTS Open License 1.1 precisam estar presentes e não vazios.
 */
class LicencaEmbutidaTest {

    @Test
    fun textoEmbutidoDaGplEIgualAoLicenseDaRaiz() {
        val licenca = localizar("src/main/assets/licencas/GPL-3.0.txt", "app/src/main/assets/licencas/GPL-3.0.txt")
        val raiz = localizar("LICENSE", "../LICENSE")
        assertTrue(
            "copie o LICENSE para assets/licencas/GPL-3.0.txt",
            licenca.readBytes().contentEquals(raiz.readBytes()),
        )
    }

    @Test
    fun excecaoGplNeuttsEIgualAoCopyingExceptionDaRaiz() {
        val excecao = localizar(
            "src/main/assets/licencas/NEUTTS-EXCECAO-GPL.txt",
            "app/src/main/assets/licencas/NEUTTS-EXCECAO-GPL.txt",
        )
        val raiz = localizar("COPYING.EXCEPTION", "../COPYING.EXCEPTION")
        assertTrue(
            "copie COPYING.EXCEPTION para assets/licencas/NEUTTS-EXCECAO-GPL.txt",
            excecao.readBytes().contentEquals(raiz.readBytes()),
        )
    }

    @Test
    fun textosDaLicencaNeuttsEstaoEmbutidos() {
        val licencaNeutts = localizar(
            "src/main/assets/licencas/NEUTTS-LICENSE.txt",
            "app/src/main/assets/licencas/NEUTTS-LICENSE.txt",
        )
        val terceiros = localizar(
            "src/main/assets/licencas/NEUTTS-THIRD-PARTY-NOTICES.md",
            "app/src/main/assets/licencas/NEUTTS-THIRD-PARTY-NOTICES.md",
        )
        assertTrue("NEUTTS-LICENSE.txt vazio", licencaNeutts.readText().contains("NeuTTS Open License"))
        assertTrue("NEUTTS-THIRD-PARTY-NOTICES.md vazio", terceiros.length() > 100L)
    }

    /** O Gradle roda os testes com o diretório do módulo `app`; a raiz do repositório também é aceita. */
    private fun localizar(vararg candidatos: String): File {
        val arquivos = candidatos.map { File(it) }
        return arquivos.firstOrNull { it.isFile }
            ?: error("Arquivo não encontrado. Procurado em: ${arquivos.map { it.absolutePath }}")
    }
}
