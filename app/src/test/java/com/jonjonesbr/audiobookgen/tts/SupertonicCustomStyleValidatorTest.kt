package com.jonjonesbr.audiobookgen.tts

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupertonicCustomStyleValidatorTest {

    private fun matriz(d0: Int, d1: Int, d2: Int, valor: Double = 0.1): JSONArray {
        val a0 = JSONArray()
        repeat(d0) {
            val a1 = JSONArray()
            repeat(d1) {
                val a2 = JSONArray()
                repeat(d2) { a2.put(valor) }
                a1.put(a2)
            }
            a0.put(a1)
        }
        return a0
    }

    private fun tensor(d0: Int, d1: Int, d2: Int, tipo: String = "float32", valor: Double = 0.1): JSONObject =
        JSONObject()
            .put("dims", JSONArray(listOf(d0, d1, d2)))
            .put("type", tipo)
            .put("data", matriz(d0, d1, d2, valor))

    private fun estiloValido(): JSONObject = JSONObject()
        .put("style_ttl", tensor(1, 50, 256))
        .put("style_dp", tensor(1, 8, 16))

    private fun erroAoValidar(json: String): ErroEstiloSupertonic {
        return try {
            SupertonicCustomStyleValidator.validar(json)
            throw AssertionError("Esperava rejeição do estilo JSON.")
        } catch (e: EstiloSupertonicInvalidoException) {
            e.motivo
        }
    }

    @Test
    fun aceitaEstiloValidoComDimensoesOficiais() {
        val validado = SupertonicCustomStyleValidator.validar(estiloValido().toString())
        assertTrue(validado.has("style_ttl"))
        assertTrue(validado.has("style_dp"))
    }

    @Test
    fun rejeitaJsonInvalidoECampoAusente() {
        assertEquals(ErroEstiloSupertonic.JSON_INVALIDO, erroAoValidar("{nao-e-json"))
        val semDp = JSONObject().put("style_ttl", tensor(1, 50, 256))
        assertEquals(ErroEstiloSupertonic.CAMPO_AUSENTE, erroAoValidar(semDp.toString()))
    }

    @Test
    fun rejeitaTipoEDimensoesInvalidas() {
        val tipoErrado = estiloValido().put("style_dp", tensor(1, 8, 16, tipo = "int32"))
        assertEquals(ErroEstiloSupertonic.TIPO_INVALIDO, erroAoValidar(tipoErrado.toString()))

        val dimErrada = estiloValido().put("style_dp", tensor(1, 8, 15))
        assertEquals(ErroEstiloSupertonic.DIMENSAO_INVALIDA, erroAoValidar(dimErrada.toString()))

        val dimsDivergente = estiloValido().apply {
            getJSONObject("style_dp").put("dims", JSONArray(listOf(1, 8, 15)))
        }
        assertEquals(ErroEstiloSupertonic.DIMENSAO_INVALIDA, erroAoValidar(dimsDivergente.toString()))
    }

    @Test
    fun rejeitaValorNaoNumericoEArquivoGrande() {
        val comTexto = estiloValido().apply {
            getJSONObject("style_dp").getJSONArray("data").getJSONArray(0).getJSONArray(0).put(0, "abc")
        }
        assertEquals(ErroEstiloSupertonic.VALOR_INVALIDO, erroAoValidar(comTexto.toString()))

        val gigante = " ".repeat(SupertonicCustomStyleValidator.MAX_BYTES + 1)
        assertEquals(ErroEstiloSupertonic.ARQUIVO_GRANDE, erroAoValidar(gigante))
    }

    @Test
    fun validaIdsContraPathTraversal() {
        assertTrue(SupertonicCustomStyles.idValido("supertonic-v3-custom-a1b2c3d4-pt"))
        assertTrue(SupertonicCustomStyles.idValido("supertonic-v3-custom-deadbeef"))
        assertFalse(SupertonicCustomStyles.idValido("supertonic-v3-custom-../M1"))
        assertFalse(SupertonicCustomStyles.idValido("supertonic-v3-f1-pt"))
    }
}
