package com.jonjonesbr.audiobookgen.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.ErroEstiloSupertonic
import com.jonjonesbr.audiobookgen.tts.EstiloSupertonicInvalidoException
import com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager
import com.jonjonesbr.audiobookgen.tts.SupertonicCustomStyleCatalog
import com.jonjonesbr.audiobookgen.tts.SupertonicCustomStyleValidator
import com.jonjonesbr.audiobookgen.tts.SupertonicCustomStyles
import com.jonjonesbr.audiobookgen.util.mostrarErro
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Fluxo de importação, renomeação e validação de estilos JSON personalizados do Supertonic 3.
 * Mantém a leitura e a validação fora da thread principal e usa [DialogosAbertos] contra WindowLeaked.
 */
class ImportarEstiloSupertonicFlow(
    private val activity: AppCompatActivity,
    private val abrirSeletorJson: () -> Unit,
    private val aoMudar: () -> Unit
) {
    private val dialogos = DialogosAbertos(activity)
    private fun AlertDialog.Builder.exibir(): AlertDialog = dialogos.mostrar(this)

    fun mostrarAvisoLicencaEImportar() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.st3_estilo_licenca_titulo)
            .setMessage(R.string.st3_estilo_licenca_msg)
            .setPositiveButton(R.string.btn_continuar) { _, _ ->
                try {
                    abrirSeletorJson()
                } catch (e: ActivityNotFoundException) {
                    Log.w(TAG, "Seletor de arquivo indisponível para estilo JSON", e)
                    Toast.makeText(activity, R.string.toast_erro_importar_voz, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    fun processarUri(uri: Uri) {
        val ctx = activity.applicationContext
        activity.lifecycleScope.launch {
            val resultado = withContext(Dispatchers.IO) { lerEValidar(ctx, uri) }
            resultado.onSuccess { (nomeSugerido, json) ->
                pedirDetalhesESalvar(nomeSugerido, json)
            }.onFailure { erro ->
                val res = when ((erro as? EstiloSupertonicInvalidoException)?.motivo) {
                    ErroEstiloSupertonic.ARQUIVO_GRANDE -> R.string.st3_estilo_erro_tamanho
                    ErroEstiloSupertonic.JSON_INVALIDO -> R.string.st3_estilo_erro_json
                    ErroEstiloSupertonic.CAMPO_AUSENTE -> R.string.st3_estilo_erro_campo
                    ErroEstiloSupertonic.TIPO_INVALIDO -> R.string.st3_estilo_erro_tipo
                    ErroEstiloSupertonic.DIMENSAO_INVALIDA -> R.string.st3_estilo_erro_dimensao
                    ErroEstiloSupertonic.VALOR_INVALIDO -> R.string.st3_estilo_erro_valor
                    null -> R.string.st3_estilo_erro_leitura
                }
                activity.mostrarErro(res)
            }
        }
    }

    fun renomear(estilo: SupertonicCustomStyles.Style) {
        val campo = EditText(activity).apply {
            setText(estilo.name)
            setSelection(text.length)
            hint = activity.getString(R.string.st3_estilo_nome_hint)
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PADDING_H, PADDING_V, PADDING_H, PADDING_V / 2)
            addView(campo)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.clone_rename)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val novoNome = campo.text.toString().trim()
                if (novoNome.isNotEmpty()) {
                    activity.lifecycleScope.launch {
                        val ctx = activity.applicationContext
                        val resultado = withContext(Dispatchers.IO) {
                            runCatching {
                                SupertonicCustomStyles.rename(ctx, estilo.id, novoNome)
                                SupertonicCustomStyleCatalog.registrarTodas(ctx)
                            }
                        }
                        resultado.onSuccess {
                            aoMudar()
                        }.onFailure { erro ->
                            Log.w(TAG, "Erro ao renomear estilo Supertonic 3", erro)
                            val res = if (erro is IllegalStateException) {
                                R.string.st3_estilo_erro_indice
                            } else {
                                R.string.st3_estilo_erro_leitura
                            }
                            activity.mostrarErro(res)
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    private fun pedirDetalhesESalvar(nomeSugerido: String, json: String) {
        val campoNome = EditText(activity).apply {
            setText(nomeSugerido)
            setSelection(text.length)
            hint = activity.getString(R.string.st3_estilo_nome_hint)
        }
        val rbPt = RadioButton(activity).apply {
            id = android.view.View.generateViewId()
            setText(R.string.st3_estilo_idioma_pt)
        }
        val rbMulti = RadioButton(activity).apply {
            id = android.view.View.generateViewId()
            setText(R.string.st3_estilo_idioma_multi)
        }
        val grupoIdioma = RadioGroup(activity).apply {
            addView(rbPt)
            addView(rbMulti)
            check(rbPt.id)
        }
        val rbFem = RadioButton(activity).apply {
            id = android.view.View.generateViewId()
            setText(R.string.voice_gender_female)
        }
        val rbMasc = RadioButton(activity).apply {
            id = android.view.View.generateViewId()
            setText(R.string.voice_gender_male)
        }
        val grupoGenero = RadioGroup(activity).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(rbFem)
            addView(rbMasc)
            check(rbFem.id)
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PADDING_H, PADDING_V, PADDING_H, PADDING_V / 2)
            addView(label(R.string.st3_estilo_nome_label))
            addView(campoNome)
            addView(label(R.string.st3_estilo_idioma_label))
            addView(grupoIdioma)
            addView(label(R.string.st3_estilo_genero_label))
            addView(grupoGenero)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.st3_estilo_importar_titulo)
            .setView(container)
            .setPositiveButton(R.string.st3_estilo_salvar) { _, _ ->
                val nome = campoNome.text.toString().trim().ifEmpty { nomeSugerido }
                val idioma = if (grupoIdioma.checkedRadioButtonId == rbMulti.id) {
                    SupertonicCustomStyles.LANG_MULTILINGUAL
                } else {
                    SupertonicCustomStyles.LANG_PT
                }
                val masculino = grupoGenero.checkedRadioButtonId == rbMasc.id
                salvar(nome, idioma, masculino, json)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    private fun salvar(nome: String, idioma: String, isMale: Boolean, json: String) {
        val ctx = activity.applicationContext
        activity.lifecycleScope.launch {
            val salvo = withContext(Dispatchers.IO) {
                runCatching {
                    SupertonicCustomStyles.add(ctx, nome, idioma, isMale, json).also {
                        SupertonicCustomStyleCatalog.registrarTodas(ctx)
                    }
                }
            }
            salvo.onSuccess { estilo ->
                val faltaV3 = withContext(Dispatchers.IO) { !SupertonicAssetManager.isV3Ready(ctx) }
                val msg = if (faltaV3) {
                    activity.getString(R.string.st3_estilo_importado_falta_v3, estilo.name)
                } else {
                    activity.getString(R.string.st3_estilo_importado_ok, estilo.name)
                }
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                aoMudar()
            }.onFailure { erro ->
                Log.w(TAG, "Erro ao salvar estilo Supertonic 3", erro)
                val res = if (erro is IllegalStateException) {
                    R.string.st3_estilo_erro_indice
                } else {
                    R.string.st3_estilo_erro_leitura
                }
                activity.mostrarErro(res)
            }
        }
    }

    private fun label(resId: Int) = TextView(activity).apply {
        setText(resId)
        setPadding(0, PADDING_V / 2, 0, 0)
    }

    private fun lerEValidar(context: Context, uri: Uri): Result<Pair<String, String>> = runCatching {
        val nomeBase = extrairNome(context, uri)
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Não foi possível abrir o arquivo selecionado.")
        val conteudo = input.use { stream ->
            val saida = ByteArrayOutputStream()
            val buf = ByteArray(BUFFER_SIZE)
            var total = 0
            while (true) {
                val lidos = stream.read(buf)
                if (lidos < 0) break
                total += lidos
                if (total > SupertonicCustomStyleValidator.MAX_BYTES) {
                    throw EstiloSupertonicInvalidoException(
                        ErroEstiloSupertonic.ARQUIVO_GRANDE,
                        "Arquivo excede o limite de ${SupertonicCustomStyleValidator.MAX_BYTES} bytes."
                    )
                }
                saida.write(buf, 0, lidos)
            }
            saida.toString(Charsets.UTF_8.name())
        }
        SupertonicCustomStyleValidator.validar(conteudo)
        nomeBase to conteudo
    }

    private fun extrairNome(context: Context, uri: Uri): String {
        val nome = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        val limpo = nome?.substringBeforeLast('.')?.trim().orEmpty()
        return limpo.ifEmpty { context.getString(R.string.st3_estilo_nome_padrao) }
    }

    companion object {
        private const val TAG = "ImportarEstiloST3"
        private const val BUFFER_SIZE = 8192
        private const val PADDING_H = 56
        private const val PADDING_V = 24
    }
}
