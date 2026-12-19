package com.jonjonesbr.audiobookgen.tts

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Motivo específico de rejeição de um arquivo de estilo JSON do Supertonic 3. */
enum class ErroEstiloSupertonic {
    ARQUIVO_GRANDE,
    JSON_INVALIDO,
    CAMPO_AUSENTE,
    TIPO_INVALIDO,
    DIMENSAO_INVALIDA,
    VALOR_INVALIDO
}

class EstiloSupertonicInvalidoException(val motivo: ErroEstiloSupertonic, detalhe: String) :
    IllegalArgumentException(detalhe)

/**
 * Valida o esquema oficial de um estilo de voz JSON do Supertonic 3 antes de gravar no aparelho:
 * `style_ttl` com formato `[1, 50, 256]` e `style_dp` com formato `[1, 8, 16]`, ambos `float32` finitos.
 */
object SupertonicCustomStyleValidator {
    const val MAX_BYTES = 2 * 1024 * 1024
    private val SHAPE_TTL = intArrayOf(1, 50, 256)
    private val SHAPE_DP = intArrayOf(1, 8, 16)
    private const val DIMS_ESPERADAS = 3

    fun validar(conteudoJson: String): JSONObject {
        val bytes = conteudoJson.toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_BYTES) {
            throw EstiloSupertonicInvalidoException(
                ErroEstiloSupertonic.ARQUIVO_GRANDE,
                "Arquivo de estilo maior que $MAX_BYTES bytes ($bytes bytes)."
            )
        }
        val raiz = try {
            JSONObject(conteudoJson)
        } catch (e: JSONException) {
            throw EstiloSupertonicInvalidoException(
                ErroEstiloSupertonic.JSON_INVALIDO,
                "JSON inválido: ${e.message}"
            )
        }
        validarTensor(raiz, "style_ttl", SHAPE_TTL)
        validarTensor(raiz, "style_dp", SHAPE_DP)
        return raiz
    }

    private fun validarTensor(raiz: JSONObject, chave: String, esperado: IntArray) {
        val tensor = raiz.optJSONObject(chave)
            ?: throw EstiloSupertonicInvalidoException(
                ErroEstiloSupertonic.CAMPO_AUSENTE,
                "Campo obrigatório '$chave' ausente ou inválido."
            )
        validarTipo(chave, tensor)
        validarDims(chave, tensor.optJSONArray("dims"), esperado)
        val dados = tensor.optJSONArray("data")
            ?: throw EstiloSupertonicInvalidoException(
                ErroEstiloSupertonic.CAMPO_AUSENTE,
                "Campo '$chave.data' ausente ou inválido."
            )
        validarMatriz3d(chave, dados, esperado)
    }

    private fun validarTipo(chave: String, tensor: JSONObject) {
        if (!tensor.has("type") || tensor.isNull("type")) return
        val tipo = tensor.optString("type", "")
        if (!tipo.equals("float32", ignoreCase = true)) {
            throw EstiloSupertonicInvalidoException(
                ErroEstiloSupertonic.TIPO_INVALIDO,
                "Tipo inesperado em '$chave.type': '$tipo'."
            )
        }
    }

    private fun validarDims(chave: String, dims: JSONArray?, esperado: IntArray) {
        if (dims == null) return
        val valido = dims.length() == DIMS_ESPERADAS &&
            (0 until DIMS_ESPERADAS).all { i ->
                dims.opt(i) is Number && dims.optDouble(i) == esperado[i].toDouble()
            }
        if (!valido) {
            throw EstiloSupertonicInvalidoException(
                ErroEstiloSupertonic.DIMENSAO_INVALIDA,
                "Dimensão inesperada em '$chave.dims'."
            )
        }
    }

    private fun validarMatriz3d(chave: String, nivel0: JSONArray, esperado: IntArray) {
        if (nivel0.length() != esperado[0]) {
            throw dimensaoInvalida(chave, esperado)
        }
        for (i in 0 until esperado[0]) {
            val nivel1 = nivel0.optJSONArray(i) ?: throw dimensaoInvalida(chave, esperado)
            if (nivel1.length() != esperado[1]) throw dimensaoInvalida(chave, esperado)
            for (j in 0 until esperado[1]) {
                val nivel2 = nivel1.optJSONArray(j) ?: throw dimensaoInvalida(chave, esperado)
                if (nivel2.length() != esperado[2]) throw dimensaoInvalida(chave, esperado)
                validarLinha(chave, nivel2, esperado[2])
            }
        }
    }

    private fun validarLinha(chave: String, linha: JSONArray, tamanho: Int) {
        for (k in 0 until tamanho) {
            val valor = linha.opt(k)
            val numero = (valor as? Number)?.toDouble()
            if (numero == null || !numero.isFinite()) {
                throw EstiloSupertonicInvalidoException(
                    ErroEstiloSupertonic.VALOR_INVALIDO,
                    "Valor não numérico ou não finito em '$chave.data'."
                )
            }
        }
    }

    private fun dimensaoInvalida(chave: String, esperado: IntArray) =
        EstiloSupertonicInvalidoException(
            ErroEstiloSupertonic.DIMENSAO_INVALIDA,
            "Formato inválido em '$chave.data' (esperado [${esperado.joinToString(", ")}])."
        )
}
