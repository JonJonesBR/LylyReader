package com.jonjonesbr.audiobookgen.ui

import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.NeuTtsCustomVoiceCatalog
import com.jonjonesbr.audiobookgen.tts.NeuTtsCustomVoices
import com.jonjonesbr.audiobookgen.tts.NeuTtsModelManager
import com.jonjonesbr.audiobookgen.util.TextoComMarcacao
import com.jonjonesbr.audiobookgen.util.TipoTrecho
import com.jonjonesbr.audiobookgen.util.mensagemDeErro
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val LINHAS_TRANSCRICAO = 3
private const val PADDING_HORIZONTAL_DP = 20
private const val PADDING_TOPO_CONTROLE_DP = 12
private const val PADDING_TOPO_DIALOGO_DP = 8
private const val PADDING_TOPO_PROGRESSO_DP = 16
private const val TAMANHO_AVISO_AUDIO_SP = 13f
private const val PROGRESSO_MAX = 100

internal data class FormularioCaptura(
    val view: View,
    val nome: EditText,
    val grupo: RadioGroup?,
    val transcricao: EditText?,
)

internal data class DadosCaptura(
    val resResumo: Int,
    val segundos: Float,
    val idiomaFixo: String?,
    val idiomaPadrao: String,
    val transcricaoInicial: String?,
)

internal fun montarFormularioCaptura(
    activity: AppCompatActivity,
    dados: DadosCaptura,
): FormularioCaptura {
    val dp = { valor: Int -> (valor * activity.resources.displayMetrics.density).toInt() }
    val nome = EditText(activity).apply {
        hint = activity.getString(R.string.clone_name_hint)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        setSingleLine()
    }
    val grupo = if (dados.idiomaFixo != null) null else criarGrupoIdiomas(activity, dados.idiomaPadrao)
    val campoTranscricao = dados.transcricaoInicial?.let { inicial ->
        EditText(activity).apply {
            hint = activity.getString(R.string.clone_neutts_transcript_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = LINHAS_TRANSCRICAO
            if (inicial.isNotEmpty()) setText(inicial)
        }
    }
    val conteudo = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(PADDING_HORIZONTAL_DP), dp(PADDING_TOPO_DIALOGO_DP), dp(PADDING_HORIZONTAL_DP), 0)
        addView(TextView(activity).apply {
            text = activity.getString(dados.resResumo, dados.segundos)
            textSize = TAMANHO_AVISO_AUDIO_SP
        })
        addView(nome)
        if (campoTranscricao != null) {
            addView(TextView(activity).apply {
                setText(R.string.clone_neutts_transcript_label)
                setPadding(0, dp(PADDING_TOPO_CONTROLE_DP), 0, 0)
            })
            addView(campoTranscricao)
        }
        if (grupo != null) {
            addView(TextView(activity).apply {
                setText(R.string.clone_lang_label)
                setPadding(0, dp(PADDING_TOPO_CONTROLE_DP), 0, 0)
            })
            addView(grupo)
        }
    }
    val view: View = if (campoTranscricao != null) ScrollView(activity).apply { addView(conteudo) } else conteudo
    return FormularioCaptura(view, nome, grupo, campoTranscricao)
}

internal fun textoLimpoDoGuia(activity: AppCompatActivity, recurso: Int): String =
    TextoComMarcacao.analisar(activity.getString(recurso))
        .filter { it.tipo != TipoTrecho.DICA }
        .joinToString("") { it.texto }
        .replace(Regex("\\s+"), " ")
        .trim()

private fun criarGrupoIdiomas(activity: AppCompatActivity, padrao: String): RadioGroup {
    val idiomas = listOf(
        "pt-BR" to R.string.clone_lang_pt,
        "en-US" to R.string.clone_lang_en,
        "es-ES" to R.string.clone_lang_es,
    )
    return RadioGroup(activity).apply {
        orientation = RadioGroup.VERTICAL
        idiomas.forEach { (tag, res) ->
            addView(RadioButton(activity).apply {
                id = View.generateViewId()
                setText(res)
                this.tag = tag
                isChecked = tag == padrao
            })
        }
    }
}

internal data class DialogoProgressoDownload(
    val dialogo: AlertDialog,
    val barra: ProgressBar,
    val texto: TextView,
)

