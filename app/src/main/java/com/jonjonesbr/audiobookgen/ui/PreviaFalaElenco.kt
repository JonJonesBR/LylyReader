package com.jonjonesbr.audiobookgen.ui

import android.media.AudioManager
import android.media.MediaPlayer
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.PronunciationBookStore
import com.jonjonesbr.audiobookgen.data.PronunciationStore
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.domain.AmostraVozUseCase
import com.jonjonesbr.audiobookgen.domain.ArquivosDaPrevia
import com.jonjonesbr.audiobookgen.domain.DicionarioDoLivro
import com.jonjonesbr.audiobookgen.domain.FalaDoDialogo
import com.jonjonesbr.audiobookgen.domain.PerfilVozPersonagem
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.domain.ResultadoAmostra
import com.jonjonesbr.audiobookgen.player.AgudosNoEqualizador
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A folha e o ajuste de timbre usam o mesmo player para falas avulsas ou uma sequência do livro. */
internal class PreviaFalaElenco(private val activity: AppCompatActivity) {
    private val appPrefs by lazy { AppPrefs(activity) }
    private val pythonEngine by lazy { PythonEngineUseCase(activity.applicationContext) }
    private val amostras by lazy { AmostraVozUseCase(activity.application, pythonEngine) }
    private val verificacao = VerificacaoDaPrevia(activity)
    private var job: Job? = null
    private var aoParar: (() -> Unit)? = null
    private var cache: Pair<Chave, String>? = null
    private data class Chave(val pedido: PedidoDePreviaDoInicio, val texto: String)

    private val pausa = PausaParaOuvir(
        obterManager = { GuidedPlaybackBridge.manager },
        previewEmCurso = { idAtivo != null },
        chamadaEmCurso = {
            val modo = activity.getSystemService(AudioManager::class.java)?.mode ?: AudioManager.MODE_NORMAL
            modo != AudioManager.MODE_NORMAL
        },
        estadoDaTela = { estadoDaTela(activity) }
    )
    private var segura: PausaParaOuvir.Segura? = null

    var idAtivo: String? = null
        private set

    fun parar() {
        val anterior = job
        job = null
        anterior?.cancel()
        idAtivo = null
        aoParar?.invoke()
        aoParar = null
        segura?.soltar()
        segura = null
    }

    @Suppress("LongParameterList")
    fun alternar(
        speakerId: String,
        voiceId: String,
        fallbackEngine: String,
        fala: String,
        perfilVoz: PerfilVozPersonagem? = null,
        aoMudar: () -> Unit
    ) {
        iniciar(speakerId, aoMudar) { arquivos ->
            aoMudar()
            val motor = VoiceCatalog.effectiveEngine(voiceId, fallbackEngine)
            val pedido = PedidoDePreviaDoInicio("", voiceId, motor, appPrefs.ritmo, "padrao")
            if (autorizar(listOf(pedido))) {
                val caminho = gerar(pedido, fala, arquivos) ?: return@iniciar
                tocarArquivo(caminho, perfilVoz)
            }
        }
    }

    /** A frase já inclui o rascunho e as demais pronúncias do livro. */
    fun alternarPronuncia(pedido: PedidoDePreviaDoInicio, texto: String, aoMudar: (Boolean) -> Unit) {
        iniciar("pronuncia", { aoMudar(false) }) { arquivos ->
            aoMudar(true)
            if (!autorizar(listOf(pedido))) return@iniciar
            val caminho = gerar(pedido, texto, arquivos, aplicarPronuncias = false) ?: return@iniciar
            tocarArquivo(caminho, null)
        }
    }

