package com.jonjonesbr.audiobookgen.ui

import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleDiscovery
import com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine
import com.jonjonesbr.audiobookgen.tts.ResultadoTesteOpenAi
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Atalhos de configuração (OpenAI oficial / Servidor LAN) e botão "Testar conexão e puxar vozes"
 * da seção OpenAI-compatível em Ajustes.
 */
internal class AjustesOpenAiHelper(
    private val activity: AppCompatActivity,
    private val etUrl: EditText,
    private val etKey: EditText,
    private val etModel: EditText,
    private val etVoices: EditText
) {
    private val btnPresetOficial: Button = activity.findViewById(R.id.btnPresetOpenAiOficial)
    private val btnPresetLan: Button = activity.findViewById(R.id.btnPresetOpenAiLan)
    private val btnTestar: Button = activity.findViewById(R.id.btnTestarOpenAiConfig)
    private val tvStatus: TextView = activity.findViewById(R.id.tvOpenAiStatusTeste)

    fun configurar() {
        btnPresetOficial.setOnClickListener {
            val preset = OpenAiCompatibleDiscovery.PRESET_OPENAI
            etUrl.setText(preset.url)
            etModel.setText(preset.modelo)
            tvStatus.visibility = View.GONE
            if (etKey.text.toString().isBlank()) etKey.requestFocus()
        }
        btnPresetLan.setOnClickListener {
            val preset = OpenAiCompatibleDiscovery.PRESET_LAN
            etUrl.setText(preset.url)
            val modeloAtual = etModel.text.toString().trim()
            if (modeloAtual.isEmpty() || modeloAtual == OpenAiCompatibleTtsEngine.DEFAULT_MODEL) {
                etModel.setText(preset.modelo)
            }
            tvStatus.visibility = View.GONE
            etUrl.requestFocus()
            etUrl.setSelection(etUrl.text.length)
        }
        btnTestar.setOnClickListener { testarConexao() }
    }

    private fun testarConexao() {
        val url = etUrl.text.toString().trim()
        val chave = etKey.text.toString().trim()
        val validacao = OpenAiCompatibleTtsEngine.validarEndpoint(url)
        if (validacao.isFailure) {
            val erroRes = TtsErrorMapper.toUserMessageRes(validacao.exceptionOrNull()?.message.orEmpty())
            mostrarStatus(activity.getString(erroRes), erro = true)
            return
        }
        btnTestar.isEnabled = false
        mostrarStatus(activity.getString(R.string.openai_teste_em_andamento), erro = false)
        activity.lifecycleScope.launch {
            val resultado = withContext(Dispatchers.IO) {
                OpenAiCompatibleDiscovery.testarConexaoSync(url, chave)
            }
            btnTestar.isEnabled = true
            resultado.fold(
                onSuccess = ::aplicarSucesso,
                onFailure = { erro ->
                    val erroRes = TtsErrorMapper.toUserMessageRes(erro.message.orEmpty())
                    mostrarStatus(activity.getString(erroRes), erro = true)
                }
            )
        }
    }

    private fun aplicarSucesso(resultado: ResultadoTesteOpenAi) {
        if (resultado.vozes.isNotEmpty()) {
            val mescladas = OpenAiCompatibleDiscovery.mesclarVozesDescobertas(
                etVoices.text.toString(),
                resultado.vozes
            )
            etVoices.setText(mescladas)
        }
        if (etModel.text.toString().isBlank()) {
            OpenAiCompatibleDiscovery.sugerirModelo(resultado.modelos)?.let { etModel.setText(it) }
        }
        val mensagem = when {
            resultado.vozes.isNotEmpty() ->
                activity.getString(R.string.openai_teste_ok_vozes, resultado.vozes.size)
            resultado.modelos.isNotEmpty() ->
                activity.getString(R.string.openai_teste_ok_modelos, resultado.modelos.size)
            else ->
                activity.getString(R.string.openai_teste_ok_simples)
        }
        mostrarStatus(mensagem, erro = false)
    }

    private fun mostrarStatus(texto: String, erro: Boolean) {
        val corRes = if (erro) R.color.color_error else R.color.color_on_surface_muted
        tvStatus.setTextColor(ContextCompat.getColor(activity, corRes))
        tvStatus.text = texto
        tvStatus.visibility = View.VISIBLE
    }
}
