package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.content.SharedPreferences
import com.jonjonesbr.audiobookgen.domain.AlinhamentoTexto
import com.jonjonesbr.audiobookgen.domain.COR_DESTAQUE_PADRAO
import com.jonjonesbr.audiobookgen.domain.FonteLeitura
import com.jonjonesbr.audiobookgen.domain.PerfilAudioLivro
import com.jonjonesbr.audiobookgen.domain.PerfilNarracao
import com.jonjonesbr.audiobookgen.domain.ReaderUiState
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.domain.normalizarCorDestaque
import com.jonjonesbr.audiobookgen.domain.salvarAparencia
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal const val MAX_NOME_PERFIL = 48

private const val CAMPO_NOME = "nome"
private const val CAMPO_DADOS = "dados"
private const val FONTE_MIN = 12.0
private const val FONTE_MAX = 24.0
private const val LINHAS_MIN = 1.0
private const val LINHAS_MAX = 2.0
private const val NIVEL_MAX = 2
private const val PAUSA_MAX_MS = 5000
private const val VELOCIDADE_MIN = 0.5
private const val VELOCIDADE_MAX = 2.5

private val camposEntrada = setOf(CAMPO_NOME, CAMPO_DADOS)
private val camposLeitura = setOf(
    "tema", "fonte", "tamanho", "linhas", "letras", "paragrafos", "margem", "alinhamento", "corDestaque", "cores"
)
private val camposAudio = setOf("tom", "agudos", "tomFalas", "pausa", "buffer", "velocidade")
private val temasValidos = TemaLeitura.entries.map { it.name }.toSet()
private val fontesValidas = FonteLeitura.entries.map { it.name }.toSet()
private val alinhamentosValidos = AlinhamentoTexto.entries.map { it.name }.toSet()
private val gruposPorId = GrupoPerfil.entries.associateBy { it.id }

internal enum class GrupoPerfil(val id: String) {
    LEITURA("leitura"),
    AUDIO("audio")
}

internal data class ResultadoImportacaoPerfis(val importados: Int, val ignorados: Int)

internal object PerfisSalvosStore {
    private fun prefs(ctx: Context, grupo: GrupoPerfil): SharedPreferences =
        ctx.getSharedPreferences("perfis_${grupo.id}", Context.MODE_PRIVATE)

    fun nomes(ctx: Context, grupo: GrupoPerfil): List<String> =
        prefs(ctx, grupo).all.keys.sortedWith(String.CASE_INSENSITIVE_ORDER)

    fun ler(ctx: Context, grupo: GrupoPerfil, nome: String): String? =
        prefs(ctx, grupo).getString(nome, null)

    fun nomeValido(nome: String): Boolean {
        val limpo = nome.trim()
        return limpo.isNotEmpty() && limpo.length <= MAX_NOME_PERFIL
    }

    fun existe(ctx: Context, grupo: GrupoPerfil, nome: String): Boolean =
        prefs(ctx, grupo).contains(nome.trim())

    fun salvar(ctx: Context, grupo: GrupoPerfil, nome: String, json: String): Boolean {
        val chave = nome.trim()
        val salvo = nomeValido(chave) && !prefs(ctx, grupo).contains(chave)
        if (salvo) prefs(ctx, grupo).edit().putString(chave, json).apply()
        return salvo
    }

    fun remover(ctx: Context, grupo: GrupoPerfil, nome: String) {
        prefs(ctx, grupo).edit().remove(nome).apply()
    }

    fun exportar(ctx: Context): String {
        val raiz = JSONObject()
        GrupoPerfil.entries.forEach { grupo ->
            val arr = JSONArray()
            nomes(ctx, grupo).forEach { nome ->
                val bruto = ler(ctx, grupo, nome)
                val reconstruido = bruto?.let { reconstruirSeguro(grupo, it) }
                if (nomeValido(nome) && reconstruido != null) {
                    arr.put(JSONObject().put(CAMPO_NOME, nome).put(CAMPO_DADOS, JSONObject(reconstruido)))
                }
            }
            raiz.put(grupo.id, arr)
        }
        return raiz.toString()
    }

    fun valido(texto: String): Boolean = try {
        decodificar(texto)
        true
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: JSONException) {
        false
    }

    fun importarMerge(ctx: Context, texto: String): ResultadoImportacaoPerfis {
        val mapa = decodificar(texto)
        var importados = 0
        var ignorados = 0
        mapa.forEach { (grupo, entradas) ->
            val p = prefs(ctx, grupo)
            val editor = p.edit()
            var mudou = false
            entradas.forEach { (nome, json) ->
                if (p.contains(nome)) {
                    ignorados++
                } else {
                    editor.putString(nome, json)
                    importados++
                    mudou = true
                }
            }
            if (mudou) editor.apply()
        }
        return ResultadoImportacaoPerfis(importados = importados, ignorados = ignorados)
    }
}

private fun decodificar(texto: String): Map<GrupoPerfil, Map<String, String>> {
    val raiz = JSONObject(texto)
    val resultado = LinkedHashMap<GrupoPerfil, Map<String, String>>()
    val chaves = raiz.keys()
    while (chaves.hasNext()) {
        val chave = chaves.next()
        val grupo = gruposPorId[chave] ?: throw IllegalArgumentException("Grupo inválido: $chave")
        val lista = raiz.getJSONArray(chave)
        resultado[grupo] = decodificarGrupo(grupo, lista)
    }
    return resultado
}

