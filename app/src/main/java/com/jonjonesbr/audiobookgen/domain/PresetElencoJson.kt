package com.jonjonesbr.audiobookgen.domain

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** Entrada individual de um preset leve de elenco em JSON. */
data class EntradaPresetElenco(
    val id: String? = null,
    val nome: String,
    val voz: String? = null,
    val perfil: PerfilVozPersonagem? = null
)

/** Resultado da aplicação de um preset JSON sobre o elenco detectado do livro. */
data class ResultadoImportacaoPreset(
    val speakersAtualizados: List<DetectedSpeaker>,
    val aplicados: Int,
    val vozesIgnoradas: List<String>,
    val naoEncontrados: Int
)

/**
 * Serialização e importação de presets leves de elenco de personagens em JSON
 * (apenas referências de voz e ajustes de tom/agudos/velocidade — sem pesos de modelo).
 */
object PresetElencoJson {
    const val VERSAO_ATUAL = 1
    const val TIPO_ESQUEMA = "lylyreader_elenco"
    private const val INDENTACAO = 2
    private val MARCAS_DIACRITICAS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val ESPACOS_MULTIPLOS = Regex("\\s+")

    fun temConfiguracaoExportavel(speakers: List<DetectedSpeaker>): Boolean =
        speakers.any { !it.voiceId.isNullOrBlank() || it.voiceProfile?.ativo == true }

    fun exportar(speakers: List<DetectedSpeaker>): String {
        val lista = JSONArray()
        for (speaker in speakers) {
            val voz = speaker.voiceId?.takeIf { it.isNotBlank() }
            val perfil = speaker.voiceProfile?.normalizado()?.takeIf { it.ativo }
            if (voz == null && perfil == null) continue
            lista.put(
                JSONObject().apply {
                    put("id", speaker.id)
                    put("nome", speaker.name)
                    if (voz != null) put("voz", voz)
                    if (perfil != null) {
                        put("tom_meios_tons", perfil.tomMeiosTons)
                        put("agudos_db", perfil.agudosDb)
                        put("velocidade_pct", perfil.velocidadePct)
                    }
                }
            )
        }
        return JSONObject().apply {
            put("versao", VERSAO_ATUAL)
            put("tipo", TIPO_ESQUEMA)
            put("personagens", lista)
        }.toString(INDENTACAO)
    }

    fun ler(json: String): Result<List<EntradaPresetElenco>> = runCatching {
        val raiz = JSONObject(json)
        val tipo = raiz.optString("tipo", "").trim()
        require(tipo == TIPO_ESQUEMA) { "Tipo de preset inválido: $tipo" }
        val versao = raiz.optInt("versao", -1)
        require(versao == VERSAO_ATUAL) { "Versão de preset não suportada: $versao" }
        val array = raiz.optJSONArray("personagens")
            ?: throw IllegalArgumentException("Campo 'personagens' ausente ou inválido")
        List(array.length()) { indice -> lerEntrada(array.getJSONObject(indice)) }
    }

    fun aplicar(
        entradas: List<EntradaPresetElenco>,
        speakersAtuais: List<DetectedSpeaker>,
        vozDisponivel: (String) -> Boolean
    ): ResultadoImportacaoPreset {
        val mutaveis = speakersAtuais.toMutableList()
        val indicePorNome = mutaveis.withIndex().associate { normalizarChave(it.value.name) to it.index }
        val indicePorId = mutaveis.withIndex().associate { normalizarChave(it.value.id) to it.index }
        val atualizados = mutableSetOf<Int>()
        val ignoradas = linkedSetOf<String>()
        var aplicados = 0
        var naoEncontrados = 0

        for (entrada in entradas) {
            val idx = encontrarIndice(entrada, indicePorNome, indicePorId)
            if (idx == null) {
                naoEncontrados++
            } else if (idx !in atualizados) {
                val aplicado = aplicarEntrada(mutaveis[idx], entrada, vozDisponivel, ignoradas)
                if (aplicado != null) {
                    mutaveis[idx] = aplicado
                    atualizados += idx
                    aplicados++
                }
            }
        }
        return ResultadoImportacaoPreset(mutaveis, aplicados, ignoradas.toList(), naoEncontrados)
    }

