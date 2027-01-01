package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.domain.EstadoDownload
import com.jonjonesbr.audiobookgen.domain.PoliticaDownloadSilencioso
import com.jonjonesbr.audiobookgen.domain.proximosDaFila
import com.jonjonesbr.audiobookgen.util.ProgressoDownload
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class GrupoDownload { LIVROS, MOTORES, CODIFICADORES, IMPORTADAS }

/** Um pacote que a Central de downloads sabe baixar, mostrar e apagar. */
data class ItemBaixavel(
    val id: String,
    val nome: String,
    val grupo: GrupoDownload,
    val tamanhoMb: Int,
    val isPronto: (Context) -> Boolean,
    val ocupadoBytes: (Context) -> Long,
    /** Null = não se baixa (voz importada pelo usuário): só aparece para apagar. */
    val download: (suspend (Context, ProgressoDownload) -> Unit)?,
    val apagar: (Context) -> Unit,
    /** Códigos de idioma das vozes do pacote ([com.jonjonesbr.audiobookgen.domain.IdiomaDownload]); vazio = sem idioma conhecido. */
    val idiomas: Set<String> = emptySet(),
    /** Motivo (string res) pelo qual baixar não resolve agora; null = pode baixar. Ver `PacoteVozes.bloqueio`. */
    val bloqueio: (Context) -> Int? = { null },
    /** Chave de origem na biblioteca, usada para verificar prontidão de livros em lote. */
    val chaveOrigem: String? = null
)

data class AndamentoDownload(
    val estado: EstadoDownload = EstadoDownload.NAO_BAIXADO,
    val bytes: Long = 0L,
    val total: Long = 0L,
    /** Bytes em disco quando o pacote está pronto. */
    val ocupadoBytes: Long = 0L,
    val erro: String? = null,
    /** Exceção que gerou [erro], para quem espera o download mostrar o motivo certo. */
    val causa: Throwable? = null,
    /** Não pronto e baixar não resolve: string res com o que falta (a tela mostra no lugar do botão Baixar). */
    val bloqueio: Int? = null
) {
    val fracao: Float get() = if (total <= 0L) 0f else (bytes.toFloat() / total).coerceIn(0f, 1f)
}

/**
 * Fila central de downloads dos pacotes de voz (Supertonic, Kokoro, Piper, MMS, Pocket, codificadores),
 * acima dos `*ModelManager`. Vive no processo (não na tela): fechar a Central não interrompe nada; o
 * [DownloadService] mantém o processo vivo e mostra a notificação agregada.
 *
 * **Pausar** cancela a corrotina e mantém o `.part` (todos os gerenciadores retomam por Range);
 * **Cancelar** pausa e apaga o parcial. Máximo de downloads simultâneos em [AppPrefs.downloadsSimultaneos].
 */
object DownloadCentral {
    private const val TAG = "DownloadCentral"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val fila = ArrayList<String>()
    private val jobs = HashMap<String, Job>()
    /** Ids baixados sozinho pelo app (download silencioso) e ainda ativos. Pedido da pessoa tira a marca. */
    private val automaticos = HashSet<String>()
    /** Vigia de rede: registrado só enquanto há automático ativo (ver [ajustarVigiaDeRede]). */
    private var vigiaDeRede: ConnectivityManager.NetworkCallback? = null

    private val _andamento = MutableStateFlow<Map<String, AndamentoDownload>>(emptyMap())
    val andamento: StateFlow<Map<String, AndamentoDownload>> = _andamento

    /** Livros em download (itens que só existem enquanto baixam; somem da lista pouco depois de entrar na biblioteca). */
    internal val livrosEmDownload = LinkedHashMap<String, ItemBaixavel>()
    private const val PAUSA_ANTES_DE_SUMIR_MS = 4_000L

    internal var listarChavesBiblioteca: suspend (Context) -> Set<String> = { ctx ->
        BibliotecaStore.listar(ctx).mapNotNullTo(HashSet()) { it.chaveOrigem }
    }
    internal var livroExistePorChave: suspend (Context, String) -> Boolean = { ctx, chave ->
        BibliotecaStore.porChaveOrigem(ctx, chave) != null
    }

