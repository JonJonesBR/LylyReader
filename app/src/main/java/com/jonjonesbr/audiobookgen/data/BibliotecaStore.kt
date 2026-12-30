package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.net.Uri
import com.jonjonesbr.audiobookgen.domain.ImportedFileNamePolicy
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import com.jonjonesbr.audiobookgen.domain.idDoConteudo
import com.jonjonesbr.audiobookgen.domain.nomeSeguroNaPasta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Biblioteca persistente de textos: `filesDir/livros/<id>/` com o arquivo do livro, `livro.json` e `capa.jpg`
 * (se houver). O `id` vem do conteúdo (SHA-256), então reimportar o MESMO arquivo devolve o mesmo caminho — e
 * tudo que é indexado pelo caminho (posição, personagens, marcadores…) sobrevive à reimportação.
 *
 * Sem Room (nenhuma migração de schema): um JSON por livro. Toda função de disco roda em [Dispatchers.IO].
 */
/** Id de livro seguro para virar nome de pasta: não vazio e sem separadores de caminho nem `..`. */
internal fun idDeLivroValido(id: String): Boolean =
    id.isNotEmpty() && !id.contains('/') && !id.contains('\\') && !id.contains("..")

/** Resultado verificável de [BibliotecaStore.apagar]. */
sealed class ResultadoExclusao {
    data object Removido : ResultadoExclusao()
    data object Ausente : ResultadoExclusao()
    data object FalhaAntesDeMover : ResultadoExclusao()
    data object LimpezaPendente : ResultadoExclusao()
}

object BibliotecaStore {
    private const val ARQUIVO_JSON = "livro.json"
    private const val ARQUIVO_CAPA = "capa.jpg"
    private const val PREFIXO_REMOVENDO = ".removendo-"
    private const val BUFFER = 64 * 1024
    private const val BYTES_POR_MB = 1024L * 1024L
    private const val LIMITE_MB = 50L
    private const val LIMITE_CACHE_LIVROS = 512
    internal const val LIMITE_BYTES = LIMITE_MB * BYTES_POR_MB
    private val REGEX_REMOVENDO = Regex(
        """^\.removendo-([A-Za-z0-9_-]+)-([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$"""
    )

    private data class EntradaCacheLivro(
        val modificadoEm: Long,
        val tamanho: Long,
        val livro: LivroBiblioteca
    )

    private val trava = Mutex()
    private val cacheLivros = ConcurrentHashMap<String, EntradaCacheLivro>()

    internal var substituirArquivo: (File, File) -> Unit = ::moverAtomicamente
    internal var moverPasta: (File, File) -> Unit = ::moverPastaAtomicamente
    internal var excluirPasta: (File) -> Boolean = { it.deleteRecursively() }
    internal var lerTextoJson: (File) -> String = { it.readText() }

    /** Esvazia o cache em memória de metadados (`livro.json`); seguro chamar sob pressão de memória ou em testes. */
    fun limparCacheEmMemoria() {
        cacheLivros.clear()
    }

