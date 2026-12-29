package com.jonjonesbr.audiobookgen.ui

import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.PersonagensDoLivro
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.DetectedSpeaker
import com.jonjonesbr.audiobookgen.domain.ExtractTextUseCase
import com.jonjonesbr.audiobookgen.domain.ExtractionResult
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.PerfilVozPersonagem
import com.jonjonesbr.audiobookgen.domain.PresetElencoJson
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionResult
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionStore
import com.jonjonesbr.audiobookgen.domain.SpeakerEditsStore
import com.jonjonesbr.audiobookgen.domain.SpeakerGender
import com.jonjonesbr.audiobookgen.domain.SpeakerGenderInferrer
import com.jonjonesbr.audiobookgen.domain.VozEPerfilSugerido
import com.jonjonesbr.audiobookgen.domain.primeiraFalaDoPersonagem
import com.jonjonesbr.audiobookgen.domain.sugerirElencoAutomaticoComPerfis
import com.jonjonesbr.audiobookgen.tts.AndroidTtsEngineCache
import com.jonjonesbr.audiobookgen.tts.AndroidVoiceId
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Gerencia o "Elenco do livro" diretamente na tela do Livro (sem obrigar a abrir o Leitor)
 * e liga o seletor de vozes dos personagens dentro do painel "Gerar audiobook".
 */
