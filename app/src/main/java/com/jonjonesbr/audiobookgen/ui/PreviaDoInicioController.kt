package com.jonjonesbr.audiobookgen.ui

import android.view.View
import android.widget.AdapterView
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.PronunciationBookStore
import com.jonjonesbr.audiobookgen.data.PronunciationStore
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.domain.AmostraVozUseCase
import com.jonjonesbr.audiobookgen.domain.DicionarioDoLivro
import com.jonjonesbr.audiobookgen.domain.ExtractionResult
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.domain.ResultadoAmostra
import com.jonjonesbr.audiobookgen.domain.SuporteDoRitmo
import com.jonjonesbr.audiobookgen.domain.TextoNarravelDoLivro
import com.jonjonesbr.audiobookgen.domain.previaDoPrimeiroCapitulo
import com.jonjonesbr.audiobookgen.domain.suporteDoRitmo
import com.jonjonesbr.audiobookgen.tts.AndroidTtsEngineCache
import com.jonjonesbr.audiobookgen.tts.AndroidVoiceId
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Motores que falam no Kotlin e recebem o texto já com o dicionário; os do Python aplicam o dicionário sozinhos. */
internal val MOTORES_KOTLIN = setOf(
    "onnx", "kokoro", "pocket", "phonon", "moss", "neutts", "zonos", "pokka",
    "android", "elevenlabs", "openai", "azure"
)

/** "Ouvir trecho do início" do painel "Gerar audiobook". Não salva preferência nem enfileira nada. */
class PreviaDoInicioController(
    private val activity: AppCompatActivity,
    private val viewModel: AudiobookViewModel
) {
    private val verificacao = VerificacaoDaPrevia(activity)
    private var previa: PreviaDoInicio? = null
    private val pythonEngine by lazy { PythonEngineUseCase(activity.applicationContext) }
    private val amostraVoz by lazy { AmostraVozUseCase(activity.application, pythonEngine) }

    init {
        // Giro, outra tela, tela apagada ou começo da conversão: o pedido em curso não vale mais.
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = invalidar()
        })
    }

    fun invalidar() {
        previa?.invalidar()
    }

    /** Liga o botão do painel [vista]; [pedido] é lido a cada clique, com o que o painel mostra agora. */
    fun ligar(vista: View, pedido: () -> PedidoDePreviaDoInicio) {
        invalidar()
        val botao = vista.findViewById<Button>(R.id.btnGerarOuvirInicio)
        val status = vista.findViewById<TextView>(R.id.tvGerarPreviaStatus)
        var limiteDoRitmo: String? = null
        val atual = PreviaDoInicio(activity.lifecycleScope, portas()) { estado, mensagem ->
            // Aviso de ritmo é do pedido: não sobrevive à invalidação.
            if (estado == EstadoDaPrevia.DISPONIVEL) limiteDoRitmo = null
            mostrar(botao, status, estado, mensagem ?: limiteDoRitmo)
        }
        previa = atual
        mostrar(botao, status, EstadoDaPrevia.DISPONIVEL, null)
        botao.setOnClickListener {
            val novo = pedido()
            limiteDoRitmo = avisoDeRitmo(novo)
            atual.alternar(novo)
        }
        invalidarAoTrocarEstilo(vista.findViewById(R.id.spinnerGerarEstilo))
    }

    private fun invalidarAoTrocarEstilo(spinner: Spinner) {
        var posicaoAtual = spinner.selectedItemPosition
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position != posicaoAtual) invalidar()
                posicaoAtual = position
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun mostrar(botao: Button, status: TextView, estado: EstadoDaPrevia, detalhe: String?) {
        botao.setText(
            when (estado) {
                EstadoDaPrevia.PREPARANDO -> R.string.previa_inicio_cancelar
                EstadoDaPrevia.TOCANDO -> R.string.previa_inicio_parar
                else -> R.string.previa_inicio_ouvir
            }
        )
        val nota = activity.getString(
            if (estado == EstadoDaPrevia.PREPARANDO) R.string.status_gerando_amostra else R.string.previa_inicio_nota
        )
        status.text = if (estado == EstadoDaPrevia.ERRO) detalhe else listOfNotNull(nota, detalhe).joinToString("\n")
    }

    private fun avisoDeRitmo(pedido: PedidoDePreviaDoInicio): String? =
        when (suporteDoRitmo(pedido.motor, pedido.ritmo)) {
            SuporteDoRitmo.COMPLETO -> null
            SuporteDoRitmo.SEM_AJUSTE -> activity.getString(R.string.comparar_ritmo_sem_ajuste)
            SuporteDoRitmo.LIMITADO ->
                activity.getString(R.string.comparar_ritmo_limitado, RITMO_ELEVENLABS_MIN, RITMO_ELEVENLABS_MAX)
        }

    private fun portas() = PortasDaPrevia(
        impedimento = { verificacao.impedimento(it, motorParaTestes != null) },
        confirmarEnvio = { verificacao.confirmarEnvio(listOf(it)) },
        gerar = motorParaTestes ?: ::gerar,
        tocar = { viewModel.iniciarPreview(it) },
        parar = { viewModel.pararPreview() },
        tocando = viewModel.previewEmCurso,
        tocandoAgora = { viewModel.previewEmCursoAgora() },
        mensagemDeFalha = activity.getString(R.string.status_amostra_falha)
    )

    private suspend fun gerar(pedido: PedidoDePreviaDoInicio): ResultadoAmostra {
        val app = activity.applicationContext
        val extraido = TextoNarravelDoLivro(app).carregar(pedido.caminho)
        val trecho = (extraido as? ExtractionResult.Success)?.let {
            withContext(Dispatchers.IO) {
                val dicionario = DicionarioDoLivro.efetivo(
                    PronunciationStore.get(app), PronunciationBookStore.doApp(app).load(pedido.caminho)
                )
                previaDoPrimeiroCapitulo(it.texto.paragrafos, it.texto.capitulos, dicionario = dicionario)
            }
        } ?: return ResultadoAmostra.Falha(activity.getString(R.string.previa_inicio_sem_texto))
        val kotlin = pedido.motor in MOTORES_KOTLIN
        if (!kotlin) {
            // Dicionário do livro. A amostra ainda grava o motor_tts na configuração do Python (set_motor).
            pythonEngine.sincronizarDicionario(pedido.caminho)
        }
        // A conversão pode ter começado durante a extração do texto.
        return if (PythonEngineUseCase.conversaoAtiva()) {
            ResultadoAmostra.Falha(activity.getString(R.string.previa_inicio_conversao))
        } else {
            amostraVoz.gerar(
                voz = pedido.voz,
                ritmo = pedido.ritmo,
                motor = pedido.motor,
                chaveGemini = SecurePreferences.getGeminiKeys(app),
                texto = if (kotlin) trecho.falado else trecho.texto,
                comparar = true,
                estilo = pedido.estilo,
                recusarComConversao = true
            )
        }
    }

    companion object {
        /** Motor falso dos testes instrumentados (sem rede nem modelos); nulo no app. */
        @VisibleForTesting
        @Volatile internal var motorParaTestes: (suspend (PedidoDePreviaDoInicio) -> ResultadoAmostra)? = null
    }
}

