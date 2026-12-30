package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.tts.NeuTtsModelManager
import com.jonjonesbr.audiobookgen.tts.NeuTtsVozes
import com.jonjonesbr.audiobookgen.util.dpToPx
import com.jonjonesbr.audiobookgen.util.mensagemDeErro
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Configura o acesso ao repositório fechado `neuphonic/neutts-mini-1` no Hugging Face
 * (exibe resumo da NeuTTS Open License 1.1, links para aceitar termos e gerar token)
 * ou importa arquivos GGUF locais via SAF.
 */
object NeuTtsSetupDialog {
    private const val TAG = "NeuTtsSetupDialog"
    private const val URL_TOKENS_HF = "https://huggingface.co/settings/tokens"
    private const val PADDING_H_DP = 20
    private const val PADDING_V_DP = 12
    private const val ESPACO_DP = 10
    private const val TEXTO_CORPO_SP = 14f
    private const val PROGRESSO_MAX = 100
    private val contadorRegistro = AtomicInteger(0)

    fun mostrar(
        activity: AppCompatActivity,
        incluirEncoder: Boolean = false,
        aoProntoParaBaixar: () -> Unit,
        aoImportarPronto: () -> Unit,
    ) {
        val campoToken = EditText(activity).apply {
            hint = activity.getString(R.string.neutts_setup_token_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
            setText(SecurePreferences.getNeuTtsHfToken(activity))
        }
        val conteudo = montarConteudo(activity, incluirEncoder, campoToken)
        val dialogo = AlertDialog.Builder(activity)
            .setTitle(R.string.neutts_setup_titulo)
            .setView(ScrollView(activity).apply { addView(conteudo) })
            .setPositiveButton(R.string.neutts_setup_baixar, null)
            .setNeutralButton(R.string.neutts_setup_importar) { _, _ ->
                abrirSeletorLocal(activity, incluirEncoder, aoImportarPronto)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialogo.show()
        dialogo.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            confirmarToken(activity, campoToken.text.toString().trim(), dialogo, aoProntoParaBaixar)
        }
    }

    private fun montarConteudo(
        activity: AppCompatActivity,
        incluirEncoder: Boolean,
        campoToken: EditText,
    ): LinearLayout {
        val h = activity.dpToPx(PADDING_H_DP)
        val v = activity.dpToPx(PADDING_V_DP)
        val espaco = activity.dpToPx(ESPACO_DP)
        val textoRes = if (incluirEncoder) R.string.neutts_setup_desc_encoder else R.string.neutts_setup_desc
        val tamanhoMb = if (incluirEncoder) {
            NeuTtsVozes.TAMANHO_PACOTE_MB + NeuTtsVozes.TAMANHO_ENCODER_MB
        } else {
            NeuTtsVozes.TAMANHO_PACOTE_MB
        }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(h, v, h, v)
            addView(TextView(activity).apply {
                text = activity.getString(textoRes, tamanhoMb)
                textSize = TEXTO_CORPO_SP
            })
            addView(TextView(activity).apply {
                text = activity.getString(R.string.neutts_setup_licenca)
                textSize = TEXTO_CORPO_SP
                setPadding(0, espaco, 0, espaco)
            })
            addView(botaoLink(activity, R.string.neutts_setup_abrir_repo, NeuTtsVozes.URL_PAGINA_HF))
            addView(botaoLink(activity, R.string.neutts_setup_abrir_tokens, URL_TOKENS_HF))
            addView(TextView(activity).apply {
                setText(R.string.neutts_setup_token_label)
                setPadding(0, espaco, 0, 0)
            })
            addView(campoToken)
        }
    }

    private fun botaoLink(activity: AppCompatActivity, textoRes: Int, url: String): Button =
        Button(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(textoRes)
            setOnClickListener {
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { Toast.makeText(activity, url, Toast.LENGTH_LONG).show() }
            }
        }