    private fun aplicarEntrada(
        atual: DetectedSpeaker,
        entrada: EntradaPresetElenco,
        vozDisponivel: (String) -> Boolean,
        ignoradas: MutableSet<String>
    ): DetectedSpeaker? {
        val vozSolicitada = entrada.voz?.takeIf { it.isNotBlank() }
        val vozOk = vozSolicitada != null && vozDisponivel(vozSolicitada)
        if (vozSolicitada != null && !vozOk) ignoradas += vozSolicitada
        val vozAplicada = if (vozOk) vozSolicitada else atual.voiceId
        val perfilSolicitado = entrada.perfil?.normalizado()?.takeIf { it.ativo }
        val perfilAplicado = perfilSolicitado ?: atual.voiceProfile
        val teveAplicacao = vozOk || perfilSolicitado != null
        return if (teveAplicacao) atual.copy(voiceId = vozAplicada, voiceProfile = perfilAplicado) else null
    }

    fun importar(
        json: String,
        speakersAtuais: List<DetectedSpeaker>,
        vozDisponivel: (String) -> Boolean
    ): Result<ResultadoImportacaoPreset> = ler(json).map { aplicar(it, speakersAtuais, vozDisponivel) }

    fun alteracoesAplicadas(
        antes: List<DetectedSpeaker>,
        depois: List<DetectedSpeaker>
    ): Map<String, VozEPerfilSugerido?> {
        val antesPorId = antes.associateBy { it.id }
        val mapa = linkedMapOf<String, VozEPerfilSugerido?>()
        for (speaker in depois) {
            val anterior = antesPorId[speaker.id] ?: continue
            if (speaker.voiceId != anterior.voiceId || speaker.voiceProfile != anterior.voiceProfile) {
                val voz = speaker.voiceId.orEmpty()
                mapa[speaker.id] = if (voz.isBlank() && speaker.voiceProfile?.ativo != true) {
                    null
                } else {
                    VozEPerfilSugerido(voz, speaker.voiceProfile)
                }
            }
        }
        return mapa
    }

    private fun lerEntrada(obj: JSONObject): EntradaPresetElenco {
        val nome = obj.optString("nome", "").trim()
        val id = obj.optString("id", "").trim().takeIf { it.isNotEmpty() }
        require(nome.isNotEmpty() || id != null) { "Personagem sem nome ou id no preset" }
        val voz = obj.optString("voz", "").trim().takeIf { it.isNotEmpty() }
        val perfil = PerfilVozPersonagem(
            tomMeiosTons = obj.optInt("tom_meios_tons", 0),
            agudosDb = obj.optInt("agudos_db", 0),
            velocidadePct = obj.optInt("velocidade_pct", 0)
        ).normalizado().takeIf { it.ativo }
        return EntradaPresetElenco(id = id, nome = nome.ifEmpty { id.orEmpty() }, voz = voz, perfil = perfil)
    }

    private fun encontrarIndice(
        entrada: EntradaPresetElenco,
        porNome: Map<String, Int>,
        porId: Map<String, Int>
    ): Int? {
        val chaveNome = normalizarChave(entrada.nome)
        val chaveId = entrada.id?.let(::normalizarChave)
        return porNome[chaveNome] ?: chaveId?.let { porId[it] } ?: porId[chaveNome]
    }

    internal fun normalizarChave(texto: String): String {
        val semAcento = Normalizer.normalize(texto.trim(), Normalizer.Form.NFD)
            .replace(MARCAS_DIACRITICAS, "")
        return ESPACOS_MULTIPLOS.replace(semAcento, " ").lowercase(Locale.ROOT)
    }
}
