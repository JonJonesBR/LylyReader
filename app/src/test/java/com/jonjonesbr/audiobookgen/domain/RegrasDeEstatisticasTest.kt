package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.data.StatsStore.DiaStats
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class RegrasDeEstatisticasTest {

    private val hoje = LocalDate.of(2026, 12, 24)
    private val semArquivo = TotaisArquivados(0, 0, null)

    @Test
    fun dia61EntraNoArquivado() {
        // 61 dias com 1..61 minutos ouvidos: o mais antigo (61 min) sai da janela de 60.
        val dias = (0 until 61).map { DiaStats(hoje.minusDays(it.toLong()).toString(), it + 1, 0) }

        val poda = podarParaArquivo(dias, DIAS_RETIDOS, semArquivo)

        assertEquals(DIAS_RETIDOS, poda.retidos.size)
        assertEquals(61, poda.arquivado.ouvidos)
        assertEquals(hoje.minusDays(60).toString(), poda.arquivado.ate)
        assertEquals((1..61).sum(), poda.arquivado.ouvidos + poda.retidos.sumOf { it.minutosOuvidos })
    }

    @Test
    fun sequenciaValeAteOntem() {
        val ontem = hoje.minusDays(1)
        // Hoje ainda sem leitura: a sequência de ontem e anteontem continua valendo.
        assertEquals(2, sequenciaDeDias(setOf(ontem, ontem.minusDays(1)), hoje))
        assertEquals(0, sequenciaDeDias(emptySet(), hoje))
    }

    @Test
    fun sequenciaQuebraComUmDiaVazio() {
        val ontem = hoje.minusDays(1)
        // Anteontem sem leitura quebra a sequência: só hoje e ontem contam.
        assertEquals(2, sequenciaDeDias(setOf(hoje, ontem, hoje.minusDays(3)), hoje))
        assertEquals(1, sequenciaDeDias(setOf(hoje, hoje.minusDays(2)), hoje))
    }

    @Test
    fun importarDuasVezesNaoDobra() {
        val locais = (0 until 3).map { DiaStats(hoje.minusDays(it.toLong()).toString(), 1, 1) }
        // Mesmo backup, importado duas vezes: o arquivo é o mesmo nos dois lados.
        val arquivoDoBackup = TotaisArquivados(10, 20, "2026-01-01")
        val importados = listOf(DiaStats("2025-12-31", 5, 5), DiaStats(hoje.toString(), 2, 2))

        val primeira = mesclarImportacao(locais, arquivoDoBackup, importados, arquivoDoBackup)
        val segunda = mesclarImportacao(primeira.retidos, primeira.arquivado, importados, arquivoDoBackup)

        assertEquals(primeira, segunda)
        assertEquals(10, segunda.arquivado.ouvidos)
        assertEquals(2, segunda.retidos.first { it.data == hoje.toString() }.minutosOuvidos)
    }

    @Test
    fun importarBackupComArquivoMaisNovoNaoDiminuiOTotalLocal() {
        val locais = listOf(DiaStats("2026-10-01", 500, 40), DiaStats("2026-12-24", 10, 0))
        val arquivoDoBackup = TotaisArquivados(20, 90, "2026-11-01")

        val primeira = mesclarImportacao(locais, semArquivo, emptyList(), arquivoDoBackup)
        val segunda = mesclarImportacao(primeira.retidos, primeira.arquivado, emptyList(), arquivoDoBackup)

        assertEquals(TotaisArquivados(500, 90, "2026-11-01"), primeira.arquivado)
        assertEquals(primeira, segunda)
    }

    @Test
    fun viradaDeMesEAno() {
        val virada = LocalDate.of(2027, 1, 1)
        assertEquals(2, sequenciaDeDias(setOf(LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 30)), virada))

        // Poda cruzando o ano: 2026-01-01 é mais antigo que 2026-12-31 e vai para o arquivo.
        val dias = listOf(DiaStats("2026-12-31", 1, 0), DiaStats("2026-01-01", 5, 0))
        val poda = podarParaArquivo(dias, 1, semArquivo)
        assertEquals(listOf("2026-12-31"), poda.retidos.map { it.data })
        assertEquals(5, poda.arquivado.ouvidos)
        assertEquals("2026-01-01", poda.arquivado.ate)
    }
}
