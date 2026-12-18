package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.AndroidTtsEngineCache
import com.jonjonesbr.audiobookgen.tts.AndroidTtsEngineDiscovery
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VoiceSelectionDelegate(
    private val activity: AppCompatActivity,
    private val onVoiceSelected: (VoiceOption) -> Unit,
    private val onVoicePreview: (VoiceOption, aoMudar: (FaseDaAmostra) -> Unit) -> Unit,
    /** Para a amostra em curso (o ■ da lista e o sheet fechar com voz ativa), rb-29. */
    private val onVoiceStop: () -> Unit,
    private val obterVozAtualId: () -> String,
    private val restorable: Boolean = true,
    private val onCloneVoiceRequested: (() -> Unit)? = null,
    private val obterCaminhoDoLivro: (() -> String?)? = null,
) {

    private val voiceDownloadFlow by lazy { VoiceDownloadFlow(activity) }

    init {
        if (restorable) {
            activity.supportFragmentManager.setFragmentResultListener(
                VoiceBottomSheet.RESULT_KEY, activity
            ) { _, result ->
                when (result.getString(VoiceBottomSheet.RESULT_ACTION)) {
                    VoiceBottomSheet.ACTION_SELECT -> VoiceBottomSheet
                        .voiceFromBundle(result.getBundle(VoiceBottomSheet.RESULT_VOICE))
                        ?.let(::selecionarVozRestaurada)
                    VoiceBottomSheet.ACTION_ANDROID -> abrirFluxoVozAndroid()
                    VoiceBottomSheet.ACTION_CLONE -> onCloneVoiceRequested?.invoke()
                    VoiceBottomSheet.ACTION_PREVIEW -> VoiceBottomSheet
                        .voiceFromBundle(result.getBundle(VoiceBottomSheet.RESULT_VOICE))
                        ?.let { voice ->
                            onVoicePreview(voice) { fase ->
                                activity.supportFragmentManager.setFragmentResult(
                                    VoiceBottomSheet.PREVIEW_STATE_KEY,
                                    Bundle().apply {
                                        putString(VoiceBottomSheet.RESULT_VOICE, voice.id)
                                        putString(VoiceBottomSheet.RESULT_FASE, fase.name)
                                    }
                                )
                            }
                        }
                    VoiceBottomSheet.ACTION_STOP_PREVIEW -> onVoiceStop()
                }
            }
        }
    }
    private fun selecionarVozRestaurada(voice: VoiceOption) {
        voiceDownloadFlow.verificarEBaixarSeNecessario(voice) {
            onVoiceSelected(voice)
            if (voice.engine == "android" && voice.isGenerico) {
                VozGenericaAvisoDialog.mostrarSeNecessario(activity)
            }
        }
    }

    // O texto bruto é preparado no cache. A leitura ocorre fora da UI.
    private fun idiomaDoLivro(): String? {
        val caminho = obterCaminhoDoLivro?.invoke() ?: return null
        val cache = com.jonjonesbr.audiobookgen.data.CacheDeTextoDoLivro
        val amostra = cache.amostraBruta(activity, caminho) ?: return null
        return com.jonjonesbr.audiobookgen.util.LanguageDetector.idiomaParaVoz(amostra)
    }

    fun abrirSeletorVozes() {
        // Montar a lista lê arquivos e pode esperar a reidratação do catálogo (até 5 s): isso roda
        // fora da thread principal, com o aviso "Carregando vozes…" enquanto termina.
        if (abrindoSeletor) return
        abrindoSeletor = true
        activity.lifecycleScope.launch {
            val (combinedVoices, idiomaLivro) = try {
                activity.comAguardeCarregamento(R.string.toast_carregando_vozes_android) {
                    withContext(Dispatchers.IO) {
                        VoiceCatalog.vozesVisiveis(VoiceCatalog.forVoiceSelection(), activity) to idiomaDoLivro()
                    }
                }
            } finally {
                abrindoSeletor = false
            }
            val fm = activity.supportFragmentManager
            if (fm.isStateSaved) return@launch
            val vozAtual = obterVozAtualId()
            VoiceBottomSheet().apply {
                configure(
                    voices = combinedVoices,
                    selectedVoiceId = vozAtual,
                    idiomaLivro = idiomaLivro,
                    idiomaVozDoLivro = if (obterCaminhoDoLivro != null) {
                        combinedVoices.firstOrNull { it.id == vozAtual }?.language ?: VoiceCatalog.findAny(vozAtual)?.language
                    } else null,
                    onVoiceSelected = { voice ->
                        voiceDownloadFlow.verificarEBaixarSeNecessario(voice) {
                            onVoiceSelected(voice)
                        }
                    },
                    onVoicePreview = onVoicePreview,
                    onVoiceStop = onVoiceStop,
                    onAndroidVoiceRequested = { abrirFluxoVozAndroid() },
                    onCloneVoiceRequested = onCloneVoiceRequested,
                    restorable = restorable
                )
            }.show(fm, "voice_bottom_sheet")
        }
    }

    /** Impede dois seletores abertos quando o usuário toca de novo enquanto a lista carrega. */
    private var abrindoSeletor = false

    fun abrirFluxoVozAndroid() {
        val engines = AndroidTtsEngineDiscovery.listEngines(activity)
        if (engines.isEmpty()) {
            Toast.makeText(activity, R.string.erro_nenhum_motor_tts, Toast.LENGTH_SHORT).show()
            return
        }
        if (engines.size == 1) {
            carregarVozesAndroid(engines[0].packageName)
        } else {
            activity.mostrarDialogo(AlertDialog.Builder(activity)
                .setTitle(R.string.dialogo_escolher_motor_titulo)
                .setItems(engines.map { it.label }.toTypedArray()) { _, which ->
                    carregarVozesAndroid(engines[which].packageName)
                })
        }
    }

    fun carregarVozesAndroid(enginePackage: String) {
        val act = activity
        val fm = act.supportFragmentManager
        Toast.makeText(act, R.string.toast_carregando_vozes_android, Toast.LENGTH_SHORT).show()
        act.lifecycleScope.launch {
            val vozesAndroid = AndroidTtsEngineCache.listVoices(act, enginePackage)
            if (vozesAndroid.isEmpty()) {
                Toast.makeText(act, R.string.erro_nenhuma_voz_motor, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val idiomaLivro = withContext(Dispatchers.IO) { idiomaDoLivro() }
            if (fm.isStateSaved) return@launch
            val vozAtual = obterVozAtualId()
            VoiceBottomSheet().apply {
                configure(
                    voices = vozesAndroid,
                    selectedVoiceId = vozAtual,
                    idiomaLivro = idiomaLivro,
                    idiomaVozDoLivro = if (obterCaminhoDoLivro != null) {
                        vozesAndroid.firstOrNull { it.id == vozAtual }?.language ?: VoiceCatalog.findAny(vozAtual)?.language
                    } else null,
                    onVoiceSelected = { voice ->
                        voiceDownloadFlow.verificarEBaixarSeNecessario(voice) {
                            onVoiceSelected(voice)
                            if (voice.isGenerico) VozGenericaAvisoDialog.mostrarSeNecessario(act)
                        }
                    },
                    onVoicePreview = onVoicePreview,
                    onVoiceStop = onVoiceStop,
                    restorable = restorable
                )
            }.show(fm, "voice_bottom_sheet_android")
        }
    }
}
