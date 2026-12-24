package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException

class MotivoFalhaImportacaoTest {

    @Test
    fun `arquivo vazio vira motivo vazio`() {
        val erro = IOException("O arquivo está vazio.")
        assertEquals(MotivoFalhaImportacao.VAZIO, motivoDaFalhaDeImportacao(erro))
    }

    @Test
    fun `arquivo acima do limite vira motivo grande`() {
        val erro = IOException("Arquivo acima do limite de 50 MB.")
        assertEquals(MotivoFalhaImportacao.GRANDE, motivoDaFalhaDeImportacao(erro))
    }

    @Test
    fun `falta de permissao de leitura vira motivo sem permissao`() {
        assertEquals(
            MotivoFalhaImportacao.SEM_PERMISSAO,
            motivoDaFalhaDeImportacao(SecurityException("negada"))
        )
        assertEquals(
            MotivoFalhaImportacao.SEM_PERMISSAO,
            motivoDaFalhaDeImportacao(FileNotFoundException("EACCES"))
        )
    }

    @Test
    fun `arquivo que nao abre vira motivo sem permissao`() {
        val erro = IOException("Não foi possível abrir o arquivo.")
        assertEquals(MotivoFalhaImportacao.SEM_PERMISSAO, motivoDaFalhaDeImportacao(erro))
    }

    @Test
    fun `aparelho cheio vira motivo sem espaco`() {
        val escrita = IOException("write failed: ENOSPC (No space left on device)")
        val criacao = FileNotFoundException("livro.part: open failed: ENOSPC (No space left on device)")
        assertEquals(MotivoFalhaImportacao.SEM_ESPACO, motivoDaFalhaDeImportacao(escrita))
        assertEquals(MotivoFalhaImportacao.SEM_ESPACO, motivoDaFalhaDeImportacao(criacao))
    }

    @Test
    fun `metadados ilegiveis e erro inesperado viram motivo ilegivel`() {
        val ilegivel = IOException("Metadados do livro estão ilegíveis.")
        assertEquals(MotivoFalhaImportacao.ILEGIVEL, motivoDaFalhaDeImportacao(ilegivel))
        assertEquals(MotivoFalhaImportacao.ILEGIVEL, motivoDaFalhaDeImportacao(IllegalStateException()))
    }
}