private fun decodificarGrupo(grupo: GrupoPerfil, lista: JSONArray): Map<String, String> {
    val entradas = LinkedHashMap<String, String>()
    for (i in 0 until lista.length()) {
        val item = lista.getJSONObject(i)
        exigirApenasChaves(item, camposEntrada)
        val nomeBruto = item.opt(CAMPO_NOME) as? String
        require(nomeBruto != null && PerfisSalvosStore.nomeValido(nomeBruto)) { "Nome inválido" }
        val nome = nomeBruto.trim()
        require(nome !in entradas) { "Nome duplicado: $nome" }
        val dados = item.opt(CAMPO_DADOS) as? JSONObject ?: throw IllegalArgumentException("Dados inválidos")
        val json = when (grupo) {
            GrupoPerfil.LEITURA -> reconstruirLeitura(dados)
            GrupoPerfil.AUDIO -> reconstruirAudio(dados)
        }
        entradas[nome] = json
    }
    return entradas
}

private fun reconstruirSeguro(grupo: GrupoPerfil, json: String): String? = runCatching {
    val dados = JSONObject(json)
    when (grupo) {
        GrupoPerfil.LEITURA -> reconstruirLeitura(dados)
        GrupoPerfil.AUDIO -> reconstruirAudio(dados)
    }
}.getOrNull()

private fun reconstruirLeitura(dados: JSONObject): String {
    exigirApenasChaves(dados, camposLeitura)
    val tema = exigirEnum(dados, "tema", temasValidos)
    val fonte = exigirEnum(dados, "fonte", fontesValidas)
    val alinhamento = exigirEnum(dados, "alinhamento", alinhamentosValidos)
    val tamanho = exigirDouble(dados, "tamanho", FONTE_MIN, FONTE_MAX).toFloat()
    val linhas = exigirDouble(dados, "linhas", LINHAS_MIN, LINHAS_MAX).toFloat()
    val letras = exigirInt(dados, "letras", 0, NIVEL_MAX)
    val paragrafos = exigirInt(dados, "paragrafos", 0, NIVEL_MAX)
    val margem = exigirInt(dados, "margem", 0, NIVEL_MAX)
    val corDestaque = if (dados.has("corDestaque")) {
        val bruto = dados.opt("corDestaque")
        require(bruto is Int) { "corDestaque inválido" }
        normalizarCorDestaque(bruto)
    } else {
        COR_DESTAQUE_PADRAO
    }
    return ReaderUiState(
        tema = TemaLeitura.valueOf(tema),
        fonte = FonteLeitura.valueOf(fonte),
        tamanhoFonte = tamanho,
        espacamento = linhas,
        espacoLetras = letras,
        espacoParagrafos = paragrafos,
        margemNivel = margem,
        alinhamento = AlinhamentoTexto.valueOf(alinhamento),
        coresLeitura = com.jonjonesbr.audiobookgen.domain.CoresLeitura.ler(dados.optJSONObject("cores")),
        corDestaque = corDestaque
    ).salvarAparencia()
}

private fun reconstruirAudio(dados: JSONObject): String {
    exigirApenasChaves(dados, camposAudio)
    val tom = exigirInt(dados, "tom", AppPrefs.TIMBRE_TOM_MIN, AppPrefs.TIMBRE_TOM_MAX)
    val agudos = exigirInt(dados, "agudos", 0, AppPrefs.TIMBRE_AGUDOS_MAX)
    val tomFalas = exigirInt(dados, "tomFalas", AppPrefs.TIMBRE_TOM_MIN, AppPrefs.TIMBRE_TOM_MAX)
    val pausa = exigirInt(dados, "pausa", 0, PAUSA_MAX_MS)
    val buffer = exigirBuffer(dados)
    val velocidade = exigirDouble(dados, "velocidade", VELOCIDADE_MIN, VELOCIDADE_MAX).toFloat()
    val ajustes = PerfilAudioLivro(
        tomMeiosTons = tom,
        agudosDb = agudos,
        tomNasFalasMeiosTons = tomFalas,
        pausaFinalFraseMs = pausa,
        bufferAdiante = buffer
    )
    return PerfilNarracao(ajustes, velocidade).salvar()
}

private fun exigirApenasChaves(obj: JSONObject, permitidas: Set<String>) {
    val chaves = obj.keys()
    while (chaves.hasNext()) {
        val chave = chaves.next()
        require(chave in permitidas) { "Campo não permitido: $chave" }
    }
}

private fun exigirEnum(obj: JSONObject, chave: String, validos: Set<String>): String {
    val valor = obj.opt(chave) as? String
    require(valor != null && valor in validos) { "Valor inválido para $chave" }
    return valor
}

private fun exigirDouble(obj: JSONObject, chave: String, min: Double, max: Double): Double {
    val bruto = obj.opt(chave)
    require(bruto is Number) { "Número esperado para $chave" }
    val valor = bruto.toDouble()
    require(valor.isFinite() && valor in min..max) { "Valor fora da faixa para $chave" }
    return valor
}

private fun exigirInt(obj: JSONObject, chave: String, min: Int, max: Int): Int {
    val bruto = obj.opt(chave)
    require(bruto is Int || bruto is Long) { "Inteiro esperado para $chave" }
    val valor = (bruto as Number).toLong()
    require(valor in min.toLong()..max.toLong()) { "Inteiro fora da faixa para $chave" }
    return valor.toInt()
}

private fun exigirBuffer(obj: JSONObject): Int {
    val bruto = obj.opt("buffer")
    require(bruto is Int || bruto is Long) { "Inteiro esperado para buffer" }
    val valor = (bruto as Number).toLong()
    val valido = valor == AppPrefs.BUFFER_ADIANTE_AUTOMATICO.toLong() ||
        valor in AppPrefs.BUFFER_ADIANTE_MIN.toLong()..AppPrefs.BUFFER_ADIANTE_MAX.toLong()
    require(valido) { "Buffer fora da faixa" }
    return valor.toInt()
}
