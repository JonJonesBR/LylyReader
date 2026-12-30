package com.jonjonesbr.audiobookgen.service

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Caches de áudio pré-sintetizado da leitura guiada (parágrafos, primeira oração e orações): liberação sob pressão
 * do sistema e a preparação de cache que os testes usam. Saiu do [GuidedPlayerManager], que mantém as funções
 * internal delegando aqui.
 */
internal class CachesDaGuiada(
    private val prefetchParagrafos: PrefetchDeParagrafos,
    private val antecipacao: AntecipacaoDeOracoes,
    private val reproducaoPorOracoes: ReproducaoPorOracoes,
    private val estado: MutableStateFlow<GuidedState>
) {
    private companion object {
        // Mesmo ritmo base do GuidedPlayerManager (100 = normal), usado nos áudios de teste.
        const val RITMO_TESTE = 100
    }

    /**
     * Libera áudios pré-sintetizados em memória sob pressão do sistema, preservando o parágrafo
     * em reprodução ou carregamento e o imediatamente seguinte para não causar corte audível nem
     * mudança de estado.
     */
    fun soltarCacheEmMemoria() {
        val st = estado.value
        val ativo = (st.isPlaying || st.isLoading) && st.index >= 0
        if (!ativo) {
            antecipacao.limpar()
            prefetchParagrafos.limpar()
            reproducaoPorOracoes.limparCache()
            return
        }
        val manterAte = st.index + 1
        prefetchParagrafos.removerOnde { chave, _ -> chave < st.index || chave > manterAte }
        antecipacao.soltarForaDaJanela(st.index)
    }

    fun popularParaTeste(indicesPrefetch: List<Int>, indiceAtivo: Int, tocando: Boolean) {
        prefetchParagrafos.limpar()
        antecipacao.limparParaTeste()
        reproducaoPorOracoes.limparCache()
        indicesPrefetch.forEach { idx ->
            prefetchParagrafos.registrar(idx, PrefetchedAudio("/tmp/p$idx.wav", "voz", RITMO_TESTE, idx))
            antecipacao.registrarPrimeiraOracaoParaTeste(
                idx,
                PrefetchedAudio("/tmp/o1_$idx.wav", "voz", RITMO_TESTE, idx)
            )
        }
        reproducaoPorOracoes.registrarCache(0, PrefetchedAudio("/tmp/oracao0.wav", "voz", RITMO_TESTE, 0))
        estado.value = GuidedState(index = indiceAtivo, isPlaying = tocando, isLoading = false)
    }

    fun indicesParaTeste(): Set<Int> = prefetchParagrafos.indices()

    fun temOracoesParaTeste(): Boolean = reproducaoPorOracoes.temCache()
}