    /**
     * Põe livros de fontes legais na fila de downloads (segundo plano, com notificação). Pula os que já estão na biblioteca ou
     * já na fila. Devolve quantos entraram na fila.
     */
    suspend fun baixarLivros(context: Context, livros: List<com.jonjonesbr.audiobookgen.domain.LivroEncontrado>): Int {
        val ctx = context.applicationContext
        val naBiblioteca = listarChavesBiblioteca(ctx)
        val novos = synchronized(lock) {
            livros.filter { it.chave !in naBiblioteca && "livro-${it.chave}" !in livrosEmDownload }.also { lista ->
                lista.forEach { livro ->
                    val id = "livro-${livro.chave}"
                    livrosEmDownload[id] = ItemBaixavel(
                        id = id,
                        nome = livro.titulo,
                        grupo = GrupoDownload.LIVROS,
                        tamanhoMb = 1,
                        isPronto = { false },
                        ocupadoBytes = { 0L },
                        download = { c, progresso -> com.jonjonesbr.audiobookgen.data.LivrosDownloads.guardar(c, livro, progresso) },
                        apagar = { },
                        idiomas = com.jonjonesbr.audiobookgen.domain.IdiomaDownload.codigos(
                            listOfNotNull(livro.idioma)
                        ),
                        chaveOrigem = livro.chave
                    )
                }
            }
        }
        if (novos.isEmpty()) return 0
        enfileirar(ctx, novos.map { "livro-${it.chave}" })
        return novos.size
    }

    private fun sumirDepois(id: String) {
        scope.launch {
            kotlinx.coroutines.delay(PAUSA_ANTES_DE_SUMIR_MS)
            val removido = synchronized(lock) { livrosEmDownload.remove(id) }
            if (removido != null) _andamento.update { it - id }
        }
    }

    private fun ehClone(id: String) = id.startsWith("pocket-custom-") || id.startsWith("moss-ptbr-clone-")

    /**
     * Todos os itens conhecidos agora (pacotes de voz + codificadores + vozes importadas).
     * Pacotes ocultos sem instalação (ver [VoiceCatalog.pacotesVisiveis]) não entram na lista.
     */
    fun itens(context: Context): List<ItemBaixavel> {
        val pacotes = VoiceCatalog.pacotesVisiveis(context.applicationContext).map { p ->
            ItemBaixavel(
                id = p.id,
                nome = p.nomeExibicao,
                // Voz importada (BYOM), estilo Supertonic ou clonada pelo usuário: não é um pacote do catálogo.
                grupo = if (p.download != null &&
                    !ehClone(p.id) &&
                    !p.id.startsWith("supertonic-v3-custom-")
                ) GrupoDownload.MOTORES
                else GrupoDownload.IMPORTADAS,
                tamanhoMb = p.tamanhoDownloadMb,
                isPronto = p.isPronto,
                ocupadoBytes = p.tamanhoOcupadoBytes,
                download = p.download,
                apagar = p.delete,
                idiomas = com.jonjonesbr.audiobookgen.domain.IdiomaDownload.codigos(
                    p.vozes.map { it.language } + p.idiomas
                ),
                bloqueio = p.bloqueio
            )
        }
        // Os codificadores da clonagem não são baixados pelo app: o assistente de clonagem os prepara a
        // partir do arquivo oficial que o usuário baixa da Kyutai com a própria conta.
        val livros = synchronized(lock) { livrosEmDownload.values.toList() }
        return livros + pacotes
    }

    private fun item(context: Context, id: String): ItemBaixavel? = itens(context).firstOrNull { it.id == id }

    private suspend fun medirItens(ctx: Context): Map<String, Triple<Boolean, Long, Int?>> {
        val lista = itens(ctx)
        val chavesBiblioteca = if (lista.any { it.chaveOrigem != null }) {
            listarChavesBiblioteca(ctx)
        } else {
            emptySet()
        }
        return lista.associate { item ->
            val pronto = item.chaveOrigem?.let { it in chavesBiblioteca } ?: item.isPronto(ctx)
            item.id to Triple(pronto, item.ocupadoBytes(ctx), if (pronto) null else item.bloqueio(ctx))
        }
    }

