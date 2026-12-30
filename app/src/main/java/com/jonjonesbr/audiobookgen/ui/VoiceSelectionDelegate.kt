package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.Comparacao
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.AndroidTtsEngineCache
import com.jonjonesbr.audiobookgen.tts.AndroidTtsEngineDiscovery
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption
import com.jonjonesbr.audiobookgen.util.vozSemRede
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import java.util.Locale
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
) {

    private var obterCaminhoDoLivro: (() -> String?)? = null

    fun paraLivro(caminho: () -> String?) = apply { obterCaminhoDoLivro = caminho }

    private fun idiomaDaVoz(vozes: List<VoiceOption>, id: String): String? {
        if (obterCaminhoDoLivro == null) return null
        return vozes.firstOrNull { it.id == id }?.language ?: VoiceCatalog.findAny(id)?.language
    }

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
                    VoiceBottomSheet.ACTION_ANDROID -> abrirFluxoVozAndroid(ComparadorDeVozes.ler(result))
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
    private var trechoAtual: (() -> String?)? = null

    fun comTrecho(obter: () -> String?) = apply { trechoAtual = obter }

    private data class AmostraLivro(val idioma: String?, val trecho: String?)

    private fun amostraDoLivro(): AmostraLivro? {
        val caminho = obterCaminhoDoLivro?.invoke()
        val cache = com.jonjonesbr.audiobookgen.data.CacheDeTextoDoLivro
        val amostra = caminho?.let { cache.amostraBruta(activity, it) } ?: return null
        return AmostraLivro(
            com.jonjonesbr.audiobookgen.util.LanguageDetector.idiomaParaVoz(amostra),
            trechoParaComparar(amostra)
        )
    }

    private fun VoiceBottomSheet.configurarLivro(amostra: AmostraLivro?, idiomaVoz: String?, selecao: String? = null) {
        definirIdiomas(amostra?.idioma, idiomaVoz)
        if (restorable && obterCaminhoDoLivro != null) {
            val trecho = trechoInicialDaComparacao(selecao, { trechoAtual?.invoke() }, amostra?.trecho)
            requireArguments().putString(TRECHO_INICIAL, trecho)
            // Seleção explícita já entra fixada, com a revisão (e o aviso das vozes online) aberta.
            trechoParaComparar(selecao)?.let {
                requireArguments().putString(TRECHO_FIXO, it)
                requireArguments().putBoolean(REVISAR_TRECHO, true)
            }
        }
    }

    /** [selecao]: trecho marcado no texto ("Comparar vozes"); vale só para esta abertura. */
    fun abrirSeletorVozes(selecao: String? = null) {
        // Montar a lista lê arquivos e pode esperar a reidratação do catálogo (até 5 s): isso roda
        // fora da thread principal, com o aviso "Carregando vozes…" enquanto termina.
        if (abrindoSeletor) return
        abrindoSeletor = true
        activity.lifecycleScope.launch {
            val (combinedVoices, amostraLivro) = try {
                activity.comAguardeCarregamento(R.string.toast_carregando_vozes_android) {
                    withContext(Dispatchers.IO) {
                        VoiceCatalog.vozesVisiveis(VoiceCatalog.forVoiceSelection(), activity) to amostraDoLivro()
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
                    onVoiceSelected = { voice ->
                        voiceDownloadFlow.verificarEBaixarSeNecessario(voice) {
                            onVoiceSelected(voice)
                        }
                    },
                    onVoicePreview = onVoicePreview,
                    onVoiceStop = onVoiceStop,
                    onAndroidVoiceRequested = { abrirFluxoVozAndroid(comparador.comparacao) },
                    onCloneVoiceRequested = onCloneVoiceRequested,
                    restorable = restorable
                )
                configurarLivro(amostraLivro, idiomaDaVoz(combinedVoices, vozAtual), selecao)
            }.show(fm, "voice_bottom_sheet")
        }
    }

    /** Impede dois seletores abertos quando o usuário toca de novo enquanto a lista carrega. */
    private var abrindoSeletor = false

    /** Impede duas escolhas de voz do celular quando o botão do aviso "sem internet" é tocado duas vezes. */
    private var escolhendoVozDoAparelho = false

    /** Aviso "sem internet" da guiada: escolhe uma voz do celular que lê sem rede e retoma o parágrafo com ela. */
    fun usarVozDoAparelho() {
        if (escolhendoVozDoAparelho) return
        escolhendoVozDoAparelho = true
        activity.lifecycleScope.launch {
            try {
                val engines = withContext(Dispatchers.IO) { AndroidTtsEngineDiscovery.listEngines(activity) }
                if (engines.isEmpty()) {
                    avisarSemMotorDeVoz(activity)
                    return@launch
                }
                // Só o idioma do livro (o do app apenas se o do livro não for conhecido): sem voz nele, abre o seletor.
                val vozes = mutableListOf<VoiceOption>()
                for (engine in engines) vozes += AndroidTtsEngineCache.listVoices(activity, engine.packageName)
                val idiomaDoLivro = withContext(Dispatchers.IO) { amostraDoLivro()?.idioma }
                val idioma = idiomaDoLivro?.takeIf { it.isNotBlank() } ?: Locale.getDefault().toLanguageTag()
                val escolhida = vozSemRede(vozes, listOf(idioma))
                if (escolhida == null) {
                    Toast.makeText(activity, R.string.guiada_sem_rede_nenhuma_voz, Toast.LENGTH_LONG).show()
                    abrirSeletorVozes()
                    return@launch
                }
                onVoiceSelected(escolhida)
                if (escolhida.isGenerico) VozGenericaAvisoDialog.mostrarSeNecessario(activity)
            } finally {
                escolhendoVozDoAparelho = false
            }
        }
    }

    private fun abrirFluxoVozAndroid(comparacao: Comparacao?) {
        val engines = AndroidTtsEngineDiscovery.listEngines(activity)
        if (engines.isEmpty()) {
            avisarSemMotorDeVoz(activity)
            return
        }
        if (engines.size == 1) {
            carregarVozesAndroid(engines[0].packageName, comparacao)
        } else {
            activity.mostrarDialogo(AlertDialog.Builder(activity)
                .setTitle(R.string.dialogo_escolher_motor_titulo)
                .setItems(engines.map { it.label }.toTypedArray()) { _, which ->
                    carregarVozesAndroid(engines[which].packageName, comparacao)
                })
        }
    }

    private fun carregarVozesAndroid(enginePackage: String, comparacao: Comparacao?) {
        val act = activity
        val fm = act.supportFragmentManager
        Toast.makeText(act, R.string.toast_carregando_vozes_android, Toast.LENGTH_SHORT).show()
        act.lifecycleScope.launch {
            val vozesAndroid = AndroidTtsEngineCache.listVoices(act, enginePackage)
            if (vozesAndroid.isEmpty()) {
                Toast.makeText(act, R.string.erro_nenhuma_voz_motor, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val amostraLivro = withContext(Dispatchers.IO) { amostraDoLivro() }
            if (fm.isStateSaved) return@launch
            val vozAtual = obterVozAtualId()
            VoiceBottomSheet().apply {
                configure(
                    voices = vozesAndroid,
                    selectedVoiceId = vozAtual,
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
                configurarLivro(amostraLivro, idiomaDaVoz(vozesAndroid, vozAtual))
                ComparadorDeVozes.gravar(requireArguments(), comparacao)
            }.show(fm, "voice_bottom_sheet_android")
        }
    }
}