internal class LivroElencoController(
    private val activity: AppCompatActivity,
    private val appPrefs: AppPrefs,
    private val obterVozEMotor: () -> Pair<String, String>,
    private val obterPrevia: () -> PedidoDePreviaDoInicio
) {
    private val sheet = ElencoDoLivroSheet(activity)
    private val downloadFlow by lazy { VoiceDownloadFlow(activity) }
    private val store by lazy { SpeakerAttributionStore(PersonagensDoLivro.pasta(activity)) }
    private val editsStore by lazy { SpeakerEditsStore(PersonagensDoLivro.pasta(activity)) }
    private var cargaJob: Job? = null

    /** Liga o switch "Usar vozes dos personagens" e o botão "Elenco" no painel de gerar audiobook. */
    fun ligarNoPainelGerar(vista: View, livro: LivroBiblioteca, caminho: String) {
        val temVozes = store.temVozesAtribuidas(caminho)
        val layout = vista.findViewById<View>(R.id.layoutGerarPersonagens)
        val aviso = vista.findViewById<TextView>(R.id.tvGerarAvisoPersonagens)
        if (!temVozes) {
            layout.visibility = View.GONE
            aviso.visibility = View.GONE
            return
        }
        layout.visibility = View.VISIBLE
        aviso.visibility = View.VISIBLE
        val chave = vista.findViewById<MaterialSwitch>(R.id.swGerarVozesPersonagens)
        val ativoInicial = appPrefs.vozesPersonagensAtivas(caminho)
        chave.isChecked = ativoInicial
        atualizarTextoAvisoGerar(aviso, ativoInicial)
        chave.setOnCheckedChangeListener { _, ativo ->
            appPrefs.salvarVozesPersonagensAtivas(caminho, ativo)
            atualizarTextoAvisoGerar(aviso, ativo)
        }
        vista.findViewById<View>(R.id.btnGerarElenco).setOnClickListener {
            abrir(livro, caminho) {
                val agoraTem = store.temVozesAtribuidas(caminho)
                val agoraAtivo = appPrefs.vozesPersonagensAtivas(caminho)
                layout.visibility = if (agoraTem) View.VISIBLE else View.GONE
                aviso.visibility = if (agoraTem) View.VISIBLE else View.GONE
                chave.isChecked = agoraAtivo
                atualizarTextoAvisoGerar(aviso, agoraAtivo)
            }
        }
    }

    /** Carrega ou analisa os personagens do livro em IO e abre a folha de Elenco. */
    fun abrir(livro: LivroBiblioteca, caminho: String, aoAlterar: (() -> Unit)? = null) {
        if (caminho.isNotBlank()) {
            cargaJob?.cancel()
            cargaJob = activity.lifecycleScope.launch {
                val carregado = activity.comAguardeCarregamento(R.string.elenco_carregando) {
                    withContext(Dispatchers.IO) { carregarDados(caminho) }
                }
                if (!activity.isFinishing && !activity.isDestroyed) {
                    exibirResultadoCarga(livro, carregado, aoAlterar)
                }
            }
        }
    }

    private fun exibirResultadoCarga(
        livro: LivroBiblioteca,
        carregado: DadosElencoLivro?,
        aoAlterar: (() -> Unit)?
    ) {
        if (carregado == null || carregado.result.speakers.isEmpty()) {
            AlertDialog.Builder(activity)
                .setTitle(R.string.character_voices_title)
                .setMessage(R.string.character_voices_empty)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        } else {
            exibirFolha(livro, carregado, aoAlterar)
        }
    }

    private suspend fun carregarDados(caminho: String): DadosElencoLivro? {
        val extraido = ExtractTextUseCase(activity).invoke(caminho) as? ExtractionResult.Success ?: return null
        val textos = extraido.texto.paragrafos.map { it.texto }
        val capitulos = extraido.texto.capitulos
        val resultado = PersonagensDoLivro.carregarOuAnalisar(
            activity, caminho, textos, capitulos, textoLimpo = true
        )
        val edicoes = editsStore.load(caminho, textos)
        val generos = resultado.speakers.associate {
            it.id to (edicoes.genders[it.id] ?: SpeakerGenderInferrer.infer(it.name, textos))
        }
        return DadosElencoLivro(caminho, textos, capitulos, resultado, generos, edicoes.genders)
    }

    private fun exibirFolha(
        livro: LivroBiblioteca,
        dados: DadosElencoLivro,
        aoAlterar: (() -> Unit)?
    ) {
        val ativo = appPrefs.vozesPersonagensAtivas(dados.caminho)
        sheet.mostrar(
            config = ElencoSheetConfig(
                result = dados.result,
                generos = dados.generos,
                vozesAtivas = ativo,
                previa = obterPrevia(),
                rotuloBotaoSecundario = activity.getString(R.string.elenco_abrir_no_leitor)
            ),
            callbacks = ElencoSheetCallbacks(
                onAlternarAtivo = { novoAtivo ->
                    appPrefs.salvarVozesPersonagensAtivas(dados.caminho, novoAtivo)
                    aoAlterar?.invoke()
                    val msg = if (novoAtivo) {
                        R.string.character_voices_mode_cast_toast
                    } else {
                        R.string.character_voices_mode_narrator_only_toast
                    }
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                    exibirFolha(livro, dados, aoAlterar)
                },
                onAutoElenco = { aplicarAutoElenco(livro, dados, aoAlterar) },
                onClicarPersonagem = { speaker -> abrirSeletorVoz(livro, dados, speaker, aoAlterar) },
                onBotaoSecundario = {
                    AcoesDoLivro.abrirNoLeitor(
                        activity, livro, continuar = false, acaoInicial = ReaderActivity.ACAO_INICIAL_PERSONAGENS
                    )
                },
                onExportarPreset = {
                    ElencoPresetTransfer.exportar(activity, dados.result.speakers, livro.titulo)
                },
                onImportarPreset = {
                    val (vozNarrador, motorSalvo) = obterVozEMotor()
                    val motor = VoiceCatalog.effectiveEngine(vozNarrador, motorSalvo)
                    ElencoPresetTransfer.importar(
                        activity = activity,
                        speakersAtuais = dados.result.speakers,
                        vozesBase = { listarVozesParaElenco(activity, vozNarrador, motor) },
                        vozPronta = { vozProntaParaElenco(activity, it) },
                        aoAplicar = { resultado ->
                            val alteracoes = PresetElencoJson.alteracoesAplicadas(
                                dados.result.speakers,
                                resultado.speakersAtualizados
                            )
                            if (alteracoes.isNotEmpty()) {
                                salvarVozes(livro, dados, alteracoes, aoAlterar, exibirToast = false)
                            }
                        }
                    )
                }
            )
        )
    }

    private fun aplicarAutoElenco(
        livro: LivroBiblioteca,
        dados: DadosElencoLivro,
        aoAlterar: (() -> Unit)?
    ) {
        val (vozNarrador, motorSalvo) = obterVozEMotor()
        val motor = VoiceCatalog.effectiveEngine(vozNarrador, motorSalvo)
        activity.lifecycleScope.launch {
            val mapa = withContext(Dispatchers.IO) {
                val candidatas = listarVozesParaElenco(activity, vozNarrador, motor)
                val idioma = (candidatas.firstOrNull { it.id == vozNarrador } ?: VoiceCatalog.findAny(vozNarrador))
                    ?.language
                sugerirElencoAutomaticoComPerfis(
                    speakers = dados.result.speakers,
                    genders = dados.generos,
                    candidates = candidatas,
                    narratorVoiceId = vozNarrador,
                    narratorLanguage = idioma,
                    narratorEngine = motor,
                    isReady = { vozProntaParaElenco(activity, it) }
                )
            }
            if (mapa.isEmpty()) {
                Toast.makeText(activity, R.string.character_voices_suggest_none, Toast.LENGTH_LONG).show()
                exibirFolha(livro, dados, aoAlterar)
            } else {
                salvarVozes(livro, dados, mapa, aoAlterar)
            }
        }
    }

    private fun abrirSeletorVoz(
        livro: LivroBiblioteca,
        dados: DadosElencoLivro,
        speaker: DetectedSpeaker,
        aoAlterar: (() -> Unit)?
    ) {
        val opcoes = arrayOf(
            activity.getString(R.string.character_voice_choose),
            activity.getString(R.string.elenco_personalizar_voz),
            activity.getString(R.string.elenco_definir_genero),
            activity.getString(R.string.character_voice_use_narrator)
        )
        val (vozNarrador, motorSalvo) = obterVozEMotor()
        val motor = VoiceCatalog.effectiveEngine(vozNarrador, motorSalvo)
        AlertDialog.Builder(activity)
            .setTitle(speaker.name)
            .setItems(opcoes) { _, which ->
                when (which) {
                    0 -> abrirBottomSheetVoz(livro, dados, speaker, aoAlterar)
                    1 -> PersonalizarVozPersonagemDialog.mostrar(
                        activity = activity,
                        pedido = PedidoPersonalizarVoz(
                            nomePersonagem = speaker.name,
                            speakerId = speaker.id,
                            voiceId = speaker.voiceId?.takeIf { it.isNotBlank() } ?: vozNarrador,
                            fallbackEngine = motor,
                            falaExemplo = primeiraFalaDoPersonagem(dados.result, speaker.id) ?: speaker.name,
                            perfilInicial = speaker.voiceProfile
                        ),
                        onSalvar = { novoPerfil ->
                            val vozBase = speaker.voiceId?.takeIf { it.isNotBlank() } ?: vozNarrador
                            salvarVozes(
                                livro, dados, mapOf(speaker.id to VozEPerfilSugerido(vozBase, novoPerfil)), aoAlterar
                            )
                        },
                        onCancelar = { exibirFolha(livro, dados, aoAlterar) }
                    )
                    2 -> PersonalizarVozPersonagemDialog.mostrarSeletorGenero(
                        activity = activity,
                        nomePersonagem = speaker.name,
                        generoManualAtual = dados.generosManuais[speaker.id],
                        onEscolher = { novoGenero ->
                            atualizarGeneroManual(livro, dados, speaker, novoGenero, aoAlterar)
                        },
                        onCancelar = { exibirFolha(livro, dados, aoAlterar) }
                    )
                    else -> salvarVozes(livro, dados, mapOf(speaker.id to null), aoAlterar)
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> exibirFolha(livro, dados, aoAlterar) }
            .show()
    }

    private fun atualizarGeneroManual(
        livro: LivroBiblioteca,
        dados: DadosElencoLivro,
        speaker: DetectedSpeaker,
        novoGenero: SpeakerGender?,
        aoAlterar: (() -> Unit)?
    ) {
        activity.lifecycleScope.launch {
            val novosManuais = withContext(Dispatchers.IO) {
                val atual = editsStore.load(dados.caminho, dados.textos)
                val editado = atual.withGender(speaker.id, novoGenero)
                editsStore.save(dados.caminho, dados.textos, editado)
                editado.genders
            }
            val generoEfetivo = novoGenero ?: withContext(Dispatchers.IO) {
                SpeakerGenderInferrer.infer(speaker.name, dados.textos)
            }
            val novosGeneros = dados.generos + (speaker.id to generoEfetivo)
            exibirFolha(livro, dados.copy(generos = novosGeneros, generosManuais = novosManuais), aoAlterar)
        }
    }

    private fun abrirBottomSheetVoz(
        livro: LivroBiblioteca,
        dados: DadosElencoLivro,
        speaker: DetectedSpeaker,
        aoAlterar: (() -> Unit)?
    ) {
        val (vozNarrador, motorSalvo) = obterVozEMotor()
        val motor = VoiceCatalog.effectiveEngine(vozNarrador, motorSalvo)
        activity.lifecycleScope.launch {
            val vozes = activity.comAguardeCarregamento(R.string.toast_carregando_vozes_android) {
                withContext(Dispatchers.IO) { listarVozesParaElenco(activity, vozNarrador, motor) }
            }
            if (vozes.isNotEmpty() && !activity.supportFragmentManager.isStateSaved) {
                VoiceBottomSheet().apply {
                    configure(
                        voices = vozes,
                        selectedVoiceId = speaker.voiceId ?: vozNarrador,
                        onVoiceSelected = { voz ->
                            downloadFlow.verificarEBaixarSeNecessario(voz) {
                                salvarVozes(
                                    livro,
                                    dados,
                                    mapOf(speaker.id to VozEPerfilSugerido(voz.id, speaker.voiceProfile)),
                                    aoAlterar
                                )
                            }
                        },
                        restorable = false
                    )
                }.show(activity.supportFragmentManager, "livro_speaker_voice_${speaker.id}")
            }
        }
    }

    private fun salvarVozes(
        livro: LivroBiblioteca,
        dados: DadosElencoLivro,
        alteracoes: Map<String, VozEPerfilSugerido?>,
        aoAlterar: (() -> Unit)?,
        exibirToast: Boolean = true
    ) {
        val atualizado = dados.result.copy(
            speakers = dados.result.speakers.map {
                if (it.id in alteracoes) {
                    val alt = alteracoes[it.id]
                    it.copy(voiceId = alt?.voiceId, voiceProfile = alt?.voiceProfile)
                } else {
                    it
                }
            }
        )
        store.save(dados.caminho, dados.textos, atualizado, dados.capitulos)
        if (alteracoes.values.any { it != null && (it.voiceId.isNotBlank() || it.voiceProfile?.ativo == true) }) {
            appPrefs.salvarVozesPersonagensAtivas(dados.caminho, true)
        }
        aoAlterar?.invoke()
        if (exibirToast) Toast.makeText(activity, R.string.character_voice_saved, Toast.LENGTH_SHORT).show()
        exibirFolha(livro, dados.copy(result = atualizado), aoAlterar)
    }
}

private data class DadosElencoLivro(
    val caminho: String,
    val textos: List<String>,
    val capitulos: List<Capitulo>,
    val result: SpeakerAttributionResult,
    val generos: Map<String, SpeakerGender>,
    val generosManuais: Map<String, SpeakerGender> = emptyMap()
)

private fun atualizarTextoAvisoGerar(aviso: TextView, ativo: Boolean) {
    aviso.setText(if (ativo) R.string.gerar_aviso_personagens else R.string.gerar_aviso_so_narrador)
}

private suspend fun listarVozesParaElenco(
    activity: AppCompatActivity,
    narratorVoice: String,
    engine: String
): List<VoiceOption> {
    val doNarradorAndroid = if (engine == "android") {
        val pkg = AndroidVoiceId.decode(narratorVoice)?.first
        if (pkg == null) emptyList() else AndroidTtsEngineCache.listVoices(activity, pkg)
    } else {
        emptyList()
    }
    return VoiceCatalog.vozesVisiveis(VoiceCatalog.forVoiceSelection(), activity) + doNarradorAndroid
}

private fun vozProntaParaElenco(activity: AppCompatActivity, voz: VoiceOption): Boolean = when (voz.engine) {
    "gemini" -> SecurePreferences.getGeminiKeys(activity).isNotBlank()
    "elevenlabs" -> !SecurePreferences.getElevenLabsKey(activity).isNullOrBlank()
    "openai" -> com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine
        .estaConfigurado(com.jonjonesbr.audiobookgen.data.AppPrefs(activity).openAiTtsUrl)
    "azure" -> com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsEngine.estaConfigurado(
        SecurePreferences.getAzureSpeechKey(activity),
        com.jonjonesbr.audiobookgen.data.AppPrefs(activity).azureSpeechRegion
    )
    else -> VoiceCatalog.modeloProntoParaVoz(voz.id, activity)
}
