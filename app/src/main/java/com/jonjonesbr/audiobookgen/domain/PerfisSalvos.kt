package com.jonjonesbr.audiobookgen.domain

import org.json.JSONObject

internal fun ReaderUiState.salvarAparencia(): String = JSONObject()
    .put("tema", tema.name).put("fonte", fonte.name)
    .put("tamanho", tamanhoFonte.toDouble()).put("linhas", espacamento.toDouble())
    .put("letras", espacoLetras).put("paragrafos", espacoParagrafos)
    .put("margem", margemNivel).put("alinhamento", alinhamento.name)
    .put("cores", coresLeitura.json())
    .put("corDestaque", corDestaque).toString()

/** Restaura só a aparência, sem substituir conteúdo, seleção ou progresso. */
internal fun ReaderUiState.comAparencia(json: String): ReaderUiState {
    val dados = JSONObject(json)
    return copy(
        tema = TemaLeitura.valueOf(dados.getString("tema")),
        fonte = FonteLeitura.valueOf(dados.getString("fonte")),
        tamanhoFonte = dados.getDouble("tamanho").toFloat(),
        espacamento = dados.getDouble("linhas").toFloat(),
        espacoLetras = dados.getInt("letras"),
        espacoParagrafos = dados.getInt("paragrafos"),
        margemNivel = dados.getInt("margem"),
        alinhamento = AlinhamentoTexto.valueOf(dados.getString("alinhamento")),
        coresLeitura = CoresLeitura.ler(dados.optJSONObject("cores")),
        corDestaque = normalizarCorDestaque(dados.optInt("corDestaque", COR_DESTAQUE_PADRAO))
    )
}

internal data class PerfilNarracao(val ajustes: PerfilAudioLivro, val velocidade: Float) {
    fun salvar(): String = JSONObject(ajustes.toJson()).put("velocidade", velocidade.toDouble()).toString()

    companion object {
        fun ler(json: String): PerfilNarracao {
            val velocidade = JSONObject(json).getDouble("velocidade").toFloat()
            require(velocidade.isFinite() && velocidade > 0f)
            return PerfilNarracao(requireNotNull(PerfilAudioLivro.fromJson(json)), velocidade)
        }
    }
}
