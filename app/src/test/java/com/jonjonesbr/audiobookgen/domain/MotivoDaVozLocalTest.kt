package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.R
import org.junit.Assert.assertEquals
import org.junit.Test

class MotivoDaVozLocalTest {

    @Test
    fun `erros dos motores do aparelho dizem o motivo`() {
        val esperado = mapOf(
            "Baixe o pacote Pocket pt em Vozes Offline." to R.string.erro_tts_offline_nao_baixada,
            "Baixe as vozes Phonon em Downloads." to R.string.erro_tts_offline_nao_baixada,
            "Supertonic: arquivo do modelo ausente/vazio: /x/y.onnx" to R.string.erro_tts_offline_nao_baixada,
            "Prepare a clonagem deste idioma em Ajustes → Vozes clonadas." to R.string.clone_prep_needed,
            "A voz clonada não foi encontrada no aparelho." to R.string.erro_tts_voz_nao_disponivel,
            "Voz Pocket não reconhecida: x" to R.string.erro_tts_voz_nao_disponivel,
            "Motor 'com.exemplo' indisponível" to R.string.erro_tts_voz_nao_disponivel,
            "o processo isolado do Phonon foi encerrado durante a síntese" to R.string.erro_tts_offline_sem_memoria,
            "o processo isolado morreu durante a síntese (crash nativo)" to R.string.erro_tts_offline_sem_memoria,
            "não foi possível conectar ao processo Pocket" to R.string.erro_tts_offline_nao_respondeu,
            "Falha no chunk 0 (voz=v): timeout (motor não respondeu a tempo)" to
                R.string.erro_tts_offline_nao_respondeu,
            "write failed: ENOSPC (No space left on device)" to R.string.erro_amigavel_sem_espaco,
        )
        esperado.forEach { (erro, recurso) -> assertEquals(erro, recurso, motivoDaVozLocal(erro)) }
    }

    @Test
    fun `erro desconhecido fica com a mensagem generica`() {
        listOf(null, "", "Arquivo WAV inválido gerado.").forEach {
            assertEquals(R.string.erro_tts_generico, motivoDaVozLocal(it))
        }
    }
}
