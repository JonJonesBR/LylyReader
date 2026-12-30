package com.jonjonesbr.audiobookgen.service

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Teto de tamanho do GuidedPlayerManager. Ele é o orquestrador da leitura guiada: a lógica que cresce vai para os
 * assuntos do pacote service (LeituraDoParagrafo, AvancoDaGuiada, PreparoDaGuiada, SessaoDaGuiada, CachesDaGuiada,
 * SintetizadoresDaGuiada, PlayerDaGuiada, ProgressoDaGuiada, SonecaNaGuiada, ReproducaoDeParagrafoInteiro), e não
 * para o GPM. Regra de negócio nova vai para função pura com teste.
 */
class TamanhoDoGuidedPlayerManagerTest {

    @Test
    fun guidedPlayerManagerNaoPassaDe1000Linhas() {
        val arquivo = localizarArquivo()
        val linhas = arquivo.readLines().size
        assertTrue(
            "GuidedPlayerManager tem $linhas linhas (teto: $LIMITE_LINHAS). Lógica nova vai para a classe do assunto " +
                "no pacote service (LeituraDoParagrafo, AvancoDaGuiada, PlayerDaGuiada, PreparoDaGuiada etc.), não " +
                "para o GuidedPlayerManager.",
            linhas <= LIMITE_LINHAS,
        )
    }

    /** O Gradle roda os testes com o diretório do módulo `app`; a raiz do repositório também é aceita. */
    private fun localizarArquivo(): File {
        val relativo = "src/main/java/com/jonjonesbr/audiobookgen/service/GuidedPlayerManager.kt"
        val candidatos = listOf(File(relativo), File("app/$relativo"))
        return candidatos.firstOrNull { it.isFile }
            ?: error("GuidedPlayerManager.kt não encontrado. Procurado em: ${candidatos.map { it.absolutePath }}")
    }

    private companion object {
        const val LIMITE_LINHAS = 1000
    }
}