    fun alternarDialogo(base: PedidoDePreviaDoInicio, falas: List<FalaDoDialogo>, exibir: (String?) -> Unit) {
        iniciar(ID_DIALOGO, { exibir(null) }) { arquivos ->
            val pedidos = falas.map {
                val voz = it.segmento.voiceId
                base.copy(voz = voz, motor = VoiceCatalog.effectiveEngine(voz, base.motor))
            }
            val narrador = activity.getString(R.string.character_voice_narrator)
            exibir(activity.getString(R.string.guided_preparando_narracao))
            if (!autorizar(pedidos.distinct())) return@iniciar
            val dicionario = withContext(Dispatchers.IO) {
                DicionarioDoLivro.efetivo(
                    PronunciationStore.get(activity), PronunciationBookStore.doApp(activity).load(base.caminho)
                )
            }
            if (pedidos.any { it.motor !in MOTORES_KOTLIN }) pythonEngine.sincronizarDicionario(base.caminho)
            val caminhos = falas.mapIndexed { indice, fala ->
                currentCoroutineContext().ensureActive()
                val pedido = pedidos[indice]
                val texto = fala.segmento.text
                val falado = if (pedido.motor in MOTORES_KOTLIN) dicionario.apply(texto) else texto
                val caminho = gerar(pedido, falado, arquivos) ?: return@iniciar
                withContext(Dispatchers.IO) { arquivos.reservar(caminho) }
            }
            for ((indice, fala) in falas.withIndex()) {
                currentCoroutineContext().ensureActive()
                exibir(fala.personagem ?: narrador)
                if (!tocarArquivo(caminhos[indice], fala.segmento.voiceProfile)) break
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun iniciar(id: String, encerrar: () -> Unit, executar: suspend (ArquivosDaPrevia) -> Unit) {
        val mesmo = idAtivo == id
        parar()
        if (mesmo) return
        idAtivo = id
        aoParar = encerrar
        job = activity.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            val arquivos = ArquivosDaPrevia(activity.cacheDir)
            try {
                executar(arquivos)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ensureActive()
                erro(activity.getString(R.string.status_amostra_falha))
            } finally {
                if (job === coroutineContext[Job]) parar()
                withContext(NonCancellable + Dispatchers.IO) { arquivos.limpar() }
            }
        }
        job?.start()
    }

    private suspend fun autorizar(pedidos: List<PedidoDePreviaDoInicio>): Boolean {
        val motivo = pedidos.firstNotNullOfOrNull { verificacao.impedimento(it) }
        return when {
            motivo != null -> erro(motivo)
            !verificacao.confirmarEnvio(pedidos) -> false
            else -> {
                segura = pausa.segurar()
                true
            }
        }
    }

    private suspend fun gerar(
        pedido: PedidoDePreviaDoInicio,
        texto: String,
        arquivos: ArquivosDaPrevia,
        aplicarPronuncias: Boolean = true
    ): String? {
        if (PythonEngineUseCase.conversaoAtiva()) {
            erro(activity.getString(R.string.previa_inicio_conversao))
            return null
        }
        val chave = Chave(pedido, texto)
        // O dicionário do livro pode mudar entre duas prévias de diálogo.
        val salvo = cache?.takeIf { pedido.caminho.isEmpty() && it.first == chave && File(it.second).isFile }?.second
        val resultado = if (salvo != null) ResultadoAmostra.Pronta(salvo) else amostras.gerar(
            voz = pedido.voz,
            ritmo = pedido.ritmo,
            motor = pedido.motor,
            chaveGemini = SecurePreferences.getGeminiKeys(activity),
            texto = texto,
            comparar = true,
            estilo = pedido.estilo,
            recusarComConversao = true,
            aoGerarTemporario = arquivos::registrarPython,
            aplicarPronuncias = aplicarPronuncias
        )
        currentCoroutineContext().ensureActive()
        return when (resultado) {
            is ResultadoAmostra.Falha -> {
                erro(resultado.mensagem)
                null
            }
            is ResultadoAmostra.Pronta -> {
                if (pedido.caminho.isEmpty() && pedido.motor in MOTORES_KOTLIN) cache = chave to resultado.caminho
                resultado.caminho
            }
        }
    }

    private fun erro(mensagem: String): Boolean {
        Toast.makeText(activity, mensagem, Toast.LENGTH_SHORT).show()
        return false
    }

    private suspend fun tocarArquivo(caminho: String, perfil: PerfilVozPersonagem?): Boolean {
        val agudos = AgudosNoEqualizador()
        val mp = MediaPlayer()
        try {
            val concluido = CompletableDeferred<Boolean>()
            mp.setDataSource(caminho)
            mp.setOnCompletionListener { concluido.complete(true) }
            mp.setOnErrorListener { _, _, _ ->
                concluido.complete(false)
                true
            }
            mp.prepare()
            if (perfil?.ativo == true) {
                runCatching {
                    val params = mp.playbackParams
                    params.pitch = perfil.fatorDeTom
                    params.speed = perfil.fatorVelocidade
                    mp.playbackParams = params
                }
                agudos.aplicar(mp.audioSessionId, perfil.agudosDb)
            }
            mp.start()
            return concluido.await() || erro(activity.getString(R.string.status_amostra_falha))
        } finally {
            agudos.liberar()
            mp.release()
        }
    }

    private companion object {
        const val ID_DIALOGO = "#dialogo"
    }
}
