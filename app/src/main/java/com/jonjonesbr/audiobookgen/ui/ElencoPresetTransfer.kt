package com.jonjonesbr.audiobookgen.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.DetectedSpeaker
import com.jonjonesbr.audiobookgen.domain.EntradaPresetElenco
import com.jonjonesbr.audiobookgen.domain.PresetElencoJson
import com.jonjonesbr.audiobookgen.domain.ResultadoImportacaoPreset
import com.jonjonesbr.audiobookgen.tts.AndroidTtsEngineCache
import com.jonjonesbr.audiobookgen.tts.AndroidVoiceId
import com.jonjonesbr.audiobookgen.util.LimiteDeLeituraExcedido
import com.jonjonesbr.audiobookgen.util.VoiceOption
import com.jonjonesbr.audiobookgen.util.lerTextoComLimite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.WeakHashMap

/**
 * Fluxo SAF para exportar e importar presets leves de elenco em JSON.
 * Registra os launchers no `onCreate` (via [BasePlayerActivity]) para sobreviver a recriação da Activity.
 */
internal object ElencoPresetTransfer {
    private const val LIMITE_PRESET_BYTES = 512L * 1024L
    private const val NOME_PADRAO = "lylyreader_elenco.json"
    private const val MAX_SLUG = 40
    private val TIPOS_JSON = arrayOf("application/json", "text/plain", "application/octet-stream")
    private val NAO_ALFANUM = Regex("[^a-z0-9]+")

    private class PedidoImportacao(
        val speakersAtuais: List<DetectedSpeaker>,
        val vozesBase: suspend () -> List<VoiceOption>,
        val vozPronta: (VoiceOption) -> Boolean,
        val aoAplicar: (ResultadoImportacaoPreset) -> Unit
    )

    private class RetornosDePreset(
        val importar: ActivityResultLauncher<Array<String>>,
        val exportar: ActivityResultLauncher<String>
    ) {
        var jsonParaExportar: String? = null
        var pedidoImportacao: PedidoImportacao? = null
    }

    private val retornos = WeakHashMap<AppCompatActivity, RetornosDePreset>()

