package com.jonjonesbr.audiobookgen.domain

import org.json.JSONObject

enum class Camada(val aceitaAlfa: Boolean) {
    PAPEL(false), TEXTO(false), PARAGRAFO(true), BARRA(true), TRECHO(true), PALAVRA(true)
}

enum class EstiloGrifo { PREENCHIMENTO, SUBLINHADO, CONTORNO }

/** Ausente herda do tema. Zero é uma cor transparente válida, inclusive sobre papel preto. */
data class CoresLeitura(
    val cores: Map<Camada, Int> = emptyMap(),
    val estilo: EstiloGrifo = EstiloGrifo.PREENCHIMENTO
) {
    fun comCor(camada: Camada, cor: Int?): CoresLeitura {
        val novas = cores.toMutableMap()
        if (cor == null) novas.remove(camada) else novas[camada] = if (camada.aceitaAlfa) cor else cor or OPACO
        return copy(cores = novas)
    }

    fun unificar() = copy(cores = cores.filterKeys { !it.aceitaAlfa })

    fun json() = JSONObject().apply {
        put("estilo", estilo.name)
        cores.forEach { (camada, cor) -> put(camada.name, cor) }
    }

    companion object {
        fun ler(obj: JSONObject?): CoresLeitura {
            val estilo = EstiloGrifo.entries.find { it.name == obj?.optString("estilo") }
            var resultado = CoresLeitura(estilo = estilo ?: EstiloGrifo.PREENCHIMENTO)
            Camada.entries.forEach { camada ->
                val valor = obj?.opt(camada.name) as? Int
                if (valor != null) resultado = resultado.comCor(camada, valor)
            }
            return resultado
        }
    }
}

enum class TomApp { PADRAO, ROXO, AZUL, VERDE, ROSA, LARANJA, TURQUESA }

data class CoresApp(
    val acento: TomApp = TomApp.PADRAO,
    val menus: TomApp = TomApp.PADRAO,
    val fundo: TomApp = TomApp.PADRAO
) {
    fun json() = JSONObject().put("acento", acento.name).put("menus", menus.name).put("fundo", fundo.name)

    companion object {
        fun ler(obj: JSONObject?): CoresApp {
            fun tom(chave: String) = TomApp.entries.find { it.name == obj?.optString(chave) } ?: TomApp.PADRAO
            return CoresApp(tom("acento"), tom("menus"), tom("fundo"))
        }
    }
}

private const val OPACO = -0x1000000
private const val RADIX_HEX = 16
private val formatoHex = Regex("#?[0-9a-fA-F]{6}")

internal fun lerHex(texto: String): Int? = texto.trim().takeIf { formatoHex.matches(it) }
    ?.removePrefix("#")?.toInt(RADIX_HEX)?.or(OPACO)

internal data class PaletaFavorita(
    val nome: String,
    val app: CoresApp? = null,
    val leitor: CoresLeitura = CoresLeitura(),
    val base: Int = COR_DESTAQUE_PADRAO
) {
    fun json() = JSONObject().apply {
        put("nome", nome)
        if (app != null) put("app", app.json()) else {
            put("leitor", leitor.json())
            put("base", base)
        }
    }

    companion object {
        const val MAX_NOME = 40
        const val LIMITE = 100

        fun ler(lista: org.json.JSONArray): List<PaletaFavorita> =
            (0 until minOf(lista.length(), LIMITE)).mapNotNull { indice ->
                val obj = lista.optJSONObject(indice) ?: return@mapNotNull null
                val nome = (obj.opt("nome") as? String)?.trim()?.take(MAX_NOME)
                if (nome.isNullOrEmpty()) return@mapNotNull null
                PaletaFavorita(
                    nome, obj.optJSONObject("app")?.let { CoresApp.ler(it) },
                    CoresLeitura.ler(obj.optJSONObject("leitor")), normalizarCorDestaque(obj.optInt("base"))
                )
            }
    }
}