    /** Recalcula o que está pronto/ocupado em disco, sem mexer em quem está na fila ou baixando. */
    suspend fun atualizar(context: Context) = withContext(Dispatchers.IO) {
        val medidos = medirItens(context.applicationContext)
        _andamento.update { atual ->
            val novo = HashMap(atual)
            // Item que deixou de existir (voz clonada/importada apagada) sai do mapa: a tela relê a lista.
            novo.keys.retainAll { id ->
                id in medidos || atual[id]?.estado.let { it == EstadoDownload.NA_FILA || it == EstadoDownload.BAIXANDO }
            }
            for ((id, medida) in medidos) {
                val (pronto, ocupado, bloqueio) = medida
                val corrente = atual[id]
                val ativo = corrente?.estado == EstadoDownload.NA_FILA || corrente?.estado == EstadoDownload.BAIXANDO
                novo[id] = when {
                    ativo -> corrente!!
                    pronto -> AndamentoDownload(EstadoDownload.PRONTO, ocupadoBytes = ocupado)
                    bloqueio != null ->
                        AndamentoDownload(EstadoDownload.NAO_BAIXADO, ocupadoBytes = ocupado, bloqueio = bloqueio)
                    corrente?.estado == EstadoDownload.PAUSADO || corrente?.estado == EstadoDownload.ERRO -> corrente
                    else -> AndamentoDownload(EstadoDownload.NAO_BAIXADO, ocupadoBytes = ocupado)
                }
            }
            novo
        }
    }

    /**
     * Coloca os pacotes na fila (ou retoma os pausados / com erro) e começa os que couberem. Pedido da pessoa:
     * o pacote deixa de ser automático (mesmo já baixando) e conta como decisão sobre o recomendado.
     */
    fun enfileirar(context: Context, ids: Collection<String>) {
        val ctx = context.applicationContext
        val (comDownload, _) = enfileirarNaFila(ctx, ids, automatico = false)
        DownloadSilenciosoDaVoz.pessoaDecidiu(ctx, comDownload)
        ajustarVigiaDeRede(ctx)
        despachar(ctx)
    }

    /**
     * Enfileira o pacote como automático (o download silencioso do app). Se a pessoa já pediu o pacote e ele está
     * ativo, não vira automático. Não mexe em iniciado/pendente: ver [DownloadSilenciosoDaVoz].
     */
    fun enfileirarAutomatico(context: Context, id: String) {
        val ctx = context.applicationContext
        val (_, entraram) = enfileirarNaFila(ctx, listOf(id), automatico = true)
        if (entraram.isEmpty()) return
        ajustarVigiaDeRede(ctx)
        despachar(ctx)
    }

    /**
     * Lógica comum de enfileirar. Item e bloqueio são lidos fora do lock (prefs e disco); o estado da fila é
     * conferido e alterado dentro dele, junto com a marca de automático. Devolve (ids com download, ids que entraram).
     */
    private fun enfileirarNaFila(
        ctx: Context,
        ids: Collection<String>,
        automatico: Boolean
    ): Pair<List<String>, List<String>> {
        val pedidos = ids.mapNotNull { id -> item(ctx, id)?.takeIf { it.download != null }?.let { id to it } }
        val baixaveis = pedidos.filter { it.second.bloqueio(ctx) == null }.map { it.first }
        val entraram = synchronized(lock) {
            if (!automatico) automaticos.removeAll(pedidos.map { it.first }.toSet())
            val lista = ArrayList<String>()
            for (id in baixaveis) {
                val estado = _andamento.value[id]?.estado ?: EstadoDownload.NAO_BAIXADO
                if (estado == EstadoDownload.NA_FILA || estado == EstadoDownload.BAIXANDO || estado == EstadoDownload.PRONTO) continue
                _andamento.update { it + (id to AndamentoDownload(EstadoDownload.NA_FILA, it[id]?.bytes ?: 0L, it[id]?.total ?: 0L)) }
                fila.remove(id)
                fila.add(id)
                if (automatico) automaticos.add(id)
                lista.add(id)
            }
            lista
        }
        return pedidos.map { it.first } to entraram
    }

