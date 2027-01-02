package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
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
    fun `celular sem suporte ao ZONOS3 nao vira falta de memoria nos tres idiomas`() {
        listOf(
            "O ZONOS3-Mini precisa de um celular mais potente (processador ARMv8.2 e 6 GB de memória).",
            "ZONOS3-Mini needs a more powerful phone (ARMv8.2 processor and 6 GB of memory).",
            "ZONOS3-Mini necesita un móvil más potente (procesador ARMv8.2 y 6 GB de memoria).",
        ).forEach {
            assertEquals(it, R.string.zonos_incompativel, motivoDaVozLocal(it))
            assertEquals(it, R.string.zonos_incompativel, TtsErrorMapper.toUserMessageRes(it))
        }
    }

    @Test
    fun `erro desconhecido fica com a mensagem generica`() {
        listOf(null, "", "Arquivo WAV inválido gerado.").forEach {
            assertEquals(R.string.erro_tts_generico, motivoDaVozLocal(it))
        }
    }

    @Test
    fun `erros localizados em ingles e espanhol tambem mapeiam para o motivo certo`() {
        val esperado = mapOf(
            "Download Phonon voices in Downloads." to R.string.erro_tts_offline_nao_baixada,
            "Descarga las voces Phonon en Descargas." to R.string.erro_tts_offline_nao_baixada,
            "Download the Pocket pt package in Offline Voices." to R.string.erro_tts_offline_nao_baixada,
            "Descarga el paquete Pocket pt en Voces sin conexión." to R.string.erro_tts_offline_nao_baixada,
            "Prepare voice cloning for this language in Settings → Cloned voices." to R.string.clone_prep_needed,
            "Prepara la clonación de este idioma en Ajustes → Voces clonadas." to R.string.clone_prep_needed,
            "Cloned voice not found on this device." to R.string.erro_tts_voz_nao_disponivel,
            "La voz clonada no se encontró en el dispositivo." to R.string.erro_tts_voz_nao_disponivel,
            "Unrecognized Phonon voice: x" to R.string.erro_tts_voz_nao_disponivel,
            "Voz Phonon no reconocida: x" to R.string.erro_tts_voz_nao_disponivel,
        )
        esperado.forEach { (erro, recurso) -> assertEquals(erro, recurso, motivoDaVozLocal(erro)) }
    }
}
