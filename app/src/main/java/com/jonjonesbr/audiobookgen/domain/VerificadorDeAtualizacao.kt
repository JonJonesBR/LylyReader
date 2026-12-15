package com.jonjonesbr.audiobookgen.domain

import org.json.JSONObject

/**
 * Metadados de uma release publicada no GitHub pronta para atualização in-app.
 */
data class InfoAtualizacao(
    val versao: String,
    val titulo: String,
    val notas: String,
    val urlApk: String,
    val tamanhoBytes: Long,
    val urlPagina: String,
    /** SHA-256 (hex minúsculo) que o GitHub publica para o asset (`digest`); nulo em releases antigas sem ele. */
    val sha256: String? = null,
)

/**
 * Lógica pura de comparação de versões e leitura do JSON de `releases/latest` do GitHub.
 */
object VerificadorDeAtualizacao {
    /** Intervalo da frequência padrão ([FrequenciaAtualizacao.PADRAO], a cada 2 dias). */
    val INTERVALO_PADRAO_MS: Long = requireNotNull(FrequenciaAtualizacao.PADRAO.intervaloMs)

    /**
     * Compara duas versões semânticas (ex.: `"v1.9.15"` vs `"1.9.16"`).
     * Devolve negativo se [atual] < [remota], 0 se iguais, positivo se [atual] > [remota].
     */
    fun compararVersoes(atual: String, remota: String): Int {
        val a = partesNumericas(atual)
        val b = partesNumericas(remota)
        val max = maxOf(a.size, b.size)
        for (i in 0 until max) {
            val va = a.getOrElse(i) { 0 }
            val vb = b.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun partesNumericas(versao: String): List<Int> {
        val limpa = versao.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        if (limpa.isEmpty()) return listOf(0)
        return limpa.split('.').map { it.toIntOrNull() ?: 0 }
    }

    /**
     * Extrai [InfoAtualizacao] do JSON de `/releases/latest` do GitHub.
     * Ignora drafts, prereleases e releases sem asset `.apk` com URL HTTPS.
     */
    fun parseReleaseJson(json: String): InfoAtualizacao? {
        val obj = if (json.isBlank()) null else runCatching { JSONObject(json) }.getOrNull()
        val invalida = obj == null || obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)
        val tag = if (invalida) "" else obj!!.optString("tag_name", "").trim()
        val assets = if (tag.isEmpty()) null else obj?.optJSONArray("assets")
        val asset = assets?.let(::selecionarAssetApk)
        val sha256 = asset?.let { assets?.optJSONObject(it.third)?.let(::sha256DoDigest) }
        return if (asset == null) {
            null
        } else {
            val versao = tag.removePrefix("v").removePrefix("V")
            InfoAtualizacao(
                versao = versao,
                titulo = obj!!.optString("name", "").trim().ifEmpty { "v$versao" },
                notas = obj.optString("body", "").trim(),
                urlApk = asset.first,
                tamanhoBytes = asset.second,
                urlPagina = obj.optString("html_url", "").trim(),
                sha256 = sha256,
            )
        }
    }

    /** `"sha256:<hex>"` do campo `digest` do asset; qualquer outro formato vira nulo. */
    private fun sha256DoDigest(asset: JSONObject): String? {
        val hex = asset.optString("digest", "").trim().lowercase()
            .takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
        return hex?.takeIf { HEX_SHA256.matches(it) }
    }

    private val HEX_SHA256 = Regex("[0-9a-f]{64}")

    /** Nome seguro para o arquivo baixado: só letras, dígitos, ponto, hífen e sublinhado, vindos da tag. */
    fun nomeDoArquivoApk(versao: String): String {
        val limpa = versao.filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
            .trim('.').take(MAX_CHARS_VERSAO_NO_NOME)
        return "LylyReader-${limpa.ifEmpty { "nova" }}.apk"
    }

    private const val MAX_CHARS_VERSAO_NO_NOME = 40

    /** Devolve (URL, tamanho, índice no array) do melhor asset `.apk`. */
    private fun selecionarAssetApk(assets: org.json.JSONArray): Triple<String, Long, Int>? {
        var melhorUrl = ""
        var melhorTamanho = 0L
        var melhorIndice = -1
        var preferido = false
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val nome = asset.optString("name", "")
            val url = asset.optString("browser_download_url", "")
            val valido = nome.endsWith(".apk", ignoreCase = true) && url.startsWith("https://", ignoreCase = true)
            val ehPreferido = nome.startsWith("LylyReader-", ignoreCase = true)
            val substitui = melhorUrl.isEmpty() || (ehPreferido && !preferido)
            if (valido && substitui) {
                melhorUrl = url
                melhorTamanho = asset.optLong("size", 0L).coerceAtLeast(0L)
                melhorIndice = i
                preferido = ehPreferido
            }
        }
        return if (melhorUrl.isEmpty()) null else Triple(melhorUrl, melhorTamanho, melhorIndice)
    }

    /** Já passou [intervaloMs] desde a última checagem? Um relógio que voltou para trás também conta como sim. */
    fun deveVerificarAutomaticamente(
        ultimaChecagemMs: Long,
        agoraMs: Long,
        intervaloMs: Long = INTERVALO_PADRAO_MS,
    ): Boolean = ultimaChecagemMs <= 0L || agoraMs < ultimaChecagemMs || (agoraMs - ultimaChecagemMs) >= intervaloMs

    /**
     * Decide a checagem automática ao abrir o app conforme a [frequencia] escolhida pelo usuário.
     * [AO_ABRIR][FrequenciaAtualizacao.AO_ABRIR] checa uma vez por abertura do app ([jaVerificouNestaAbertura]);
     * as demais respeitam o intervalo desde a última checagem; [NUNCA][FrequenciaAtualizacao.NUNCA] nunca checa.
     */
    fun deveVerificarAutomaticamente(
        frequencia: FrequenciaAtualizacao,
        ultimaChecagemMs: Long,
        agoraMs: Long,
        jaVerificouNestaAbertura: Boolean,
    ): Boolean {
        val intervalo = frequencia.intervaloMs
        return when {
            intervalo == null -> false
            frequencia == FrequenciaAtualizacao.AO_ABRIR -> !jaVerificouNestaAbertura
            else -> deveVerificarAutomaticamente(ultimaChecagemMs, agoraMs, intervalo)
        }
    }

    /**
     * A atualização que acabou de ser instalada foi pedida pelo próprio app há pouco ([JANELA_REABRIR_MS])?
     * Só nesse caso o app volta a se abrir sozinho; atualizações feitas por outro caminho não abrem nada.
     */
    fun atualizacaoPedidaPeloApp(pedidaEmMs: Long, agoraMs: Long): Boolean =
        pedidaEmMs > 0L && agoraMs >= pedidaEmMs && (agoraMs - pedidaEmMs) <= JANELA_REABRIR_MS

    const val JANELA_REABRIR_MS: Long = 30L * 60L * 1000L

    fun deveAvisarUsuario(
        versaoAtual: String,
        remota: InfoAtualizacao,
        versaoIgnorada: String?,
    ): Boolean {
        if (compararVersoes(versaoAtual, remota.versao) >= 0) return false
        val ignorada = versaoIgnorada?.trim()?.removePrefix("v")?.removePrefix("V")
        return ignorada.isNullOrEmpty() || compararVersoes(ignorada, remota.versao) != 0
    }
}