    private fun confirmarToken(
        activity: AppCompatActivity,
        token: String,
        dialogo: AlertDialog,
        aoProntoParaBaixar: () -> Unit,
    ) {
        if (token.isEmpty()) {
            Toast.makeText(activity, R.string.neutts_erro_sem_token, Toast.LENGTH_LONG).show()
            return
        }
        if (SecurePreferences.setNeuTtsHfToken(activity, token) == SecurePreferences.SaveResult.FAILED) {
            Toast.makeText(activity, R.string.toast_key_secure_save_failed, Toast.LENGTH_LONG).show()
            return
        }
        dialogo.dismiss()
        aoProntoParaBaixar()
    }

    private fun abrirSeletorLocal(
        activity: AppCompatActivity,
        incluirEncoder: Boolean,
        aoImportarPronto: () -> Unit,
    ) {
        val chave = "neutts_saf_${contadorRegistro.incrementAndGet()}"
        var launcher: ActivityResultLauncher<Array<String>>? = null
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                launcher?.unregister()
                launcher = null
            }
        }
        activity.lifecycle.addObserver(observer)
        launcher = activity.activityResultRegistry.register(
            chave,
            ActivityResultContracts.OpenMultipleDocuments(),
        ) { uris ->
            activity.lifecycle.removeObserver(observer)
            launcher?.unregister()
            launcher = null
            if (uris.isNotEmpty()) {
                executarImportacao(activity, uris, incluirEncoder, aoImportarPronto)
            }
        }
        launcher?.launch(arrayOf("*/*"))
    }

    @Suppress("TooGenericExceptionCaught")
    private fun executarImportacao(
        activity: AppCompatActivity,
        uris: List<Uri>,
        incluirEncoder: Boolean,
        aoImportarPronto: () -> Unit,
    ) {
        val barra = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = PROGRESSO_MAX
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val h = activity.dpToPx(PADDING_H_DP)
            setPadding(h, activity.dpToPx(PADDING_V_DP), h, activity.dpToPx(PADDING_V_DP))
            addView(barra)
        }
        val progresso = AlertDialog.Builder(activity)
            .setTitle(R.string.neutts_importando_titulo)
            .setView(box)
            .setCancelable(false)
            .show()
        activity.lifecycleScope.launch {
            val resultado = try {
                Result.success(
                    NeuTtsModelManager.importarArquivosLocais(activity.applicationContext, uris) { pct ->
                        if (!activity.isDestroyed) {
                            activity.runOnUiThread {
                                barra.progress = (pct * PROGRESSO_MAX).toInt().coerceIn(0, PROGRESSO_MAX)
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                Log.w(TAG, "Falha ao importar arquivos locais do NeuTTS", e)
                Result.failure(e)
            }
            if (!activity.isDestroyed) progresso.dismiss()
            tratarResultadoImportacao(activity, resultado, incluirEncoder, aoImportarPronto)
        }
    }

    private fun tratarResultadoImportacao(
        activity: AppCompatActivity,
        resultado: Result<NeuTtsModelManager.ResultadoImportacao>,
        incluirEncoder: Boolean,
        aoImportarPronto: () -> Unit,
    ) {
        val ok = resultado.getOrNull()
        if (ok == null) {
            val msg = resultado.exceptionOrNull()?.let { activity.getString(mensagemDeErro(it)) }
                ?: activity.getString(R.string.erro_amigavel_generico)
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            return
        }
        val completo = if (incluirEncoder) {
            NeuTtsModelManager.isModeloBasePronto(activity) && ok.encoderPronto
        } else {
            ok.modeloPronto
        }
        if (completo) {
            Toast.makeText(activity, R.string.neutts_import_pronto, Toast.LENGTH_SHORT).show()
            aoImportarPronto()
        } else {
            val msgRes = if (ok.arquivosImportados.isEmpty()) {
                R.string.neutts_import_nenhum_reconhecido
            } else {
                R.string.neutts_import_incompleto
            }
            Toast.makeText(activity, msgRes, Toast.LENGTH_LONG).show()
        }
    }
}