    /** Registra o vigia de rede se há automático ativo, e desregistra quando não há mais. Chamar fora do lock. */
    private fun ajustarVigiaDeRede(ctx: Context) {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        synchronized(lock) {
            val precisa = automaticos.isNotEmpty()
            if (precisa && vigiaDeRede == null) {
                val vigia = object : ConnectivityManager.NetworkCallback() {
                    // Usa as capabilities recebidas (não consulta o ConnectivityManager aqui dentro).
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                        aoMudarRede(ctx, !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
                    }
                }
                vigiaDeRede = vigia
                runCatching { cm.registerDefaultNetworkCallback(vigia) }.onFailure { e ->
                    Log.w(TAG, "Vigia de rede não registrado", e)
                    vigiaDeRede = null
                }
            } else if (!precisa) {
                vigiaDeRede?.let { antigo ->
                    vigiaDeRede = null
                    runCatching { cm.unregisterNetworkCallback(antigo) }.onFailure { e ->
                        Log.w(TAG, "Vigia de rede não desregistrado", e)
                    }
                }
            }
        }
    }

    /**
     * Rede tarifada (sem NOT_METERED): pausa os automáticos ativos, mantendo o .part. Não conta como decisão da
     * pessoa, então a pendência do recomendado continua e a próxima tentativa pode retomar em Wi-Fi.
     */
    internal fun aoMudarRede(context: Context, tarifada: Boolean) {
        if (!tarifada) return
        val ativos = synchronized(lock) { automaticos.filter { estaAtivo(it) } }
        // A marca é conferida de novo dentro do lock da pausa: a pessoa pode ter assumido o pacote depois da lista.
        ativos.forEach { pausarInterno(it, soSeAutomatico = true) }
        ajustarVigiaDeRede(context.applicationContext)
    }

    /** Teste: o id está marcado como automático? */
    internal fun ehAutomatico(id: String): Boolean = synchronized(lock) { id in automaticos }

    private fun estaAtivo(id: String): Boolean {
        val estado = _andamento.value[id]?.estado
        return estado == EstadoDownload.NA_FILA || estado == EstadoDownload.BAIXANDO
    }

    private fun despachar(ctx: Context) {
        val comecar = synchronized(lock) {
            val limite = AppPrefs(ctx).downloadsSimultaneos
            val estados = _andamento.value.mapValues { it.value.estado }
            // Quem acabou de ser pausado pode ainda estar encerrando o job antigo: só entra quando ele
            // terminou de vez (isCompleted; isActive já é false logo após cancel()), para dois jobs não
            // gravarem o mesmo .part.
            val candidatos = fila.filter { jobs[it]?.isCompleted != false }
            val proximos = proximosDaFila(candidatos, estados, limite)
            for (id in proximos) {
                fila.remove(id)
                _andamento.update { it + (id to (it[id] ?: AndamentoDownload()).copy(estado = EstadoDownload.BAIXANDO, erro = null)) }
            }
            proximos
        }
        if (comecar.isEmpty()) return
        DownloadService.start(ctx)
        for (id in comecar) {
            val item = item(ctx, id) ?: continue
            val baixar = item.download ?: continue
            iniciarJob(ctx, id, item, baixar)
        }
    }

