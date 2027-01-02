package com.jonjonesbr.audiobookgen.tts

import java.io.File

/** Contrato mínimo de um modelo Pokka nativo carregado em RAM. */
internal interface PokkaModelo : AutoCloseable {
    fun sintetizarParaWav(
        texto: String,
        idioma: String,
        variedade: String?,
        voz: FloatArray,
        destino: File,
    ): Boolean
}

/**
 * Mantém um único modelo Pokka carregado em RAM por vez: ao trocar de pacote
 * (`mini-v1` ↔ `421m-v1`), fecha o anterior antes de abrir o novo.
 */
internal class GerenciadorModeloPokka(
    private val abrir: (String) -> PokkaModelo,
) {
    private var modelo: PokkaModelo? = null
    private var pacoteAtual: String? = null

    val temModeloCarregado: Boolean get() = modelo != null

    fun obter(pacoteId: String, pastaDoPacote: () -> String): PokkaModelo {
        val atual = modelo
        if (atual != null && pacoteAtual == pacoteId) return atual
        liberar()
        return abrir(pastaDoPacote()).also {
            modelo = it
            pacoteAtual = pacoteId
        }
    }

    fun liberar() {
        runCatching { modelo?.close() }
        modelo = null
        pacoteAtual = null
    }
}

/** Contrato mínimo de um modelo Phonon nativo carregado em RAM. */
internal interface PhononModelo : AutoCloseable {
    fun setVoice(name: String)
    fun setLanguage(lang: String)
    fun setSeed(seed: Long)
    fun sintetizar(text: String, onAudio: (FloatArray, Int) -> Boolean)
}

/**
 * Mantém um único modelo Phonon carregado em RAM por vez (`40m` ↔ `40m-pt`), fechando o
 * anterior antes de abrir o novo, e evitando reconfigurar idioma/voz quando não mudam.
 */
internal class GerenciadorModeloPhonon(
    private val abrir: (pasta: String, idiomaInicial: String) -> PhononModelo,
) {
    private var modelo: PhononModelo? = null
    private var pacoteAtual: String? = null
    private var idiomaAtual: String? = null
    private var vozAtual: String? = null

    val temModeloCarregado: Boolean get() = modelo != null

    fun preparar(spec: PhononVozes.Spec, pastaDoPacote: (String) -> String): PhononModelo {
        val motorAtivo = garantirModelo(spec.pacoteId, pastaDoPacote)
        if (idiomaAtual != spec.idioma) {
            motorAtivo.setLanguage(spec.idioma)
            idiomaAtual = spec.idioma
            // Trocar o idioma pode mexer na voz: ela é reaplicada abaixo.
            vozAtual = null
        }
        if (vozAtual != spec.hashId) {
            motorAtivo.setVoice(spec.hashId)
            vozAtual = spec.hashId
        }
        return motorAtivo
    }

    fun liberar() {
        runCatching { modelo?.close() }
        modelo = null
        pacoteAtual = null
        idiomaAtual = null
        vozAtual = null
    }

    private fun garantirModelo(pacoteId: String, pastaDoPacote: (String) -> String): PhononModelo {
        val atual = modelo
        if (atual != null && pacoteAtual == pacoteId) return atual
        liberar()
        val novo = abrir(pastaDoPacote(pacoteId), IDIOMA_INICIAL)
        // Semente fixa: a mesma frase sai igual de uma síntese para outra. Vale até ser trocada.
        novo.setSeed(SEMENTE)
        modelo = novo
        pacoteAtual = pacoteId
        idiomaAtual = IDIOMA_INICIAL
        vozAtual = null
        return novo
    }

    private companion object {
        const val IDIOMA_INICIAL = "pt"
        const val SEMENTE = 0L
    }
}