    fun prepararRetornos(activity: AppCompatActivity) {
        val importar = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val registro = retornos[activity]
            val pedido = registro?.pedidoImportacao
            registro?.pedidoImportacao = null
            if (pedido != null) tratarImportacao(activity, uri, pedido)
        }
        val exportar = activity.registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/json")
        ) { uri ->
            val registro = retornos[activity]
            val json = registro?.jsonParaExportar
            registro?.jsonParaExportar = null
            if (json != null) tratarExportacao(activity, uri, json)
        }
        retornos[activity] = RetornosDePreset(importar, exportar)
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                retornos.remove(activity)
            }
        })
    }

    fun exportar(activity: AppCompatActivity, speakers: List<DetectedSpeaker>, nomeBase: String) {
        if (!PresetElencoJson.temConfiguracaoExportavel(speakers)) {
            Toast.makeText(activity, R.string.elenco_preset_vazio, Toast.LENGTH_LONG).show()
            return
        }
        val json = PresetElencoJson.exportar(speakers)
        val nomeArquivo = sugerirNomeArquivo(nomeBase)
        val registro = retornos[activity]
        if (registro != null) {
            registro.jsonParaExportar = json
            registro.exportar.launch(nomeArquivo)
        } else {
            val chave = "elenco_export_${System.nanoTime()}"
            lateinit var launcher: ActivityResultLauncher<String>
            launcher = activity.activityResultRegistry.register(
                chave,
                ActivityResultContracts.CreateDocument("application/json")
            ) { uri ->
                launcher.unregister()
                tratarExportacao(activity, uri, json)
            }
            launcher.launch(nomeArquivo)
        }
    }

    fun importar(
        activity: AppCompatActivity,
        speakersAtuais: List<DetectedSpeaker>,
        vozesBase: suspend () -> List<VoiceOption>,
        vozPronta: (VoiceOption) -> Boolean,
        aoAplicar: (ResultadoImportacaoPreset) -> Unit
    ) {
        val pedido = PedidoImportacao(speakersAtuais, vozesBase, vozPronta, aoAplicar)
        val registro = retornos[activity]
        if (registro != null) {
            registro.pedidoImportacao = pedido
            registro.importar.launch(TIPOS_JSON)
        } else {
            val chave = "elenco_import_${System.nanoTime()}"
            lateinit var launcher: ActivityResultLauncher<Array<String>>
            launcher = activity.activityResultRegistry.register(
                chave,
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                launcher.unregister()
                tratarImportacao(activity, uri, pedido)
            }
            launcher.launch(TIPOS_JSON)
        }
    }

    private fun tratarExportacao(activity: AppCompatActivity, uri: Uri?, json: String) {
        if (uri == null) return
        activity.lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    activity.contentResolver.openOutputStream(uri)?.use {
                        it.write(json.toByteArray(Charsets.UTF_8))
                    } != null
                }.getOrDefault(false)
            }
            val msg = if (ok) R.string.elenco_preset_exportado else R.string.elenco_preset_erro_exportar
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun tratarImportacao(activity: AppCompatActivity, uri: Uri?, pedido: PedidoImportacao) {
        if (uri == null) return
        activity.lifecycleScope.launch {
            val resultado = withContext(Dispatchers.IO) {
                runCatching {
                    val texto = activity.contentResolver.openInputStream(uri)
                        ?.lerTextoComLimite(LIMITE_PRESET_BYTES) ?: error("URI indisponível")
                    val entradas = PresetElencoJson.ler(texto).getOrThrow()
                    val disponiveis = resolverVozesDisponiveis(activity, entradas, pedido)
                    PresetElencoJson.aplicar(entradas, pedido.speakersAtuais) { it in disponiveis }
                }
            }
            val aplicado = resultado.getOrElse { erro ->
                val aviso = if (erro is LimiteDeLeituraExcedido) {
                    R.string.elenco_preset_grande
                } else {
                    R.string.elenco_preset_invalido
                }
                Toast.makeText(activity, aviso, Toast.LENGTH_LONG).show()
                return@launch
            }
            if (aplicado.aplicados > 0) {
                pedido.aoAplicar(aplicado)
            }
            exibirFeedbackImportacao(activity, aplicado)
        }
    }

    private suspend fun resolverVozesDisponiveis(
        activity: AppCompatActivity,
        entradas: List<EntradaPresetElenco>,
        pedido: PedidoImportacao
    ): Set<String> {
        val prontas = pedido.vozesBase().filter(pedido.vozPronta).mapTo(mutableSetOf()) { it.id }
        val pacotesAndroid = entradas.mapNotNull { it.voz }
            .mapNotNull { AndroidVoiceId.decode(it)?.first }
            .toSet()
        for (pkg in pacotesAndroid) {
            AndroidTtsEngineCache.listVoices(activity.applicationContext, pkg)
                .filter { !it.precisaBaixarNoSistema }
                .mapTo(prontas) { it.id }
        }
        return prontas
    }

    private fun exibirFeedbackImportacao(activity: AppCompatActivity, resultado: ResultadoImportacaoPreset) {
        when {
            resultado.vozesIgnoradas.isNotEmpty() -> {
                val lista = resultado.vozesIgnoradas.joinToString("\n• ", prefix = "• ")
                AlertDialog.Builder(activity)
                    .setTitle(R.string.elenco_preset_aviso_vozes_titulo)
                    .setMessage(
                        activity.getString(R.string.elenco_preset_aviso_vozes_msg, resultado.aplicados, lista)
                    )
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
            resultado.aplicados > 0 -> {
                Toast.makeText(
                    activity,
                    activity.getString(R.string.elenco_preset_importado, resultado.aplicados),
                    Toast.LENGTH_LONG
                ).show()
            }
            else -> {
                Toast.makeText(activity, R.string.elenco_preset_sem_correspondencia, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun sugerirNomeArquivo(nomeBase: String): String {
        val slug = PresetElencoJson.normalizarChave(nomeBase)
            .replace(NAO_ALFANUM, "_")
            .trim('_')
            .take(MAX_SLUG)
            .lowercase(Locale.ROOT)
        return if (slug.isEmpty()) NOME_PADRAO else "elenco_$slug.json"
    }
}
