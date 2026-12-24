package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmostraVozUseCaseTest {

    @Test
    fun `nome do cache usa o prefixo do motor e o formato preview_motor_hash_hash wav`() {
        val nome = nomeArquivoCacheAmostra("onnx", "f1", "Olá")
        assertEquals("preview_onnx_${"f1".hashCode()}_${"Olá".hashCode()}.wav", nome)
    }

    @Test
    fun `mesmo motor voz e texto geram o mesmo nome para reaproveitar o cache`() {
        assertEquals(
            nomeArquivoCacheAmostra("android", "voz", "texto"),
            nomeArquivoCacheAmostra("android", "voz", "texto")
        )
    }

    @Test
    fun `texto diferente gera nome diferente`() {
        assertNotEquals(
            nomeArquivoCacheAmostra("android", "voz", "um"),
            nomeArquivoCacheAmostra("android", "voz", "dois")
        )
    }

    @Test
    fun `motores diferentes nunca compartilham o mesmo arquivo`() {
        assertNotEquals(
            nomeArquivoCacheAmostra("android", "voz", "texto"),
            nomeArquivoCacheAmostra("onnx", "voz", "texto")
        )
    }

    @Test
    fun `ritmo e texto da comparacao isolam o cache`() {
        val nomes = listOf("onnx_100" to "um", "onnx_120" to "um", "onnx_100" to "dois", "onnx_120" to "dois")
            .map { (prefixo, texto) -> nomeArquivoCacheAmostra(prefixo, "voz", texto) }
        assertEquals(nomes.size, nomes.toSet().size)
    }

    @Test
    fun amostraPhononNaoCitaKokoro() {
        // Falha do Phonon nunca usa a mensagem do Kokoro (que fala de download).
        assertNotEquals(R.string.preview_kokoro_falha, recursoFalhaAmostra("phonon", porRede = true))
        assertEquals(R.string.amostra_falha_voz, recursoFalhaAmostra("phonon"))
    }

    @Test
    fun `falha ao baixar a amostra do kokoro usa a mensagem de rede`() {
        assertEquals(R.string.preview_kokoro_falha, recursoFalhaAmostra("kokoro", porRede = true))
    }

    @Test
    fun `falha com motivo conhecido cita a voz e o motivo`() {
        assertEquals("⚠ Francisca: Sem conexão.", motivoDaFalhaDeAmostra("Francisca", "Sem conexão.", "Tente de novo."))
        assertNull(motivoDaFalhaDeAmostra("Francisca", "Tente de novo.", "Tente de novo."))
    }

    @Test
    fun `falha de sintese local nunca fala de rede`() {
        assertEquals(R.string.amostra_falha_voz, recursoFalhaAmostra("kokoro"))
    }
}