    private fun moverAtomicamente(origem: File, destino: File) {
        Files.move(
            origem.toPath(),
            destino.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    private fun moverPastaAtomicamente(origem: File, destino: File) {
        Files.move(
            origem.toPath(),
            destino.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
        )
    }

    fun dir(ctx: Context): File = File(ctx.filesDir, "livros")

    private fun pastaDo(ctx: Context, id: String) = File(dir(ctx), id)

    fun arquivoDo(ctx: Context, livro: LivroBiblioteca): File = File(pastaDo(ctx, livro.id), livro.nomeArquivo)

    fun capaDo(ctx: Context, livro: LivroBiblioteca): File? =
        if (!livro.temCapa) null else File(pastaDo(ctx, livro.id), ARQUIVO_CAPA).takeIf { it.isFile }

    /** Copia o conteúdo de [uri] para a biblioteca (dedupe por conteúdo). Não altera o original. */
    suspend fun importarDeUri(
        ctx: Context,
        uri: Uri,
        nomeOriginal: String,
        origem: OrigemLivro = OrigemLivro.ARQUIVO,
        chaveOrigem: String? = null
    ): LivroBiblioteca = withContext(Dispatchers.IO) {
        val mime = ctx.contentResolver.getType(uri)
        importar(
            ctx, { ctx.contentResolver.openInputStream(uri) }, nomeOriginal, mime,
            origem, chaveOrigem, null, null
        )
    }

    /**
     * Mesmo fluxo a partir de um [File] (usado pela busca de livros). **Não apaga a origem**: quem chama decide.
     * [tituloPreferido]/[autorPreferido] só valem quando o EPUB não traz título/autor.
     */
    suspend fun importarArquivo(
        ctx: Context,
        arquivo: File,
        nomeOriginal: String,
        origem: OrigemLivro,
        chaveOrigem: String?,
        tituloPreferido: String? = null,
        autorPreferido: String? = null
    ): LivroBiblioteca = withContext(Dispatchers.IO) {
        if (arquivo.length() > LIMITE_BYTES) {
            throw IOException("Arquivo acima do limite de $LIMITE_MB MB.")
        }
        importar(
            ctx, { arquivo.inputStream() }, nomeOriginal, null, origem, chaveOrigem, tituloPreferido, autorPreferido
        )
    }

    /**
     * Copia [entrada] para [saida] atualizando [digest], interrompendo antes de gravar além de [limiteBytes].
     * Evita gravar arquivos gigantes no disco antes da validação de leitura.
     */
    internal fun copiarComLimite(
        entrada: InputStream,
        saida: OutputStream,
        digest: MessageDigest,
        limiteBytes: Long = LIMITE_BYTES
    ): Long {
        var bytes = 0L
        DigestInputStream(entrada, digest).use { lendo ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = lendo.read(buffer)
                if (n < 0) break
                bytes += n
                if (bytes > limiteBytes) {
                    val mb = limiteBytes / BYTES_POR_MB
                    throw IOException("Arquivo acima do limite de $mb MB.")
                }
                saida.write(buffer, 0, n)
            }
        }
        return bytes
    }

    private fun temArquivo(ctx: Context, id: String): Boolean {
        val pasta = pastaDo(ctx, id)
        return lerLivro(pasta)?.let { File(pasta, it.nomeArquivo).isFile } == true
    }

    private suspend fun importar(
        ctx: Context,
        abrir: () -> InputStream?,
        nomeOriginal: String,
        mime: String?,
        origem: OrigemLivro,
        chaveOrigem: String?,
        tituloPreferido: String?,
        autorPreferido: String?
    ): LivroBiblioteca = withContext(Dispatchers.IO) {
        val raiz = dir(ctx).apply { mkdirs() }
        val temporario = File(raiz, ".importando-${UUID.randomUUID()}.part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = (abrir() ?: throw IOException("Não foi possível abrir o arquivo.")).use { entrada ->
                temporario.outputStream().use { saida ->
                    copiarComLimite(entrada, saida, digest, LIMITE_BYTES)
                }
            }
            if (bytes == 0L) throw IOException("O arquivo está vazio.")
            val id = idDoConteudo(digest.digest().joinToString("") { "%02x".format(it) })
            val nome = nomeSeguroNaPasta(ImportedFileNamePolicy.safeCacheName(nomeOriginal, "livro", mime))
            val formato = nome.substringAfterLast('.', "").lowercase()
            // Antes da trava: até 10 s de leitura não deve segurar as outras operações da biblioteca. Livro que já
            // está nela não muda, então nem lê (formato vazio).
            val outros = MetadadosDeArquivo.ler(ctx, temporario, if (temArquivo(ctx, id)) "" else formato)

            trava.withLock {
                exigirSemPendenciasDeRemocaoSobTrava(ctx, id)
                val pasta = pastaDo(ctx, id)
                val existente = lerLivro(pasta)
                if (existente == null && File(pasta, ARQUIVO_JSON).isFile) {
                    throw IOException("Metadados do livro estão ilegíveis.")
                }
                existente?.takeIf { File(pasta, it.nomeArquivo).isFile }?.let {
                    BackupLeitura.vincular(ctx, it)
                    return@withLock aplicarOrganizacaoPendenteSobTrava(ctx, pasta, it)
                }

                pasta.deleteRecursively() // resto de importação interrompida sem livro.json
                if (!pasta.mkdirs()) throw IOException("Não foi possível criar a pasta do livro.")
                val destino = File(pasta, nome)
                if (!temporario.renameTo(destino)) {
                    temporario.copyTo(destino, overwrite = true)
                    temporario.delete()
                }
                val meta = if (formato == "epub") MetadadosDeArquivo.doEpub(destino) else outros
                meta.capa?.let { File(pasta, ARQUIVO_CAPA).writeBytes(it) }
                val nomeDeOrigem = nomeOriginal.ifBlank { nome }
                val livro = LivroBiblioteca(
                    id = id,
                    titulo = MetadadosDeArquivo.tituloDoLivro(formato, meta, tituloPreferido, nomeDeOrigem),
                    autor = MetadadosDeArquivo.autorDoLivro(formato, meta, autorPreferido),
                    origem = origem,
                    chaveOrigem = chaveOrigem,
                    formato = formato,
                    nomeArquivo = nome,
                    tamanhoBytes = destino.length(),
                    adicionadoEm = System.currentTimeMillis(),
                    abertoEm = null,
                    temCapa = meta.capa != null
                )
                val livroFinal = gravarComOrganizacaoPendenteSobTrava(ctx, pasta, livro)
                BackupLeitura.vincular(ctx, livroFinal)
                AppPrefs(ctx).registrarEvento(com.jonjonesbr.audiobookgen.domain.EventoAprendizado.LIVRO_IMPORTADO.id)
                livroFinal
            }
        } finally {
            temporario.delete()
        }
    }

