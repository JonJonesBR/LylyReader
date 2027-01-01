package com.jonjonesbr.audiobookgen.util

/** Seções do idioma no seletor, na ordem da tela. [SEM_SECAO] são as do Android, sob o título do idioma. */
enum class SecaoDaVoz {
    FAVORITAS,
    SUAS_VOZES,
    RECOMENDADAS,
    NO_APARELHO,
    MAIS_MOTORES,
    ONLINE,
    SEM_SECAO
}

/** Perfil curado de destaque na seção [SecaoDaVoz.RECOMENDADAS]. */
enum class PerfilRecomendacao { EQUILIBRADO, EXPRESSIVO_PT_BR, ULTRALEVE, PREMIUM }

data class VozesDaSecao(val secao: SecaoDaVoz, val vozes: List<VoiceOption>)

/** Ordem das vozes dentro de um grupo de idioma no seletor. Não escolhe nem troca a voz. */
object OrdemDasVozes {

    private val IDS_EQUILIBRADO = setOf(
        "phonon-ptbr-manuela-lu",
        "phonon-ptbr-davi",
        "phonon-pt-manuela-lu",
        "phonon-pt-davi",
        "phonon-en-zoey",
        "phonon-en-easton",
        "phonon-es-noa",
        "phonon-es-marcos",
        // Pokka Mini: uma feminina e uma masculina em cada idioma (equilíbrio entre naturalidade e velocidade).
        "pokka-mini-pt-alice",
        "pokka-mini-pt-bento",
        "pokka-mini-en-audrey",
        "pokka-mini-en-calvin",
        "pokka-mini-es-paloma",
        "pokka-mini-es-matias"
    )
    private val IDS_EXPRESSIVO_PT_BR = setOf("moss-ptbr-iasmin")
    private val IDS_ULTRALEVE = setOf(
        "kokoro-pf-dora",
        "kokoro-pm-alex",
        "kokoro-en-af-heart",
        "kokoro-en-am-puck",
        "kokoro-em-alex"
    )
    // Vozes do ZONOS3-Mini mais naturais (pacote de ~1,1 GB): ficam depois das outras recomendadas.
    private val IDS_PREMIUM = setOf(
        "zonos3-pt-leonor",
        "zonos3-pt-thiago",
        "zonos3-en-savannah",
        "zonos3-en-wyatt",
        "zonos3-es-ximena",
        "zonos3-es-rodrigo"
    )

    /** Perfil recomendado para destacar os principais motores offline sem sobrecarregar a primeira escolha. */
    fun perfilRecomendado(voz: VoiceOption): PerfilRecomendacao? = when (voz.id) {
        in IDS_EQUILIBRADO -> PerfilRecomendacao.EQUILIBRADO
        in IDS_EXPRESSIVO_PT_BR -> PerfilRecomendacao.EXPRESSIVO_PT_BR
        in IDS_ULTRALEVE -> PerfilRecomendacao.ULTRALEVE
        in IDS_PREMIUM -> PerfilRecomendacao.PREMIUM
        else -> null
    }

    /**
     * Favoritas prontas, demais favoritas, prontas e restantes. A ordem é estável: empates mantêm a ordem
     * recebida. Id favorito sem voz na lista não gera item.
     */
    fun ordenar(
        vozes: List<VoiceOption>, favoritas: Set<String>, estaPronta: (VoiceOption) -> Boolean
    ): List<VoiceOption> {
        val (marcadas, outras) = vozes.partition { it.id in favoritas }
        return prontasAntes(marcadas, estaPronta) + prontasAntes(outras, estaPronta)
    }

    /** Pode ser usada já: sem download pendente no sistema nem pacote do app por baixar. */
    fun estaPronta(voz: VoiceOption, modeloPronto: (VoiceOption) -> Boolean): Boolean =
        !voz.precisaBaixarNoSistema && (NetworkStatus.engineRequiresNetwork(voz.engine) || modeloPronto(voz))

    /**
     * O que a tela mostra no grupo do idioma: seções na ordem de [SecaoDaVoz], sem as vazias.
     * Vozes offline já baixadas ficam em [SecaoDaVoz.NO_APARELHO]; motores offline secundários ainda
     * não baixados vão recolhidos em [SecaoDaVoz.MAIS_MOTORES], acima das online.
     */
    fun emSecoes(
        vozes: List<VoiceOption>,
        favoritas: Set<String>,
        ehPropria: (VoiceOption) -> Boolean,
        modeloPronto: (VoiceOption) -> Boolean
    ): List<VozesDaSecao> {
        val porSecao = ordenar(vozes, favoritas) { estaPronta(it, modeloPronto) }.groupBy {
            when {
                it.id in favoritas -> SecaoDaVoz.FAVORITAS
                it.engine == "android" -> SecaoDaVoz.SEM_SECAO
                ehPropria(it) -> SecaoDaVoz.SUAS_VOZES
                perfilRecomendado(it) != null -> SecaoDaVoz.RECOMENDADAS
                NetworkStatus.engineRequiresNetwork(it.engine) -> SecaoDaVoz.ONLINE
                modeloPronto(it) -> SecaoDaVoz.NO_APARELHO
                else -> SecaoDaVoz.MAIS_MOTORES
            }
        }
        return SecaoDaVoz.values().mapNotNull { secao ->
            porSecao[secao]?.let { vozes ->
                // Premium vai depois das outras recomendadas; sortedBy é estável, então a ordem de dentro não muda.
                val ordenadas = if (secao == SecaoDaVoz.RECOMENDADAS) {
                    vozes.sortedBy { perfilRecomendado(it) == PerfilRecomendacao.PREMIUM }
                } else {
                    vozes
                }
                VozesDaSecao(secao, ordenadas)
            }
        }
    }

    private fun prontasAntes(vozes: List<VoiceOption>, estaPronta: (VoiceOption) -> Boolean): List<VoiceOption> {
        val (prontas, pendentes) = vozes.partition(estaPronta)
        return prontas + pendentes
    }
}
