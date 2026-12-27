package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.duracaoDoArquivoMs
import com.jonjonesbr.audiobookgen.service.PlaybackProgressStore.Previas
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import com.jonjonesbr.audiobookgen.util.idDoMediaStore
import java.io.File
import java.util.UUID

/**
 * A prévia tem nome único e o player já grava a posição dela, inclusive ao apagar o temporário.
 * Associa o arquivo ao UUID do worker (o token da fila é nulo nas conversões avulsas).
 * Mantém só a última prévia pedida e o último resultado com prévia, sem copiar progresso.
 */
internal object PreviaDaConversao {
    private const val MARGEM_MS = 1_000L
    private var ativa: UUID? = null

    @Synchronized
    fun iniciar(id: UUID) {
        ativa = id
    }

    @Synchronized
    fun encerrar(id: UUID) {
        if (ativa == id) ativa = null
    }

    /** A tela confere antes de chamar o Python e novamente quando ele devolve o caminho. */
    @Synchronized
    fun emCurso(id: UUID): Boolean = ativa == id

    @Synchronized
    fun registrar(ctx: Context, id: UUID, caminho: String): Boolean {
        if (ativa != id) return false
        Previas(ctx).registrar(id.toString(), caminho)
        return true
    }

    /** No worker, depois da compressão e antes de publicar a notificação. */
    fun concluir(
        ctx: Context,
        id: UUID,
        arquivo: File,
        copia: String?,
        lerDuracao: (File) -> Long? = ::duracaoDoArquivoMs,
    ) {
        val dados = Previas(ctx)
        val previa = dados.temporarioDe(id.toString())
        val caminho = arquivo.absolutePath
        if (previa == null) {
            if (dados.vinculo()?.arquivo == caminho) dados.desvincular()
            return
        }
        val duracao = runCatching { lerDuracao(arquivo) }.getOrNull() ?: 0L
        synchronized(this) {
            dados.vincular(Previas.Vinculo(previa, caminho, copia, duracao, arquivo.lastModified(), arquivo.length()))
        }
    }

    data class Ponto(val previa: String, val ms: Int)

    fun ponto(ctx: Context, caminho: String): Ponto? =
        Previas(ctx).vinculo()?.let { pontoValido(ctx, caminho, it) }

    private fun pontoValido(ctx: Context, caminho: String, dados: Previas.Vinculo): Ponto? {
        val copia = dados.copia
        // A exportação grava em Downloads e a aba Audiobooks lê a mesma linha pela coleção Audio.
        val naAba = copia?.let(::idDoMediaStore)?.let { "content://media/external/audio/media/$it" }
        val destinos = listOfNotNull(dados.arquivo, copia, naAba)
        if (caminho !in destinos || !mesmoArquivo(dados) || jaIniciado(ctx, destinos)) return null
        val limite = dados.duracao - MARGEM_MS
        return posicao(ctx, dados.previa)?.takeIf { it >= MARGEM_MS && it < limite }?.let { Ponto(dados.previa, it) }
    }

    private fun mesmoArquivo(dados: Previas.Vinculo): Boolean {
        val arquivo = File(dados.arquivo)
        return arquivo.isFile && arquivo.lastModified() == dados.alterado && arquivo.length() == dados.bytes
    }

    private fun jaIniciado(ctx: Context, destinos: List<String>): Boolean =
        PlayerStateHolder.state.value.caminho in destinos ||
            destinos.any { PlaybackProgressStore.load(ctx, it) != null }

    private fun posicao(ctx: Context, previa: String): Int? {
        val player = PlayerStateHolder.state.value
        val salva = PlaybackProgressStore.load(ctx, previa)
        val atual = player.currentPosition.takeIf { player.caminho == previa && player.duration > 0 }
        // Ao terminar, o player zera o mostrador e salva a duração como posição.
        val terminou = atual == 0 && salva != null && salva.positionMs == salva.durationMs
        return if (terminou) salva?.positionMs else atual ?: salva?.positionMs
    }

    /** Revalida ao responder ao diálogo e só consome a oferta da própria prévia. */
    @Synchronized
    fun escolher(ctx: Context, caminho: String, ponto: Ponto, continuar: Boolean): Long? {
        val atual = this.ponto(ctx, caminho)
        if (atual == null || atual.previa != ponto.previa) return null
        Previas(ctx).desvincular()
        return if (continuar) atual.ms.toLong() else null
    }
}
