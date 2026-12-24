package com.jonjonesbr.audiobookgen.domain

/**
 * Progresso que o Python manda numa linha "@progresso pct=18 eta_s=168 falhas=2" (ver utils.linha_de_progresso).
 * Só os números: a frase no idioma do app é montada pelo Android (service.TextoDeProgresso).
 */
data class ProgressoEstruturado(
    val pct: Int,
    /** Segundos até o fim. Null enquanto o Python ainda não tem base para estimar (eta_s=-1). */
    val etaSegundos: Int?,
    /** Blocos com falha ainda não recuperados (na 1ª passada: serão refeitos automaticamente). */
    val falhas: Int,
    /** Blocos pendentes da rodada de retry. Zero fora das rodadas. */
    val refazendo: Int = 0,
    /** Número da rodada de retry em curso. */
    val rodada: Int = 0,
    /** Total de rodadas de retry. */
    val rodadas: Int = 0,
    /** Conexão lenta com motor de rede (lenta=1). */
    val lenta: Boolean = false,
)

/** Faixa do tempo restante: a decisão de qual frase usar fica aqui; o texto fica no Android. */
sealed interface TempoRestante {
    object Calculando : TempoRestante
    object MenosDeUmMinuto : TempoRestante
    data class Minutos(val minutos: Int) : TempoRestante
    data class HorasEMinutos(val horas: Int, val minutos: Int) : TempoRestante
}

/** Pedaço de uma mensagem de progresso: linha estruturada, etapa ou texto comum. */
sealed interface ParteDaMensagem {
    data class Texto(val texto: String) : ParteDaMensagem
    data class Progresso(val progresso: ProgressoEstruturado) : ParteDaMensagem

    /** Etapa da conversão ("@etapa juntando"): o nome e os valores; o texto sai no idioma do app. */
    data class Etapa(val nome: String, val valores: Map<String, String>) : ParteDaMensagem
}

object ProgressoDaConversao {

    /** Primeira palavra da linha estruturada. */
    const val PREFIXO = "@progresso"

    /** Primeira palavra da linha de etapa (ver utils.linha_de_etapa no Python). */
    const val PREFIXO_ETAPA = "@etapa"

    /** Nomes de etapa que o Python manda. Cada um tem a string "conv_etapa_<nome>" nos três idiomas. */
    val ETAPAS = setOf(
        "extraindo", "testando_voz", "personagens_indisponiveis", "retomando", "preparando_voz",
        "juntando", "metadados", "finalizando", "pronto", "capitulo", "resumo",
    )

    /**
     * Separa a mensagem em linhas. A linha "@progresso" vira [ParteDaMensagem.Progresso] e a "@etapa",
     * [ParteDaMensagem.Etapa]; as outras, texto como estão.
     * O capítulo do EPUB/TXT vem na linha de cima da linha estruturada, por isso não basta olhar a mensagem inteira.
     */
    fun partes(mensagem: String): List<ParteDaMensagem> = mensagem.split("\n").map { linha ->
        val progresso = ler(linha)
        val etapa = lerEtapa(linha)
        when {
            progresso != null -> ParteDaMensagem.Progresso(progresso)
            etapa != null -> etapa
            else -> ParteDaMensagem.Texto(linha)
        }
    }

    /** Lê uma linha "@etapa <nome> chave=valor ..."; null se não for essa linha ou se faltar o nome. */
    fun lerEtapa(linha: String): ParteDaMensagem.Etapa? {
        val palavras = linha.trim().split(' ').filter { it.isNotEmpty() }
        if (palavras.firstOrNull() != PREFIXO_ETAPA || palavras.size < 2) return null
        return ParteDaMensagem.Etapa(palavras[1], camposDe(palavras.drop(2)))
    }

    /** Lê uma linha "@progresso ..."; null se não for essa linha ou se faltar o percentual. */
    fun ler(linha: String): ProgressoEstruturado? {
        val palavras = linha.trim().split(' ').filter { it.isNotEmpty() }
        val campos = camposDe(palavras.drop(1))
        val pct = campos["pct"]?.toIntOrNull()
        return if (palavras.firstOrNull() == PREFIXO && pct != null) {
            ProgressoEstruturado(
                pct = pct.coerceIn(0, PCT_MAXIMO),
                etaSegundos = campos["eta_s"]?.toIntOrNull()?.takeIf { it >= 0 },
                falhas = campos["falhas"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                refazendo = campos["refazendo"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                rodada = campos["rodada"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                rodadas = campos["rodadas"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                lenta = campos["lenta"] == "1",
            )
        } else {
            null
        }
    }

    /** Pares "chave=valor" de uma lista de palavras; o que não tem "=" ou não tem chave é ignorado. */
    private fun camposDe(palavras: List<String>): Map<String, String> = palavras.mapNotNull { palavra ->
        val igual = palavra.indexOf('=')
        if (igual <= 0) null else palavra.substring(0, igual) to palavra.substring(igual + 1)
    }.toMap()

    /** Faixa do tempo restante. Abaixo de um minuto não mostra segundos: a estimativa não é tão precisa. */
    fun tempoRestante(etaSegundos: Int?): TempoRestante = when {
        etaSegundos == null -> TempoRestante.Calculando
        etaSegundos < SEGUNDOS_POR_MINUTO -> TempoRestante.MenosDeUmMinuto
        etaSegundos < SEGUNDOS_POR_HORA -> TempoRestante.Minutos(etaSegundos / SEGUNDOS_POR_MINUTO)
        else -> TempoRestante.HorasEMinutos(
            etaSegundos / SEGUNDOS_POR_HORA,
            (etaSegundos % SEGUNDOS_POR_HORA) / SEGUNDOS_POR_MINUTO,
        )
    }

    private const val PCT_MAXIMO = 100
    private const val SEGUNDOS_POR_MINUTO = 60
    private const val SEGUNDOS_POR_HORA = 3600
}