    private fun lerLivro(pasta: File): LivroBiblioteca? {
        val json = File(pasta, ARQUIVO_JSON)
        val chave = json.path
        return if (!json.isFile) {
            cacheLivros.remove(chave)
            null
        } else {
            val modificado = json.lastModified()
            val tamanho = json.length()
            val emCache = cacheLivros[chave]
            if (emCache != null && emCache.modificadoEm == modificado && emCache.tamanho == tamanho) {
                emCache.livro
            } else {
                runCatching { LivroBiblioteca.fromJson(lerTextoJson(json)) }.getOrNull()?.also { livro ->
                    if (cacheLivros.size >= LIMITE_CACHE_LIVROS) cacheLivros.clear()
                    cacheLivros[chave] = EntradaCacheLivro(modificado, tamanho, livro)
                }
            }
        }
    }

    /** Grava por temporário exclusivo + troca atômica; em falha preserva o arquivo anterior e propaga IOException. */
    private fun gravarLivro(pasta: File, livro: LivroBiblioteca) {
        val alvo = File(pasta, ARQUIVO_JSON)
        val tmp = File(pasta, "$ARQUIVO_JSON.${UUID.randomUUID()}.tmp")
        val bytes = livro.toJson().toByteArray(Charsets.UTF_8)
        try {
            tmp.outputStream().use { it.write(bytes) }
            substituirArquivo(tmp, alvo)
            cacheLivros.remove(alvo.path)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** Livros válidos (pasta com `livro.json` legível e o arquivo do livro presente). */
    suspend fun listar(ctx: Context): List<LivroBiblioteca> = withContext(Dispatchers.IO) {
        if (temRemocoesPendentes(ctx)) recuperarRemocoesPendentes(ctx)
        listarSincrono(ctx)
    }

    /** O livro com este id (mesma validação de [listar]), ou null se não existe ou está inválido. Lê só a pasta dele. */
    suspend fun porId(ctx: Context, id: String): LivroBiblioteca? = withContext(Dispatchers.IO) {
        if (!idDeLivroValido(id)) return@withContext null
        val pasta = pastaDo(ctx, id)
        lerLivro(pasta)?.takeIf { it.id == pasta.name && File(pasta, it.nomeArquivo).isFile }
    }

    internal fun listarSincrono(ctx: Context): List<LivroBiblioteca> =
        dir(ctx).listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty().mapNotNull { pasta ->
            lerLivro(pasta)?.takeIf { it.id == pasta.name && File(pasta, it.nomeArquivo).isFile }
        }

    /** Título (da biblioteca) do livro dono deste caminho, ou null se o caminho não é de um livro da biblioteca. Leitura rápida de um arquivo pequeno. */
    fun tituloPorCaminho(ctx: Context, caminho: String): String? = porCaminhoSincrono(ctx, caminho)?.titulo

    /**
     * Autor (da biblioteca) do livro dono deste caminho, ou null se não houver.
     * Leitura rápida de um arquivo pequeno.
     */
    fun autorPorCaminho(ctx: Context, caminho: String): String? = porCaminhoSincrono(ctx, caminho)?.autor

    /** O livro dono deste caminho (`.../livros/<id>/<arquivo>`), ou null se o caminho não é da biblioteca. */
    suspend fun porCaminho(ctx: Context, caminho: String): LivroBiblioteca? = withContext(Dispatchers.IO) {
        porCaminhoSincrono(ctx, caminho)
    }

    private fun porCaminhoSincrono(ctx: Context, caminho: String): LivroBiblioteca? {
        val pasta = File(caminho).parentFile ?: return null
        val raiz = dir(ctx)
        if (pasta.parentFile?.canonicalPath != raiz.canonicalPath) return null
        return lerLivro(pasta)?.takeIf { it.id == pasta.name }
    }

    suspend fun porChaveOrigem(ctx: Context, chave: String): LivroBiblioteca? = withContext(Dispatchers.IO) {
        listarSincrono(ctx).firstOrNull { it.chaveOrigem == chave }
    }

    /**
     * Aplica a organização do backup sob a mesma trava de [organizar] e [marcarAberto], sem chamar [organizar].
     * Salva pendências para livros ausentes e só altera livros presentes sem organização quando confirmado.
     */
    internal suspend fun importarOrganizacao(
        ctx: Context,
        texto: String,
        confirmadoSemOrganizacao: Boolean
    ): Int = withContext(Dispatchers.IO) {
        trava.withLock {
            val plano = BackupOrganizacao.planejarImportacao(ctx, texto, confirmadoSemOrganizacao)
            val pendentes = BackupOrganizacao.gravarPendentes(ctx, plano.pendentes)
            var aplicados = 0
            for (org in plano.aplicarNosLivros) {
                val pasta = pastaDo(ctx, org.id)
                val atual = lerLivro(pasta)?.takeIf { it.id == pasta.name && File(pasta, it.nomeArquivo).isFile }
                    ?: continue
                val atualizado = BackupOrganizacao.aplicarSeConservador(atual, org, confirmadoSemOrganizacao = true)
                if (atualizado != atual) {
                    gravarLivro(pasta, atualizado)
                    aplicados++
                }
            }
            pendentes + aplicados
        }
    }

    private fun gravarComOrganizacaoPendenteSobTrava(
        ctx: Context,
        pasta: File,
        livro: LivroBiblioteca
    ): LivroBiblioteca {
        val pendente = BackupOrganizacao.pendente(ctx, livro.id)
        val livroFinal = if (pendente != null) {
            BackupOrganizacao.aplicarSeConservador(livro, pendente, confirmadoSemOrganizacao = true)
        } else {
            livro
        }
        gravarLivro(pasta, livroFinal)
        if (pendente != null) BackupOrganizacao.removerPendente(ctx, livro.id)
        return livroFinal
    }

    private fun aplicarOrganizacaoPendenteSobTrava(
        ctx: Context,
        pasta: File,
        livro: LivroBiblioteca
    ): LivroBiblioteca {
        val pendente = BackupOrganizacao.pendente(ctx, livro.id) ?: return livro
        val atualizado = BackupOrganizacao.aplicarSeConservador(livro, pendente, confirmadoSemOrganizacao = true)
        if (atualizado != livro) gravarLivro(pasta, atualizado)
        BackupOrganizacao.removerPendente(ctx, livro.id)
        return atualizado
    }

    /** Relê os metadados sob a trava para preservar uma abertura simultânea. */
    suspend fun organizar(ctx: Context, id: String, alterar: (LivroBiblioteca) -> LivroBiblioteca) =
        withContext(Dispatchers.IO) {
            trava.withLock {
                val atual = porId(ctx, id) ?: return@withLock
                val novo = alterar(atual)
                gravarLivro(pastaDo(ctx, id), atual.copy(favorito = novo.favorito, colecao = novo.colecao))
            }
        }

    /** Atualiza `abertoEm`; ignora caminhos fora da biblioteca. */
    suspend fun marcarAberto(ctx: Context, caminho: String) = withContext(Dispatchers.IO) {
        trava.withLock {
            val livro = porCaminhoSincrono(ctx, caminho) ?: return@withLock
            gravarLivro(pastaDo(ctx, livro.id), livro.copy(abertoEm = System.currentTimeMillis()))
        }
    }

    /**
     * Apaga a pasta do livro separando remoção lógica (move atômico para nome oculto) da limpeza física.
     * **Não apaga o MP3** vinculado, progresso de áudio nem histórico de concluídos.
     * Também limpa o que é indexado pelo caminho do texto — ver [DadosDoLivro].
     */
    suspend fun apagar(ctx: Context, livro: LivroBiblioteca): ResultadoExclusao = withContext(Dispatchers.IO) {
        trava.withLock {
            if (!idDeLivroValido(livro.id)) return@withLock ResultadoExclusao.FalhaAntesDeMover
            val destino = moverParaRemocaoSobTrava(ctx, livro.id)
                ?: return@withLock if (pastaDo(ctx, livro.id).exists()) {
                    ResultadoExclusao.FalhaAntesDeMover
                } else {
                    ResultadoExclusao.Ausente
                }
            val (caminhoOriginal, pastaRemovida) = destino
            withContext(NonCancellable) {
                DadosDoLivro.remover(ctx, caminhoOriginal)
                BackupOrganizacao.removerPendente(ctx, livro.id)
                if (excluirPastaComSeguranca(pastaRemovida)) {
                    ResultadoExclusao.Removido
                } else {
                    ResultadoExclusao.LimpezaPendente
                }
            }
        }
    }

    /**
     * Conclui limpezas pendentes deixadas por encerramento abrupto após o move atômico.
     * Retorna `true` se não restou nenhuma pasta pendente válida/ambígua.
     */
    suspend fun recuperarRemocoesPendentes(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        trava.withLock { limparRemocoesPendentesSobTrava(ctx, idFiltro = null) }
    }

    private fun moverParaRemocaoSobTrava(ctx: Context, id: String): Pair<String, File>? {
        val raiz = dir(ctx)
        val pasta = pastaDo(ctx, id)
        val pastaValida = idDeLivroValido(id) &&
            pasta.parentFile?.canonicalPath == raiz.canonicalPath &&
            pasta.isDirectory
        val atual = if (pastaValida) lerLivro(pasta)?.takeIf { it.id == id } else null
        return if (atual == null) {
            null
        } else {
            val destino = File(raiz, "$PREFIXO_REMOVENDO${atual.id}-${UUID.randomUUID()}")
            val movida = try {
                moverPasta(pasta, destino)
                cacheLivros.remove(File(pasta, ARQUIVO_JSON).path)
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            if (movida) File(pasta, atual.nomeArquivo).absolutePath to destino else null
        }
    }

    private fun temRemocoesPendentes(ctx: Context): Boolean =
        dir(ctx).listFiles { f -> f.isDirectory && f.name.startsWith(PREFIXO_REMOVENDO) }.orEmpty().isNotEmpty()

    private fun exigirSemPendenciasDeRemocaoSobTrava(ctx: Context, id: String) {
        if (!limparRemocoesPendentesSobTrava(ctx, id)) {
            throw IOException("Limpeza pendente do livro ainda não concluída.")
        }
    }

    private fun limparRemocoesPendentesSobTrava(ctx: Context, idFiltro: String?): Boolean {
        val raiz = dir(ctx)
        val pendentes = raiz.listFiles { f ->
            f.isDirectory && f.parentFile?.canonicalPath == raiz.canonicalPath && f.name.startsWith(PREFIXO_REMOVENDO)
        }.orEmpty()
        var tudoLimpo = true
        for (pasta in pendentes) {
            val id = extrairIdDePastaRemovendo(pasta.name)
            val relevante = id != null && (idFiltro == null || id == idFiltro)
            if (relevante && !concluirRemocaoPendenteSobTrava(ctx, id!!, pasta)) tudoLimpo = false
        }
        return tudoLimpo
    }

    private fun concluirRemocaoPendenteSobTrava(ctx: Context, id: String, pastaRemovida: File): Boolean {
        val meta = lerLivro(pastaRemovida)?.takeIf { it.id == id } ?: return false
        val pastaAtual = pastaDo(ctx, id)
        val jaExisteValida = lerLivro(pastaAtual)
            ?.takeIf { it.id == id && File(pastaAtual, it.nomeArquivo).isFile } != null
        if (!jaExisteValida) {
            DadosDoLivro.remover(ctx, File(pastaAtual, meta.nomeArquivo).absolutePath)
            BackupOrganizacao.removerPendente(ctx, id)
        }
        return excluirPastaComSeguranca(pastaRemovida)
    }

    private fun extrairIdDePastaRemovendo(nome: String): String? {
        val id = REGEX_REMOVENDO.matchEntire(nome)?.groupValues?.get(1) ?: return null
        return id.takeIf { idDeLivroValido(it) }
    }

    private fun excluirPastaComSeguranca(pasta: File): Boolean = try {
        excluirPasta(pasta) && !pasta.exists()
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }

    /** Fração lida (posição de rolagem ÷ total de parágrafos gravados pelo leitor); null se o leitor ainda não gravou o total. */
    fun progressoDe(ctx: Context, livro: LivroBiblioteca): Float? = progressoDe(ctx, livro, AppPrefs(ctx))

    /** Sobrecarga que reaproveita [prefs] já criado ao iterar toda a biblioteca. */
    fun progressoDe(ctx: Context, livro: LivroBiblioteca, prefs: AppPrefs): Float? {
        val caminho = arquivoDo(ctx, livro).absolutePath
        val total = prefs.totalParagrafosLeitura(caminho)
        val resultado = if (total <= 0) {
            null
        } else {
            val posicao = prefs.posicaoLeitura(caminho, 0)
            // No último parágrafo o livro está lido: (total - 1) ÷ total nunca chegava a 100%.
            if (total > 1 && posicao >= total - 1) 1f else (posicao.toFloat() / total).coerceIn(0f, 1f)
        }
        return resultado
    }

    /** O livro já tem audiobook gerado (e o arquivo ainda existe)? */
    fun temAudio(ctx: Context, livro: LivroBiblioteca): Boolean {
        val mp3 = LinkedBookStore.mp3Vinculado(ctx, arquivoDo(ctx, livro).absolutePath) ?: return false
        return mp3.startsWith("content:") || File(mp3).exists()
    }

    fun espacoUsado(ctx: Context): Long =
        dir(ctx).takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
}
