package com.jonjonesbr.audiobookgen.ui

import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsEngine
import com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine
import com.jonjonesbr.audiobookgen.tts.ZonosCompatibilidade
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.mostrarErro
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Seção "Motor" dos Ajustes (rb-11): a escolha da voz (motor TTS) e as chaves de API do Gemini e do ElevenLabs.
 * Extraído da [SettingsActivity]. A Activity chama [carregar] (ao montar), [configurar] (com os listeners) e
 * [focarChaveSePedido] (no fim do onCreate). A página do motor abre pelo callback [Callbacks.abrirPaginaDoMotor].
 */
class AjustesMotorController(
    private val activity: AppCompatActivity,
    private val pythonEngine: PythonEngineUseCase,
    private val callbacks: Callbacks,
) {
    data class Callbacks(val abrirPaginaDoMotor: () -> Unit)

    private val appPrefs by lazy { AppPrefs(activity) }

    // Motor TTS
    private val radioGroupMotor: RadioGroup = activity.findViewById(R.id.radioGroupMotor)
    private val layoutGeminiKey: LinearLayout = activity.findViewById(R.id.layoutGeminiKey)
    private val etGeminiKey: EditText = activity.findViewById(R.id.etGeminiKey)
    private val btnSalvarChave: Button = activity.findViewById(R.id.btnSalvarChave)
    private val layoutElevenLabsKey: LinearLayout = activity.findViewById(R.id.layoutElevenLabsKey)
    private val etElevenLabsKey: EditText = activity.findViewById(R.id.etElevenLabsKey)
    private val btnSalvarChaveElevenLabs: Button = activity.findViewById(R.id.btnSalvarChaveElevenLabs)
    private val layoutOpenAiConfig: LinearLayout = activity.findViewById(R.id.layoutOpenAiConfig)
    private val etOpenAiUrl: EditText = activity.findViewById(R.id.etOpenAiUrl)
    private val etOpenAiKey: EditText = activity.findViewById(R.id.etOpenAiKey)
    private val etOpenAiModel: EditText = activity.findViewById(R.id.etOpenAiModel)
    private val etOpenAiVoices: EditText = activity.findViewById(R.id.etOpenAiVoices)
    private val etOpenAiInstructions: EditText = activity.findViewById(R.id.etOpenAiInstructions)
    private val btnSalvarOpenAiConfig: Button = activity.findViewById(R.id.btnSalvarOpenAiConfig)
    private val openAiHelper = AjustesOpenAiHelper(activity, etOpenAiUrl, etOpenAiKey, etOpenAiModel, etOpenAiVoices)
    private val layoutAzureConfig: LinearLayout = activity.findViewById(R.id.layoutAzureConfig)
    private val etAzureKey: EditText = activity.findViewById(R.id.etAzureKey)
    private val etAzureRegion: EditText = activity.findViewById(R.id.etAzureRegion)
    private val btnSalvarAzureConfig: Button = activity.findViewById(R.id.btnSalvarAzureConfig)
    private val azureHelper = AjustesAzureHelper(activity)
    private val scroll: NestedScrollView = activity.findViewById(R.id.scrollSettings)

    /** Mostra o motor salvo, as chaves e os tamanhos dos downloads, sem gravar nada. */
    fun carregar() {
        // Motor TTS — reflete o motor REAL salvo (antes só existiam Edge/Gemini aqui, e um
        // usuário com vozes offline/Android via "Edge" marcado, o que era mentira).
        val motor = appPrefs.motorTts
        val radioId = MOTOR_PARA_RADIO[motor] ?: R.id.radioEdge
        activity.findViewById<android.widget.RadioButton>(radioId).isChecked = true
        // ZONOS3-Mini só aparece em celular com processador e memória para ele (checado em IO para não travar a UI).
        val zonosInicial = if (motor == "zonos") View.VISIBLE else View.GONE
        val radioZonos = activity.findViewById<View>(R.id.radioZonos)
        val tvDescZonos = activity.findViewById<View>(R.id.tvDescZonos)
        radioZonos.visibility = zonosInicial
        tvDescZonos.visibility = zonosInicial
        activity.lifecycleScope.launch {
            val zonosVisivel = if (ZonosCompatibilidade.verificar()) View.VISIBLE else View.GONE
            radioZonos.visibility = zonosVisivel
            tvDescZonos.visibility = zonosVisivel
        }
        layoutGeminiKey.visibility = if (motor == "gemini") View.VISIBLE else View.GONE
        etGeminiKey.setText(SecurePreferences.getGeminiKeys(activity))
        layoutElevenLabsKey.visibility = if (motor == "elevenlabs") View.VISIBLE else View.GONE
        etElevenLabsKey.setText(SecurePreferences.getElevenLabsKey(activity))
        layoutOpenAiConfig.visibility = if (motor == "openai") View.VISIBLE else View.GONE
        etOpenAiUrl.setText(appPrefs.openAiTtsUrl)
        etOpenAiKey.setText(SecurePreferences.getOpenAiTtsKey(activity))
        etOpenAiModel.setText(appPrefs.openAiTtsModel)
        etOpenAiVoices.setText(appPrefs.openAiTtsVoices)
        etOpenAiInstructions.setText(appPrefs.openAiTtsInstructions)
        layoutAzureConfig.visibility = if (motor == "azure") View.VISIBLE else View.GONE
        etAzureKey.setText(SecurePreferences.getAzureSpeechKey(activity))
        etAzureRegion.setText(appPrefs.azureSpeechRegion)
        azureHelper.atualizar()
        atualizarMotorAtual(motor)
        carregarTamanhosDoMotor()
    }

    fun configurar() {
        // Motor TTS
        radioGroupMotor.setOnCheckedChangeListener { _, checkedId ->
            val motor = RADIO_PARA_MOTOR[checkedId] ?: "edge"
            layoutGeminiKey.visibility = if (motor == "gemini") View.VISIBLE else View.GONE
            layoutElevenLabsKey.visibility = if (motor == "elevenlabs") View.VISIBLE else View.GONE
            layoutOpenAiConfig.visibility = if (motor == "openai") View.VISIBLE else View.GONE
            layoutAzureConfig.visibility = if (motor == "azure") View.VISIBLE else View.GONE
            if (motor == "azure") azureHelper.atualizar()
            atualizarMotorAtual(motor)
            salvarMotor(motor)
        }

        // Chave Gemini
        btnSalvarChave.setOnClickListener { salvarChave(etGeminiKey, ::salvarGeminiKey) }
        etGeminiKey.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) btnSalvarChave.performClick()
            false
        }

        // Chave ElevenLabs
        btnSalvarChaveElevenLabs.setOnClickListener {
            salvarChave(etElevenLabsKey) { SecurePreferences.setElevenLabsKey(activity, it) }
        }
        etElevenLabsKey.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) btnSalvarChaveElevenLabs.performClick()
            false
        }

        // Configuracao OpenAI-Compativel
        openAiHelper.configurar()
        btnSalvarOpenAiConfig.setOnClickListener { salvarConfigOpenAi() }

        // Configuracao Azure Speech
        azureHelper.configurar()
        btnSalvarAzureConfig.setOnClickListener { salvarConfigAzure() }
        etAzureRegion.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) btnSalvarAzureConfig.performClick()
            false
        }
    }

    /** Se aberta com extra de foco (seleção de voz sem chave/URL), rola até o bloco e foca o campo. */
    fun focarChaveSePedido() {
        val campo = when {
            activity.intent.getBooleanExtra("focar_chave_gemini", false) -> layoutGeminiKey
            activity.intent.getBooleanExtra("focar_chave_elevenlabs", false) -> layoutElevenLabsKey
            activity.intent.getBooleanExtra("focar_config_openai", false) -> layoutOpenAiConfig
            activity.intent.getBooleanExtra("focar_config_azure", false) -> layoutAzureConfig
            else -> return
        }
        callbacks.abrirPaginaDoMotor()
        if (campo === layoutOpenAiConfig) {
            activity.findViewById<android.widget.RadioButton>(R.id.radioOpenAi).isChecked = true
            layoutOpenAiConfig.visibility = View.VISIBLE
        } else if (campo === layoutAzureConfig) {
            activity.findViewById<android.widget.RadioButton>(R.id.radioAzure).isChecked = true
            layoutAzureConfig.visibility = View.VISIBLE
        }
        scroll.post {
            val alvo = IntArray(2)
            val conteudo = IntArray(2)
            campo.getLocationInWindow(alvo)
            scroll.getChildAt(0)?.getLocationInWindow(conteudo)
            scroll.smoothScrollTo(0, (alvo[1] - conteudo[1]).coerceAtLeast(0))
            val edit = when (campo) {
                layoutGeminiKey -> etGeminiKey
                layoutOpenAiConfig -> etOpenAiUrl
                layoutAzureConfig -> etAzureKey
                else -> etElevenLabsKey
            }
            edit.requestFocus()
            val teclado = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as? InputMethodManager
            teclado?.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Valor da linha "Voz que lê os livros": o nome curto da voz escolhida. */
    @Suppress("CyclomaticComplexMethod") // um `when` plano por motor
    private fun atualizarMotorAtual(motor: String) {
        activity.findViewById<TextView>(R.id.tvMotorAtual).text = when (motor) {
            "gemini" -> "Gemini"
            "onnx" -> "Supertonic"
            "kokoro" -> "Paradee / Piper"
            "pocket" -> "Pocket"
            "phonon" -> "Phonon"
            "moss" -> "MOSS Nano"
            "neutts" -> "NeuTTS Mini 1"
            "zonos" -> "ZONOS3-Mini"
            "pokka" -> "Pokka"
            "android" -> "Android"
            "elevenlabs" -> "ElevenLabs"
            "openai" -> "OpenAI"
            "azure" -> "Azure Speech"
            else -> "Microsoft"
        }
    }

    /**
     * Tamanho do download do Kokoro e do Pocket nas descrições do motor. Vem do mesmo catálogo que a Central
     * de downloads mostra antes de baixar (`tamanhoDownloadMb`); lido fora da thread principal, como o card de vozes.
     */
    private fun carregarTamanhosDoMotor() {
        activity.lifecycleScope.launch {
            val (kokoroMb, pocketMb) = withContext(Dispatchers.IO) {
                val pacotes = com.jonjonesbr.audiobookgen.util.VoiceCatalog.pacotesRegistrados()
                // O Paradee pt-BR representa o pacote inicial do grupo Kokoro; o Pocket baixa um por idioma.
                val kokoro = pacotes
                    .firstOrNull { it.id == com.jonjonesbr.audiobookgen.tts.ParadeeVozes.PACOTE_ID }
                    ?.tamanhoDownloadMb
                val pocket = pacotes.firstOrNull { it.id == "pocket-ptbr-int8" }?.tamanhoDownloadMb
                kokoro to pocket
            }
            // Sem tamanho (catálogo não carregou ou pacote ausente), a linha fica oculta em vez de vazia.
            activity.findViewById<TextView>(R.id.tvMotorDescKokoro).apply {
                text = kokoroMb?.let { activity.getString(R.string.aj_motor_desc_kokoro, it) } ?: ""
                visibility = if (kokoroMb != null) View.VISIBLE else View.GONE
            }
            activity.findViewById<TextView>(R.id.tvMotorDescPocket).apply {
                text = pocketMb?.let { activity.getString(R.string.aj_motor_desc_pocket, it) } ?: ""
                visibility = if (pocketMb != null) View.VISIBLE else View.GONE
            }
        }
    }

    private fun salvarMotor(motor: String) {
        appPrefs.motorTts = motor
        val vozAtual = appPrefs.vozSelecionada
        if (!VoiceCatalog.vozPertenceAoMotor(vozAtual, motor)) {
            appPrefs.vozSelecionada = VoiceCatalog.vozCompativelComMotor(vozAtual, motor)
        }
        activity.lifecycleScope.launch {
            pythonEngine.sincronizarConfiguracoes(
                motor,
                SecurePreferences.getGeminiKeys(activity),
                appPrefs.pausaMs
            )
        }
    }

    private fun salvarGeminiKey(chave: String): SecurePreferences.SaveResult {
        val resultado = SecurePreferences.setGeminiKeys(activity, chave)
        if (resultado == SecurePreferences.SaveResult.FAILED) return resultado
        activity.lifecycleScope.launch {
            pythonEngine.sincronizarConfiguracoes(appPrefs.motorTts, chave, appPrefs.pausaMs)
        }
        return resultado
    }

    private fun salvarChave(campo: EditText, salvar: (String) -> SecurePreferences.SaveResult) {
        val chave = campo.text.toString().trim()
        when (salvar(chave)) {
            SecurePreferences.SaveResult.SECURE -> Toast.makeText(
                activity,
                if (chave.isNotBlank()) R.string.toast_key_saved else R.string.toast_key_removed,
                Toast.LENGTH_SHORT
            ).show()
            SecurePreferences.SaveResult.FAILED -> activity.mostrarErro(R.string.toast_key_secure_save_failed)
        }
    }

    /** Valida URL (HTTPS ou HTTP local/LAN), grava a chave no Keystore e atualiza vozes personalizadas. */
    private fun salvarConfigOpenAi() {
        val url = etOpenAiUrl.text.toString().trim()
        val chave = etOpenAiKey.text.toString().trim()
        val modelo = etOpenAiModel.text.toString().trim()
        val vozes = etOpenAiVoices.text.toString().trim()
        val instrucoes = etOpenAiInstructions.text.toString().trim()
        val validacao = if (url.isNotEmpty()) OpenAiCompatibleTtsEngine.validarEndpoint(url) else null
        if (validacao != null && validacao.isFailure) {
            val erroRes = TtsErrorMapper.toUserMessageRes(validacao.exceptionOrNull()?.message.orEmpty())
            activity.mostrarErro(erroRes)
            return
        }
        if (SecurePreferences.setOpenAiTtsKey(activity, chave) == SecurePreferences.SaveResult.FAILED) {
            activity.mostrarErro(R.string.toast_key_secure_save_failed)
            return
        }
        appPrefs.openAiTtsUrl = url
        appPrefs.openAiTtsModel = modelo
        appPrefs.openAiTtsVoices = vozes
        appPrefs.openAiTtsInstructions = instrucoes
        VoiceCatalog.atualizarVozesOpenAi(vozes)
        val toastRes = if (url.isNotEmpty()) {
            R.string.toast_openai_config_saved
        } else {
            R.string.toast_openai_config_removed
        }
        Toast.makeText(activity, toastRes, Toast.LENGTH_SHORT).show()
    }

    /** Valida a região do Azure Speech, salva a chave no Keystore e grava a região nas prefs. */
    private fun salvarConfigAzure() {
        val chave = etAzureKey.text.toString().trim()
        val regiao = AzureSpeechTtsEngine.normalizarRegiao(etAzureRegion.text.toString())
        if ((chave.isNotEmpty() || regiao.isNotEmpty()) && !AzureSpeechTtsEngine.regiaoValida(regiao)) {
            activity.mostrarErro(R.string.erro_tts_azure_regiao_invalida)
            return
        }
        if (SecurePreferences.setAzureSpeechKey(activity, chave) == SecurePreferences.SaveResult.FAILED) {
            activity.mostrarErro(R.string.toast_key_secure_save_failed)
            return
        }
        appPrefs.azureSpeechRegion = regiao
        etAzureRegion.setText(regiao)
        val toastRes = if (AzureSpeechTtsEngine.estaConfigurado(chave, regiao)) {
            R.string.toast_azure_config_saved
        } else {
            R.string.toast_azure_config_removed
        }
        Toast.makeText(activity, toastRes, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private val RADIO_PARA_MOTOR: Map<Int, String> = mapOf(
            R.id.radioGemini to "gemini",
            R.id.radioOnnx to "onnx",
            R.id.radioKokoro to "kokoro",
            R.id.radioPocket to "pocket",
            R.id.radioPhonon to "phonon",
            R.id.radioPokka to "pokka",
            R.id.radioMoss to "moss",
            R.id.radioNeuTts to "neutts",
            R.id.radioZonos to "zonos",
            R.id.radioAndroidTts to "android",
            R.id.radioElevenLabs to "elevenlabs",
            R.id.radioOpenAi to "openai",
            R.id.radioAzure to "azure",
        )

        private val MOTOR_PARA_RADIO: Map<String, Int> = RADIO_PARA_MOTOR.entries.associate { it.value to it.key }
    }
}