internal fun criarDialogoProgressoDownload(
    activity: AppCompatActivity,
    dialogos: DialogosAbertos,
): DialogoProgressoDownload {
    val dp = { valor: Int -> (valor * activity.resources.displayMetrics.density).toInt() }
    val barra = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = PROGRESSO_MAX
    }
    val texto = TextView(activity).apply { setText(R.string.clone_downloading) }
    val conteudo = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(PADDING_HORIZONTAL_DP), dp(PADDING_TOPO_PROGRESSO_DP), dp(PADDING_HORIZONTAL_DP), 0)
        addView(texto)
        addView(barra)
    }
    val dialogo = dialogos.mostrar(
        AlertDialog.Builder(activity)
            .setTitle(R.string.clone_downloading_title)
            .setView(conteudo)
            .setCancelable(false)
    )
    return DialogoProgressoDownload(dialogo, barra, texto)
}

/** Fluxo de preparo, download do encoder e criação de voz clonada `.mtv` no NeuTTS Mini 1. */
internal class NeuTtsCloneHelper(
    private val activity: AppCompatActivity,
    private val dialogos: DialogosAbertos,
    private val rascunho: () -> File,
    private val aoMudar: () -> Unit,
    private val aoConcluir: (String) -> Unit,
) {
    fun preparar(aoPronto: () -> Unit) {
        NeuTtsSetupDialog.mostrar(
            activity = activity,
            incluirEncoder = true,
            aoProntoParaBaixar = { baixarComEncoder(aoPronto) },
            aoImportarPronto = aoPronto,
        )
    }

    fun criar(
        nome: String,
        idioma: String,
        transcricao: String,
        comAguarde: suspend (Int, suspend () -> Result<NeuTtsCustomVoices.ResultadoCriacao>) ->
            Result<NeuTtsCustomVoices.ResultadoCriacao>,
    ) {
        activity.lifecycleScope.launch {
            val resultado = comAguarde(R.string.clone_aguarde_criando) {
                runCatching { NeuTtsCustomVoices.create(activity, nome, transcricao, idioma, rascunho()) }
            }
            rascunho().delete()
            val criado = resultado.getOrNull()
            if (criado == null) {
                Log.w("NeuTtsCloneHelper", "Falha ao criar voz NeuTTS", resultado.exceptionOrNull())
                Toast.makeText(activity, R.string.clone_audio_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            withContext(Dispatchers.IO) { NeuTtsCustomVoiceCatalog.registrarTodas(activity) }
            aoMudar()
            val avisos = NeuTtsCustomVoices.descreverAvisos(criado.avisosBitmask)
            if (avisos.isNotEmpty()) {
                dialogos.mostrar(
                    AlertDialog.Builder(activity)
                        .setTitle(R.string.clone_quality_title)
                        .setMessage(avisos.joinToString("\n") { "• $it" })
                        .setPositiveButton(android.R.string.ok) { _, _ -> aoConcluir(criado.voice.id) }
                )
            } else {
                aoConcluir(criado.voice.id)
            }
        }
    }

    private fun baixarComEncoder(aoPronto: () -> Unit) {
        val ui = criarDialogoProgressoDownload(activity, dialogos)
        activity.lifecycleScope.launch {
            val erro = try {
                runCatching {
                    val appCtx = activity.applicationContext
                    val progresso: (Float) -> Unit = { pct ->
                        activity.runOnUiThread {
                            ui.barra.progress = (pct * PROGRESSO_MAX).toInt().coerceIn(0, PROGRESSO_MAX)
                        }
                    }
                    if (!NeuTtsModelManager.isModeloBasePronto(appCtx)) {
                        NeuTtsModelManager.download(appCtx, incluirEncoder = true, progresso = progresso)
                    } else {
                        NeuTtsModelManager.downloadEncoder(appCtx, progresso = progresso)
                    }
                }.onFailure { if (it is CancellationException) throw it }.exceptionOrNull()
            } finally {
                ui.dialogo.dismiss()
            }
            if (erro == null) {
                aoPronto()
            } else {
                Log.w("NeuTtsCloneHelper", "Falha ao baixar NeuTTS/encoder", erro)
                Toast.makeText(
                    activity,
                    activity.getString(R.string.clone_download_failed, activity.getString(mensagemDeErro(erro))),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}