    /**
     * Cria o job do id e só o põe para rodar se ele ainda está BAIXANDO e não há job ativo do mesmo id.
     * Chamar fora do lock: start() e cancel() disparam o aoTerminarJob (que pega o lock) quando o job
     * nunca chegou a rodar.
     */
    private fun iniciarJob(
        ctx: Context,
        id: String,
        item: ItemBaixavel,
        baixar: suspend (Context, ProgressoDownload) -> Unit
    ) {
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) { executar(ctx, item, baixar) }
        job.invokeOnCompletion { aoTerminarJob(ctx, id, job) }
        val gravou = synchronized(lock) {
            val anterior = jobs[id]
            val baixando = _andamento.value[id]?.estado == EstadoDownload.BAIXANDO
            val podeRodar = baixando && (anterior == null || anterior.isCompleted)
            if (podeRodar) jobs[id] = job
            podeRodar
        }
        if (gravou) job.start() else job.cancel()
    }

    /** Fim de um job (concluiu, falhou, foi pausado ou cancelado antes de começar): solta o job e segue a fila. */
    private fun aoTerminarJob(ctx: Context, id: String, job: Job) {
        synchronized(lock) {
            if (jobs[id] === job) jobs.remove(id)
            // Quem terminou ou falhou sem ter sido reenfileirado deixa de ser automático.
            if (!estaAtivo(id)) automaticos.remove(id)
        }
        ajustarVigiaDeRede(ctx)
        despachar(ctx)
    }

    private suspend fun estaPronto(ctx: Context, item: ItemBaixavel): Boolean {
        val chave = item.chaveOrigem
        return if (chave != null) livroExistePorChave(ctx, chave) else item.isPronto(ctx)
    }

    private fun marcarPronto(ctx: Context, item: ItemBaixavel) {
        _andamento.update {
            it + (item.id to AndamentoDownload(EstadoDownload.PRONTO, ocupadoBytes = item.ocupadoBytes(ctx)))
        }
        if (item.grupo == GrupoDownload.LIVROS) sumirDepois(item.id)
        if (item.id == PoliticaDownloadSilencioso.PACOTE_RECOMENDADO) DownloadSilenciosoDaVoz.marcarConcluido(ctx)
    }

    internal fun definirEstadoParaTeste(id: String, andamento: AndamentoDownload?) {
        _andamento.update { atual -> if (andamento == null) atual - id else atual + (id to andamento) }
    }

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun executar(
        ctx: Context,
        item: ItemBaixavel,
        baixar: suspend (Context, ProgressoDownload) -> Unit
    ) {
        try {
            if (item.chaveOrigem != null && livroExistePorChave(ctx, item.chaveOrigem)) {
                marcarPronto(ctx, item)
                return
            }
            baixar(ctx) { _, _, bytes, total ->
                _andamento.update { atual ->
                    val corrente = atual[item.id] ?: return@update atual
                    if (corrente.estado != EstadoDownload.BAIXANDO) atual
                    else atual + (item.id to corrente.copy(bytes = bytes, total = if (total > 0L) total else corrente.total))
                }
            }
            if (estaPronto(ctx, item)) {
                marcarPronto(ctx, item)
            } else {
                val erro = ctx.getString(R.string.dl_central_erro_verificacao)
                _andamento.update { it + (item.id to AndamentoDownload(EstadoDownload.ERRO, erro = erro)) }
            }
        } catch (e: CancellationException) {
            // Pausar/cancelar já definiram o estado novo; aqui só deixa a corrotina morrer.
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Download ${item.id} falhou: ${e.message}", e)
            _andamento.update { atual ->
                val corrente = atual[item.id] ?: AndamentoDownload()
                // Se o usuário já pausou/cancelou, o erro é só o efeito de ter interrompido.
                if (corrente.estado != EstadoDownload.BAIXANDO) atual
                else {
                    val erro = e.message ?: e.javaClass.simpleName
                    atual + (item.id to corrente.copy(estado = EstadoDownload.ERRO, erro = erro, causa = e))
                }
            }
        }
        // Sem finally: a fila segue em aoTerminarJob, que também cobre o job cancelado antes de começar.
    }

    /**
     * Pausa (mantém o que já baixou) ou tira da fila quem ainda não começou. Pedido da pessoa: conta como
     * decisão sobre o recomendado.
     */
    fun pausar(context: Context, id: String) {
        val ctx = context.applicationContext
        if (pausarInterno(id)) DownloadSilenciosoDaVoz.pessoaDecidiu(ctx, listOf(id))
        ajustarVigiaDeRede(ctx)
    }

    /** Pausa todos os ativos. Pedido da pessoa (tela ou notificação): conta como decisão sobre o recomendado. */
    fun pausarTodos(context: Context) {
        val ctx = context.applicationContext
        val pausados = pausarAtivos()
        DownloadSilenciosoDaVoz.pessoaDecidiu(ctx, pausados)
        ajustarVigiaDeRede(ctx)
    }

    /** Pausa todos os ativos sem contar como decisão: o sistema encerrou o serviço (limite de tempo do Android). */
    fun pausarTodosDoSistema(context: Context) {
        pausarAtivos()
        ajustarVigiaDeRede(context.applicationContext)
    }

    private fun pausarAtivos(): List<String> {
        val ids = _andamento.value.keys.filter { estaAtivo(it) }
        return ids.filter { pausarInterno(it) }
    }

    /**
     * Devolve true se o id estava ativo (na fila ou baixando) e foi pausado. Com [soSeAutomatico], só pausa se o id
     * ainda é automático (conferido no mesmo lock em que se pausa).
     */
    private fun pausarInterno(id: String, soSeAutomatico: Boolean = false): Boolean {
        val job = synchronized(lock) {
            val atual = _andamento.value[id]
            val podePausar = estaAtivo(id) && (!soSeAutomatico || id in automaticos)
            if (atual == null || !podePausar) return false
            fila.remove(id)
            automaticos.remove(id)
            val novo = if (atual.bytes > 0L) EstadoDownload.PAUSADO else EstadoDownload.NAO_BAIXADO
            _andamento.update { it + (id to atual.copy(estado = novo)) }
            jobs[id]
        }
        job?.cancel()
        return true
    }

    /** Cancela e apaga o parcial; o pacote volta a "não baixado". Pedido da pessoa: conta como decisão. */
    fun cancelar(context: Context, id: String) {
        DownloadSilenciosoDaVoz.pessoaDecidiu(context.applicationContext, listOf(id))
        apagarArquivos(context, id)
    }

    /** Apaga o pacote do disco (pronto ou parcial) depois de parar o download, se houver. Conta como decisão. */
    fun apagar(context: Context, id: String) {
        DownloadSilenciosoDaVoz.pessoaDecidiu(context.applicationContext, listOf(id))
        apagarArquivos(context, id)
    }

    private fun apagarArquivos(context: Context, id: String) {
        val ctx = context.applicationContext
        val item = item(ctx, id) ?: return
        val job = synchronized(lock) {
            fila.remove(id)
            automaticos.remove(id)
            // No mesmo lock: um job que ainda não foi gravado (iniciarJob) vê que não está mais BAIXANDO e não começa.
            _andamento.update { it + (id to AndamentoDownload(EstadoDownload.NAO_BAIXADO)) }
            jobs[id]
        }
        ajustarVigiaDeRede(ctx)
        scope.launch(Dispatchers.IO) {
            job?.cancelAndJoin()
            item.apagar(ctx)
            // Voz clonada/importada deixa de existir ao ser apagada: some do mapa (e da tela, que relê a
            // lista quando o conjunto de ids muda). Pacote do catálogo volta a "não baixado".
            if (item(ctx, id) == null) _andamento.update { it - id }
            else _andamento.update { it + (id to AndamentoDownload(EstadoDownload.NAO_BAIXADO)) }
            atualizar(ctx)
        }
    }

    /**
     * Baixa um pacote e espera terminar, repassando o progresso — para os fluxos que mostram um
     * diálogo (escolha de voz, Ajustes). Só OBSERVA: fechar/girar a tela (cancelar a espera) não
     * interrompe o download; o botão Cancelar do diálogo deve chamar [pausar] (aí a espera termina
     * com [CancellationException]).
     */
    suspend fun baixarEAguardar(context: Context, id: String, onProgress: ProgressoDownload) {
        val item = item(context, id) ?: throw IOException(context.getString(R.string.pacote_desconhecido, id))
        // Baixar não resolve (ex.: voz clonada sem codificador): enfileirar ignoraria e a espera acabaria muda.
        item.bloqueio(context)?.let { throw IOException(context.getString(it)) }
        enfileirar(context, listOf(id))
        _andamento.first { mapa ->
            val a = mapa[id] ?: AndamentoDownload()
            onProgress(item.nome, a.fracao, a.bytes, a.total)
            when (a.estado) {
                EstadoDownload.PRONTO -> true
                EstadoDownload.ERRO -> throw IOException(a.erro ?: "download falhou", a.causa)
                EstadoDownload.PAUSADO, EstadoDownload.NAO_BAIXADO -> throw CancellationException("download pausado")
                else -> false
            }
        }
    }

    /** Há algo na fila ou baixando? (o serviço em primeiro plano se encerra quando não houver.) */
    fun temAtividade(): Boolean = _andamento.value.values.any {
        it.estado == EstadoDownload.NA_FILA || it.estado == EstadoDownload.BAIXANDO
    }
}