/** Confere todas as vozes antes de enviar qualquer fala e pede autorização uma vez por trecho. */
internal class VerificacaoDaPrevia(private val activity: AppCompatActivity) {
    suspend fun impedimento(pedido: PedidoDePreviaDoInicio, teste: Boolean = false): String? {
        // Com motor falso não há pacote a conferir.
        val pacotePronto = teste || withContext(Dispatchers.IO) {
            VoiceCatalog.modeloProntoParaVoz(pedido.voz, activity.applicationContext)
        }
        val semChave = faltaConfiguracaoNuvem(pedido.motor)
        val motivo = when {
            PythonEngineUseCase.conversaoAtiva() -> R.string.previa_inicio_conversao
            semChave -> R.string.previa_inicio_sem_chave
            !pacotePronto -> R.string.previa_inicio_sem_pacote
            previaExigeRede(pedido.motor, pedido.voz, vozesAndroid(pedido)) && !NetworkStatus.isOnline(activity) ->
                R.string.previa_inicio_sem_conexao
            else -> null
        }
        return motivo?.let(activity::getString)
    }

    private fun faltaConfiguracaoNuvem(motor: String): Boolean = when (motor) {
        "gemini" -> SecurePreferences.getGeminiKeys(activity).isBlank()
        "elevenlabs" -> SecurePreferences.getElevenLabsKey(activity).isNullOrBlank()
        "openai" -> !com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine
            .estaConfigurado(com.jonjonesbr.audiobookgen.data.AppPrefs(activity).openAiTtsUrl)
        "azure" -> !com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsEngine.estaConfigurado(
            SecurePreferences.getAzureSpeechKey(activity),
            com.jonjonesbr.audiobookgen.data.AppPrefs(activity).azureSpeechRegion
        )
        else -> false
    }

    private suspend fun vozesAndroid(pedido: PedidoDePreviaDoInicio): List<VoiceOption> =
        if (pedido.motor == "android") {
            val pacote = AndroidVoiceId.decode(pedido.voz)?.first
            AndroidTtsEngineCache.listVoices(activity.applicationContext, pacote)
        } else {
            emptyList()
        }

    suspend fun confirmarEnvio(pedidos: List<PedidoDePreviaDoInicio>): Boolean {
        if (pedidos.none { previaUsaRede(it.motor, it.voz, vozesAndroid(it)) }) return true
        return suspendCancellableCoroutine { continuacao ->
            val dialogo = MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.previa_inicio_envio_titulo)
                .setMessage(R.string.previa_inicio_envio_corpo)
                .setPositiveButton(R.string.previa_inicio_enviar) { _, _ ->
                    if (continuacao.isActive) continuacao.resume(true)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener { if (continuacao.isActive) continuacao.resume(false) }
                .show()
            continuacao.invokeOnCancellation { dialogo.dismiss() }
        }
    }
}
