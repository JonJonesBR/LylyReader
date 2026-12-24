package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.data.StatsStore.DiaStats
import java.time.LocalDate

/** Quantos dias ficam detalhados; os mais antigos que isso são somados em [TotaisArquivados]. */
const val DIAS_RETIDOS = 60

/** Soma dos dias que já saíram da janela. [ate] é o último dia somado (yyyy-MM-dd), null se nunca houve poda. */
data class TotaisArquivados(val ouvidos: Int, val lidos: Int, val ate: String?)

/** Dias que ficam na janela e o arquivo já com os que saíram. */
data class Poda(val retidos: List<DiaStats>, val arquivado: TotaisArquivados)

/**
 * Dias seguidos com atividade. Começa em hoje; se hoje ainda não teve leitura, começa em
 * ontem, para a sequência não zerar enquanto o dia não acaba.
 */
fun sequenciaDeDias(diasComAtividade: Set<LocalDate>, hoje: LocalDate): Int {
    var dia = if (hoje in diasComAtividade) hoje else hoje.minusDays(1)
    var sequencia = 0
    while (dia in diasComAtividade) {
        sequencia++
        dia = dia.minusDays(1)
    }
    return sequencia
}

/** Mantém os [retidos] dias mais recentes; os mais antigos são somados ao arquivo na mesma passada. */
fun podarParaArquivo(dias: List<DiaStats>, retidos: Int, arquivado: TotaisArquivados): Poda {
    val ordenados = dias.sortedBy { it.data }
    val saem = ordenados.dropLast(retidos)
    if (saem.isEmpty()) return Poda(ordenados, arquivado)
    return Poda(ordenados.takeLast(retidos), somarAoArquivo(arquivado, saem))
}

private fun somarAoArquivo(arquivado: TotaisArquivados, saem: List<DiaStats>) = TotaisArquivados(
    ouvidos = arquivado.ouvidos + saem.sumOf { it.minutosOuvidos },
    lidos = arquivado.lidos + saem.sumOf { it.minutosLidos },
    ate = listOfNotNull(arquivado.ate, saem.last().data).maxOrNull()
)

/**
 * Entre dois arquivos vale o de [TotaisArquivados.ate] mais recente, sem somar os dois (os dias
 * se sobrepõem). Empate de data: fica o maior de cada total, que é o caso de importar o mesmo backup.
 */
fun escolherTotaisArquivados(local: TotaisArquivados, importado: TotaisArquivados): TotaisArquivados =
    when {
        compareValues(local.ate, importado.ate) > 0 -> local
        compareValues(local.ate, importado.ate) < 0 -> importado
        else -> TotaisArquivados(
            maxOf(local.ouvidos, importado.ouvidos),
            maxOf(local.lidos, importado.lidos),
            local.ate
        )
    }

/** Une dias pela data guardando o maior valor de cada lado: nunca apaga progresso já registrado. */
fun juntarDias(locais: List<DiaStats>, importados: List<DiaStats>): List<DiaStats> {
    val porData = locais.associateBy { it.data }.toMutableMap()
    importados.forEach { dia ->
        val atual = porData[dia.data]
        porData[dia.data] = if (atual == null) dia else DiaStats(
            dia.data,
            maxOf(atual.minutosOuvidos, dia.minutosOuvidos),
            maxOf(atual.minutosLidos, dia.minutosLidos)
        )
    }
    return porData.values.toList()
}

/**
 * Importação de backup. Dias até o `ate` do arquivo escolhido já estão nele, então não entram
 * de novo: importar duas vezes o mesmo backup não dobra nada.
 */
fun mesclarImportacao(
    diasLocais: List<DiaStats>,
    arquivoLocal: TotaisArquivados,
    diasImportados: List<DiaStats>,
    arquivoImportado: TotaisArquivados
): Poda {
    val arquivo = escolherTotaisArquivados(arquivoLocal, arquivoImportado)
    val ate = arquivo.ate
    val novos = juntarDias(diasLocais, diasImportados).filter { ate == null || it.data > ate }
    return semEncolher(podarParaArquivo(novos, DIAS_RETIDOS, arquivo), diasLocais, arquivoLocal)
}

/** Dias só deste aparelho até o `ate` do backup saem da lista: a diferença vai ao arquivo e o total não diminui. */
private fun semEncolher(poda: Poda, diasLocais: List<DiaStats>, arquivoLocal: TotaisArquivados): Poda {
    val faltaOuvidos = arquivoLocal.ouvidos + diasLocais.sumOf { it.minutosOuvidos } -
        poda.arquivado.ouvidos - poda.retidos.sumOf { it.minutosOuvidos }
    val faltaLidos = arquivoLocal.lidos + diasLocais.sumOf { it.minutosLidos } -
        poda.arquivado.lidos - poda.retidos.sumOf { it.minutosLidos }
    val arquivado = poda.arquivado.copy(
        ouvidos = poda.arquivado.ouvidos + faltaOuvidos.coerceAtLeast(0),
        lidos = poda.arquivado.lidos + faltaLidos.coerceAtLeast(0)
    )
    return poda.copy(arquivado = arquivado)
}
