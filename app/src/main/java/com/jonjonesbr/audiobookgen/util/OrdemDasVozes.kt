package com.jonjonesbr.audiobookgen.util

/** Seções do idioma no seletor, na ordem da tela. [SEM_SECAO] são as do Android, sob o título do idioma. */
enum class SecaoDaVoz { FAVORITAS, SUAS_VOZES, RECOMENDADAS, NO_APARELHO, ONLINE, SEM_SECAO }

data class VozesDaSecao(val secao: SecaoDaVoz, val vozes: List<VoiceOption>)

/** Ordem das vozes dentro de um grupo de idioma no seletor. Não escolhe nem troca a voz. */
object OrdemDasVozes {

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
     * O que a tela mostra no grupo do idioma: seções na ordem de [SecaoDaVoz], sem as vazias. "Prontas antes"
     * vale dentro de cada seção: uma voz offline por baixar continua acima das online.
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
                it.engine == "phonon" -> SecaoDaVoz.RECOMENDADAS
                NetworkStatus.engineRequiresNetwork(it.engine) -> SecaoDaVoz.ONLINE
                else -> SecaoDaVoz.NO_APARELHO
            }
        }
        return SecaoDaVoz.values().mapNotNull { secao -> porSecao[secao]?.let { VozesDaSecao(secao, it) } }
    }

    private fun prontasAntes(vozes: List<VoiceOption>, estaPronta: (VoiceOption) -> Boolean): List<VoiceOption> {
        val (prontas, pendentes) = vozes.partition(estaPronta)
        return prontas + pendentes
    }
}
