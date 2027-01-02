@file:Suppress("LargeClass")

package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.EstimativaDeGeracao
import com.jonjonesbr.audiobookgen.domain.RitmoMedidoMotor
import com.jonjonesbr.audiobookgen.tts.MossCustomVoices
import com.jonjonesbr.audiobookgen.tts.NeuTtsCustomVoices
import com.jonjonesbr.audiobookgen.tts.PhononVozes
import com.jonjonesbr.audiobookgen.tts.PocketCustomVoices
import com.jonjonesbr.audiobookgen.tts.SupertonicCustomStyles
import com.jonjonesbr.audiobookgen.tts.ZonosVozes
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import com.jonjonesbr.audiobookgen.util.OrdemDasVozes
import com.jonjonesbr.audiobookgen.util.PerfilRecomendacao
import com.jonjonesbr.audiobookgen.util.SecaoDaVoz
import com.jonjonesbr.audiobookgen.util.TextoDaListaDeVozes
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import com.jonjonesbr.audiobookgen.R
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.ChipGroup
import java.util.Locale

class VoiceBottomSheet : BottomSheetDialogFragment() {

    companion object {
        private const val PREVIEW_ICON_IDLE = "▶"
        private const val PREVIEW_ICON_STOP = "■"
        /** Payload do notifyItemChanged que redesenha só a amostra da linha (rb-29). */
        private const val PAYLOAD_AMOSTRA = "amostra"
        private const val MAX_HEIGHT_DP = 720
        // Valores de android.speech.tts.Voice.QUALITY_HIGH e QUALITY_NORMAL
        private const val QUALIDADE_ALTA = 400
        private const val QUALIDADE_NORMAL = 300
        private const val BYTES_POR_MB = 1_000_000L
        private const val TYPE_SECTION = 0
        private const val TYPE_VOICE = 1
        internal const val RESULT_KEY = "voice_bottom_sheet_result"
        /** Fase da amostra vinda do Leitor/LivroActivity pelo fragment result (rb-29). */
        internal const val PREVIEW_STATE_KEY = "voice_bottom_sheet_preview_state"
        internal const val RESULT_FASE = "fase"
        internal const val ARG_HAS_PREVIEW = "voice_sheet_has_preview"
        private const val ARG_VOICES = "voice_sheet_voices"
        private const val ARG_SELECTED_VOICE = "voice_sheet_selected_voice"
        private const val ARG_BOOK_LANGUAGE = "voice_sheet_book_language"
        private const val ARG_BOOK_VOICE_LANGUAGE = "voice_sheet_book_voice_language"
        private const val ARG_HAS_ANDROID_ACTION = "voice_sheet_has_android_action"
        private const val ARG_HAS_CLONE_ACTION = "voice_sheet_has_clone_action"
        private const val ARG_RESTORABLE = "voice_sheet_restorable"
        private const val STATE_FILTER = "voice_sheet_filter"
        private const val STATE_CATEGORY = "voice_sheet_category"
        private const val STATE_SELECTED_VOICE = "voice_sheet_selected_voice_state"
        private const val STATE_OTHER_LANGUAGES_EXPANDED = "voice_sheet_other_languages_expanded"
        private const val STATE_MORE_ENGINES_EXPANDED = "voice_sheet_more_engines_expanded"
        private const val SECTION_KEY_OTHER_LANGUAGES = "outras_idiomas"
        private const val SECTION_KEY_MORE_ENGINES = "mais_motores"
        internal const val RESULT_ACTION = "action"
        internal const val ACTION_SELECT = "select"
        internal const val ACTION_PREVIEW = "preview"
        internal const val ACTION_STOP_PREVIEW = "stop_preview"
        internal const val ACTION_ANDROID = "android_voices"
        internal const val ACTION_CLONE = "clone_voice"
        internal const val RESULT_VOICE = "voice"

        internal fun voiceToBundle(voice: VoiceOption) = Bundle().apply {
            putString("id", voice.id)
            putString("name", voice.name)
            putString("language", voice.language)
            putString("engine", voice.engine)
            putString("description", voice.description)
            putBoolean("male", voice.isMale)
            putBoolean("gender_known", voice.generoConhecido)
            putBoolean("generic", voice.isGenerico)
            putBoolean("needs_system_download", voice.precisaBaixarNoSistema)
            putBoolean("needs_internet", voice.precisaInternet)
            putInt("quality", voice.qualidade)
        }

        internal fun voiceFromBundle(bundle: Bundle?): VoiceOption? {
            bundle ?: return null
            return VoiceOption(
                id = bundle.getString("id") ?: return null,
                name = bundle.getString("name") ?: return null,
                language = bundle.getString("language") ?: return null,
                isMale = bundle.getBoolean("male"),
                engine = bundle.getString("engine") ?: return null,
                description = bundle.getString("description").orEmpty(),
                isGenerico = bundle.getBoolean("generic"),
                precisaBaixarNoSistema = bundle.getBoolean("needs_system_download"),
                generoConhecido = bundle.getBoolean("gender_known", true),
                precisaInternet = bundle.getBoolean("needs_internet"),
                qualidade = bundle.getInt("quality")
            )
        }
    }

    private var voices: List<VoiceOption> = emptyList()
    private var confirmacaoDeExclusao: AlertDialog? = null
    private var selectedVoiceId: String? = null
    /** Lidas uma vez ao abrir; a estrela atualiza esta cópia e a preferência. */
    private var favoritas: Set<String> = emptySet()
    private var onVoiceSelected: ((VoiceOption) -> Unit)? = null
    // aoMudar deve ser chamado pelo caller com a fase da amostra (rb-29): GERANDO, TOCANDO e, no fim (sozinha,
    // pelo ■ ou por falha), PARADA. É o que troca o ▶ / círculo / ■ da linha.
    private var onVoicePreview: ((VoiceOption, aoMudar: (FaseDaAmostra) -> Unit) -> Unit)? = null
    /** Para a amostra em curso: o ■ da linha ou o sheet fechar com uma voz ativa (rb-29). */
    private var onVoiceStop: (() -> Unit)? = null
    /** Única amostra da lista (a prévia é só uma por vez). Só o clique deste sheet inicia uma voz. */
    private var amostra = AmostraNaLista()
    private var adapterDasVozes: VoiceAdapter? = null
    private var onAndroidVoiceRequested: (() -> Unit)? = null
    private var onCloneVoiceRequested: (() -> Unit)? = null

    fun configure(
        voices: List<VoiceOption>,
        selectedVoiceId: String?,
        onVoiceSelected: (VoiceOption) -> Unit,
        onVoicePreview: ((VoiceOption, aoMudar: (FaseDaAmostra) -> Unit) -> Unit)? = null,
        onVoiceStop: (() -> Unit)? = null,
        onAndroidVoiceRequested: (() -> Unit)? = null,
        onCloneVoiceRequested: (() -> Unit)? = null,
        restorable: Boolean = true
    ) {
        this.voices = voices
        this.selectedVoiceId = selectedVoiceId
        this.onVoiceSelected = onVoiceSelected
        this.onVoicePreview = onVoicePreview
        this.onVoiceStop = onVoiceStop
        this.onAndroidVoiceRequested = onAndroidVoiceRequested
        this.onCloneVoiceRequested = onCloneVoiceRequested
        arguments = Bundle().apply {
            putParcelableArrayList(ARG_VOICES, ArrayList(voices.map(::voiceToBundle)))
            putString(ARG_SELECTED_VOICE, selectedVoiceId)
            putBoolean(ARG_HAS_ANDROID_ACTION, onAndroidVoiceRequested != null)
            putBoolean(ARG_HAS_CLONE_ACTION, onCloneVoiceRequested != null)
            putBoolean(ARG_HAS_PREVIEW, onVoicePreview != null)
            putBoolean(ARG_RESTORABLE, restorable)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (voices.isEmpty()) {
            @Suppress("DEPRECATION")
            val savedVoices = arguments?.getParcelableArrayList<Bundle>(ARG_VOICES).orEmpty()
            voices = savedVoices.mapNotNull(::voiceFromBundle)
        }
        selectedVoiceId = savedInstanceState?.getString(STATE_SELECTED_VOICE)
            ?: selectedVoiceId ?: arguments?.getString(ARG_SELECTED_VOICE)
        favoritas = AppPrefs(requireContext()).vozesFavoritas
    }

    private enum class FiltroCategoria { TODAS, PRONTAS, OFFLINE, ONLINE }

    private var filtroVozes = ""
    private var filtroCategoria = FiltroCategoria.TODAS
    private var outrasVozesExpandidas = false
    private var maisMotoresExpandidos = false
    private var tvVazio: TextView? = null

    internal val comparador = ComparadorDeVozes()

    override fun onSaveInstanceState(outState: Bundle) {
        comparador.salvar(outState)
        view?.findViewById<EditText>(R.id.etFiltroVozes)?.let { filtroVozes = it.text.toString() }
        outState.putString(STATE_FILTER, filtroVozes)
        outState.putString(STATE_CATEGORY, filtroCategoria.name)
        outState.putString(STATE_SELECTED_VOICE, selectedVoiceId)
        outState.putBoolean(STATE_OTHER_LANGUAGES_EXPANDED, outrasVozesExpandidas)
        outState.putBoolean(STATE_MORE_ENGINES_EXPANDED, maisMotoresExpandidos)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        val maxHeight = minOf(
            (resources.displayMetrics.heightPixels * 0.85f).toInt(),
            (MAX_HEIGHT_DP * resources.displayMetrics.density).toInt()
        )
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, maxHeight)
        val sheet = dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?: return
        BottomSheetBehavior.from(sheet).apply {
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
            peekHeight = maxHeight
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.bottom_sheet_vozes, container, false)

    // Prontidão de download por raiz de modelo (supertonic-m1…), calculada no
    // máximo UMA vez por abertura do sheet. Antes, cada bind de item instanciava um
    // OnnxModelManager e fazia stat de ~16 arquivos na main thread — com 15 vozes offline
    // na lista, eram ~200 stats por abertura/rolagem.
    private val prontidaoPorModelo = mutableMapOf<String, Boolean>()
    private var estimativaRitmo: EstimativaDeGeracao = EstimativaDeGeracao(emptyMap())

    // Prontidão pré-carregada em Dispatchers.IO: nunca faz stat de arquivos na main thread.
    // Enquanto a checagem assíncrona não termina, só vozes de nuvem (sem pacote) contam como prontas.
    private fun isModeloPronto(voice: VoiceOption): Boolean =
        prontidaoPorModelo[com.jonjonesbr.audiobookgen.util.VoiceCatalog.modelRootId(voice.id)]
            ?: (com.jonjonesbr.audiobookgen.util.VoiceCatalog.pacoteDaVoz(voice.id) == null)

    @Suppress("LongMethod")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        if (savedInstanceState != null && arguments?.getBoolean(ARG_RESTORABLE, true) == false) {
            dismissAllowingStateLoss()
            return
        }
        if (voices.isEmpty()) {
            dismissAllowingStateLoss()
            return
        }
        (dialog as? BottomSheetDialog)?.manterAcimaDaBarraDeNavegacao(view)
        configurarAcoesTopo(view)
        comparador.restaurarArgumentos(arguments)
        comparador.configurar(view, arguments?.getString(TRECHO_INICIAL), savedInstanceState, ::pedirParada)
        parentFragmentManager.setFragmentResultListener(PREVIEW_STATE_KEY, viewLifecycleOwner) { _, result ->
            val voiceId = result.getString(RESULT_VOICE) ?: return@setFragmentResultListener
            // values() e não valueOf: o texto vem do Bundle, e um valor desconhecido não pode derrubar o app.
            val fase = FaseDaAmostra.values().firstOrNull { it.name == result.getString(RESULT_FASE) }
                ?: return@setFragmentResultListener
            aplicarFase(voiceId, fase)
        }
        val grupos = agruparVozesAtuais()
        outrasVozesExpandidas = savedInstanceState?.getBoolean(STATE_OTHER_LANGUAGES_EXPANDED)
            ?: grupos.recomendadas.isEmpty()
        maisMotoresExpandidos = savedInstanceState?.getBoolean(STATE_MORE_ENGINES_EXPANDED) ?: false
        filtroCategoria = savedInstanceState?.getString(STATE_CATEGORY)
            ?.let { nome -> FiltroCategoria.values().firstOrNull { it.name == nome } }
            ?: FiltroCategoria.TODAS
        tvVazio = view.findViewById(R.id.tvVozesVazio)

        val adapter = VoiceAdapter(
            grupos = grupos,
            inicialmenteExpandido = outrasVozesExpandidas,
            inicialmenteMaisMotoresExpandidos = maisMotoresExpandidos,
            aoAlterarExpansao = { expanded -> outrasVozesExpandidas = expanded },
            aoAlterarMaisMotores = { expanded -> maisMotoresExpandidos = expanded }
        )
        adapterDasVozes = adapter
        view.findViewById<RecyclerView>(R.id.rvVozes).apply {
            layoutManager = LinearLayoutManager(requireContext())
            this.adapter = adapter
            addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL))
        }
        configurarBuscaEChips(view, savedInstanceState, adapter)
        val appContext = requireContext().applicationContext
        val vozesSnapshot = voices.toList()
        viewLifecycleOwner.lifecycleScope.launch {
            val (prontidoes, carregada) = withContext(Dispatchers.IO) {
                val mapa = vozesSnapshot
                    .distinctBy { VoiceCatalog.modelRootId(it.id) }
                    .associate {
                        VoiceCatalog.modelRootId(it.id) to VoiceCatalog.modeloProntoParaVoz(it.id, appContext)
                    }
                val estimativa = EstimativaDeGeracao.lerDoArquivo(
                    File(appContext.filesDir, EstimativaDeGeracao.ARQUIVO)
                )
                mapa to estimativa
            }
            prontidaoPorModelo.putAll(prontidoes)
            adapter.atualizarProntidao()
            if (carregada.temMedicoesLocaisReais()) {
                estimativaRitmo = carregada
                if (adapter.itemCount > 0) {
                    adapter.notifyItemRangeChanged(0, adapter.itemCount)
                }
            }
        }
    }

    internal fun definirIdiomas(livro: String?, voz: String?) {
        requireArguments().apply {
            putString(ARG_BOOK_LANGUAGE, livro)
            putString(ARG_BOOK_VOICE_LANGUAGE, voz)
        }
    }

    private fun agruparVozesAtuais(): com.jonjonesbr.audiobookgen.util.GruposVozesPorIdioma {
        val idiomaDaTela = resources.configuration.locales[0] ?: Locale.getDefault()
        val idioma = com.jonjonesbr.audiobookgen.util.IdiomaDoSeletor.resolver(
            voices, arguments?.getString(ARG_BOOK_LANGUAGE), arguments?.getString(ARG_BOOK_VOICE_LANGUAGE),
            idiomaDaTela.toLanguageTag()
        )
        return VoiceCatalog.agruparPorIdiomaPreferido(voices, idioma)
    }

    private fun configurarAcoesTopo(view: View) {
        val hasCloneAction = onCloneVoiceRequested != null ||
            arguments?.getBoolean(ARG_HAS_CLONE_ACTION) == true
        val hasAndroidAction = onAndroidVoiceRequested != null ||
            arguments?.getBoolean(ARG_HAS_ANDROID_ACTION) == true
        view.findViewById<View>(R.id.llAcoesVozes).visibility =
            if (hasCloneAction || hasAndroidAction) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.spAcoesVozes).visibility =
            if (hasCloneAction && hasAndroidAction) View.VISIBLE else View.GONE
        configurarBotaoAcao(
            view.findViewById(R.id.btnClonarVoz),
            hasCloneAction,
            onCloneVoiceRequested,
            ACTION_CLONE
        )
        configurarBotaoAcao(
            view.findViewById(R.id.btnVozesDispositivo),
            hasAndroidAction,
            onAndroidVoiceRequested,
            ACTION_ANDROID
        )
    }

    private fun configurarBotaoAcao(
        button: Button,
        visivel: Boolean,
        callback: (() -> Unit)?,
        action: String
    ) {
        button.visibility = if (visivel) View.VISIBLE else View.GONE
        button.setOnClickListener {
            dismiss()
            if (callback != null) {
                callback.invoke()
            } else {
                parentFragmentManager.setFragmentResult(
                    RESULT_KEY,
                    Bundle().apply {
                        putString(RESULT_ACTION, action)
                        if (action == ACTION_ANDROID) comparador.salvar(this)
                    }
                )
            }
        }
    }

    private fun configurarBuscaEChips(view: View, savedInstanceState: Bundle?, adapter: VoiceAdapter) {
        val filtro = view.findViewById<EditText>(R.id.etFiltroVozes)
        val btnLimpar = view.findViewById<ImageButton>(R.id.btnLimparFiltroVozes)
        filtroVozes = (savedInstanceState?.getString(STATE_FILTER) ?: filtro.text.toString()).trim()
        filtro.setText(filtroVozes)
        btnLimpar.visibility = if (filtroVozes.isNotEmpty()) View.VISIBLE else View.GONE
        btnLimpar.setOnClickListener { filtro.setText("") }
        filtro.addTextChangedListener { editable ->
            val query = editable?.toString()?.trim().orEmpty()
            filtroVozes = query
            btnLimpar.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
            adapter.submitFilter(query)
        }
        val soAndroid = voices.all { it.engine == "android" }
        view.findViewById<View>(R.id.hsvFiltroVozes).visibility = if (soAndroid) View.GONE else View.VISIBLE
        if (!soAndroid) {
            val chipGroup = view.findViewById<ChipGroup>(R.id.cgFiltroVozes)
            val chipInicial = when (filtroCategoria) {
                FiltroCategoria.TODAS -> R.id.chipVozesTodas
                FiltroCategoria.PRONTAS -> R.id.chipVozesProntas
                FiltroCategoria.OFFLINE -> R.id.chipVozesOffline
                FiltroCategoria.ONLINE -> R.id.chipVozesOnline
            }
            chipGroup.check(chipInicial)
            chipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
                val cat = when (checkedIds.firstOrNull()) {
                    R.id.chipVozesProntas -> FiltroCategoria.PRONTAS
                    R.id.chipVozesOffline -> FiltroCategoria.OFFLINE
                    R.id.chipVozesOnline -> FiltroCategoria.ONLINE
                    else -> FiltroCategoria.TODAS
                }
                filtroCategoria = cat
                adapter.submitCategory(cat)
            }
        }
        adapter.submitState(filtroVozes, filtroCategoria)
    }

    private fun confirmarExclusaoClonada(voice: VoiceOption) {
        val nome = voice.nomeExibido(requireContext())
        confirmacaoDeExclusao?.dismiss()
        confirmacaoDeExclusao = AlertDialog.Builder(requireContext())
            .setTitle(R.string.voice_excluir_clonada_titulo)
            .setMessage(getString(R.string.voice_excluir_clonada_msg, nome))
            .setPositiveButton(R.string.voice_excluir_clonada_confirmar) { _, _ ->
                excluirVozClonada(voice)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun excluirVozClonada(voice: VoiceOption) {
        val ctx = requireContext()
        if (amostra.faseDa(voice.id) != FaseDaAmostra.PARADA) pedirParada()
        if (SupertonicCustomStyles.isCustom(voice.id)) {
            val removido = runCatching { SupertonicCustomStyles.remove(ctx, voice.id) }
            if (removido.isFailure) {
                val res = if (removido.exceptionOrNull() is IllegalStateException) {
                    R.string.st3_estilo_erro_indice
                } else {
                    R.string.st3_estilo_erro_leitura
                }
                Toast.makeText(ctx, res, Toast.LENGTH_LONG).show()
                return
            }
        } else if (MossCustomVoices.isCustom(voice.id)) {
            MossCustomVoices.remove(ctx, voice.id)
        } else if (NeuTtsCustomVoices.isCustom(voice.id)) {
            NeuTtsCustomVoices.remove(ctx, voice.id)
        } else {
            PocketCustomVoices.remove(ctx, voice.id)
        }
        VoiceCatalog.removerPacoteLocal(voice.id)
        prontidaoPorModelo.remove(VoiceCatalog.modelRootId(voice.id))
        voices = voices.filterNot { it.id == voice.id }
        arguments?.putParcelableArrayList(ARG_VOICES, ArrayList(voices.map(::voiceToBundle)))
        if (selectedVoiceId == voice.id) {
            val fallback = voices.firstOrNull { it.id == VoiceCatalog.defaultFor("edge").id }
                ?: voices.firstOrNull()
            selectedVoiceId = fallback?.id
            arguments?.putString(ARG_SELECTED_VOICE, selectedVoiceId)
            if (fallback != null) {
                if (onVoiceSelected != null) onVoiceSelected?.invoke(fallback)
                else parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply {
                    putString(RESULT_ACTION, ACTION_SELECT)
                    putBundle(RESULT_VOICE, voiceToBundle(fallback))
                })
            }
        }
        adapterDasVozes?.atualizarGrupos(agruparVozesAtuais())
        Toast.makeText(
            ctx,
            getString(R.string.voice_clonada_excluida, voice.nomeExibido(ctx)),
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onDestroyView() {
        // Fechar a lista para a amostra (rb-29): dismiss, escolha de voz e giro de tela passam por aqui.
        pedirParada()
        // A confirmação de excluir voz é uma janela à parte: fecha junto com a lista (girar a tela), sem vazar.
        comparador.fechar()
        confirmacaoDeExclusao?.dismiss()
        confirmacaoDeExclusao = null
        super.onDestroyView()
        adapterDasVozes = null
        tvVazio = null
    }

    /** Aplica um aviso da prévia à voz ativa. Pode chegar depois de a lista fechar: aí não há o que mudar. */
    private fun aplicarFase(vozId: String, fase: FaseDaAmostra) {
        if (view == null) return
        val antes = amostra
        amostra = amostra.aoReceber(vozId, fase)
        if (amostra != antes) adapterDasVozes?.atualizarAmostra(antes.vozId, amostra.vozId)
    }

    /** O ■ ou o toque no círculo: para a amostra ativa e já limpa a linha, sem esperar o aviso da prévia. */
    private fun pedirParada() {
        val id = amostra.vozId ?: return
        amostra = AmostraNaLista()
        adapterDasVozes?.atualizarAmostra(id)
        if (onVoicePreview != null) onVoiceStop?.invoke()
        else if (arguments?.getBoolean(ARG_HAS_PREVIEW) == true) {
            parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply {
                putString(RESULT_ACTION, ACTION_STOP_PREVIEW)
            })
        }
    }

    private fun nomeDoIdioma(tag: String?): String {
        val locale = tag?.let(Locale::forLanguageTag) ?: return tag.orEmpty()
        val idiomaDaTela = resources.configuration.locales[0] ?: Locale.getDefault()
        return locale.getDisplayName(idiomaDaTela).ifBlank { tag }
    }

    /** Seções da lista de vozes do idioma do app. */
    private sealed class VoiceRow {
        data class Section(
            val label: String,
            val expandable: Boolean = false,
            val expanded: Boolean = false,
            val expandKey: String? = null
        ) : VoiceRow()

        /** [comIdioma]: mostra o idioma na linha 2; [mostrarConexao]: mostra "offline"/"precisa de internet". */
        data class Voice(
            val option: VoiceOption,
            val comIdioma: Boolean = false,
            val mostrarConexao: Boolean = false,
            val favorita: Boolean = false,
            val pronto: Boolean = true
        ) : VoiceRow()
    }

    private inner class VoiceAdapter(
        private var grupos: com.jonjonesbr.audiobookgen.util.GruposVozesPorIdioma,
        inicialmenteExpandido: Boolean,
        inicialmenteMaisMotoresExpandidos: Boolean,
        private val aoAlterarExpansao: (Boolean) -> Unit,
        private val aoAlterarMaisMotores: (Boolean) -> Unit
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private var outrasExpandidas = inicialmenteExpandido
        private var maisMotoresExpandidos = inicialmenteMaisMotoresExpandidos
        private var query = ""
        private var categoria = FiltroCategoria.TODAS
        private var items: List<VoiceRow> = emptyList()

        inner class SectionVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val title: TextView = itemView.findViewById(R.id.tvVoiceSectionTitle)
            val chevron: TextView = itemView.findViewById(R.id.tvVoiceSectionChevron)
        }

        inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val name: TextView = itemView.findViewById(R.id.tvVoiceName)
            val meta: TextView = itemView.findViewById(R.id.tvVoiceMeta)
            val favoriteBtn: ImageButton = itemView.findViewById(R.id.btnVoiceFavorite)
            val deleteBtn: ImageButton = itemView.findViewById(R.id.btnVoiceDelete)
            val previewContainer: View = itemView.findViewById(R.id.flVoicePreview)
            val preview: Button = itemView.findViewById(R.id.btnVoicePreview)
            val previewCarregando: ProgressBar = itemView.findViewById(R.id.pbVoicePreview)
        }

        override fun getItemViewType(position: Int): Int = when (items[position]) {
            is VoiceRow.Section -> TYPE_SECTION
            is VoiceRow.Voice -> TYPE_VOICE
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
            if (viewType == TYPE_SECTION) {
                SectionVH(layoutInflater.inflate(R.layout.item_voice_section, parent, false))
            } else {
                VH(layoutInflater.inflate(R.layout.item_voz, parent, false))
            }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = items[position]) {
                is VoiceRow.Section -> bindSection(holder as SectionVH, row)
                is VoiceRow.Voice -> bindVoice(holder as VH, row)
            }
        }

        // Com o payload de amostra, redesenha só o botão da linha: sem piscar a lista nem perder a rolagem (rb-29).
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
            val row = items[position]
            if (holder is VH && row is VoiceRow.Voice && payloads.contains(PAYLOAD_AMOSTRA)) {
                bindAmostra(holder, row.option)
            } else {
                onBindViewHolder(holder, position)
            }
        }

        /** Redesenha só as linhas das vozes dadas (rb-29). Id nulo ou fora da lista é ignorado. */
        fun atualizarAmostra(vararg ids: String?) {
            for (id in ids) {
                if (id == null) continue
                val posicao = items.indexOfFirst { it is VoiceRow.Voice && it.option.id == id }
                if (posicao >= 0) notifyItemChanged(posicao, PAYLOAD_AMOSTRA)
            }
        }

        /**
         * Desenha a fase da amostra na linha (rb-29): ▶ parada; círculo girando (o toque cancela a geração);
         * ■ tocando (o toque para). Na geração o botão fica invisível, para o toque cair no container.
         */
        private fun bindAmostra(holder: VH, voice: VoiceOption) {
            val fase = amostra.faseDa(voice.id)
            if (fase == FaseDaAmostra.PARADA) {
                holder.preview.visibility = View.VISIBLE
                holder.preview.isEnabled = true
                holder.preview.text = PREVIEW_ICON_IDLE
                holder.preview.contentDescription = getString(R.string.preview_voz_btn_desc)
                holder.previewCarregando.visibility = View.GONE
                holder.previewContainer.setOnClickListener(null)
                holder.previewContainer.isClickable = false
                holder.previewContainer.contentDescription = null
                return
            }
            if (fase == FaseDaAmostra.GERANDO) {
                holder.preview.visibility = View.INVISIBLE
                holder.previewCarregando.visibility = View.VISIBLE
                // Com o botão invisível, o toque cai no container: ele é que cancela a geração.
                holder.previewContainer.setOnClickListener { pedirParada() }
                holder.previewContainer.isClickable = true
                holder.previewContainer.contentDescription = getString(R.string.preview_voz_parar_desc)
            } else {
                // Tocando: o ■ é o alvo do toque. O container fica como na parada, sem nó duplicado para o TalkBack.
                holder.preview.visibility = View.VISIBLE
                holder.preview.isEnabled = true
                holder.preview.text = PREVIEW_ICON_STOP
                holder.preview.contentDescription = getString(R.string.preview_voz_parar_desc)
                holder.previewCarregando.visibility = View.GONE
                holder.previewContainer.setOnClickListener(null)
                holder.previewContainer.isClickable = false
                holder.previewContainer.contentDescription = null
            }
        }

        private fun bindSection(holder: SectionVH, section: VoiceRow.Section) {
            holder.title.text = section.label
            holder.chevron.visibility = if (section.expandable) View.VISIBLE else View.GONE
            holder.chevron.text = if (section.expanded) "⌄" else "›"
            holder.itemView.isClickable = section.expandable
            holder.itemView.isFocusable = section.expandable
            holder.itemView.contentDescription = if (section.expandable) {
                val action = if (section.expanded) R.string.voice_collapse_section
                else R.string.voice_expand_section
                "${section.label}. ${getString(action)}"
            } else {
                null
            }
            holder.itemView.setOnClickListener {
                if (section.expandable) {
                    if (section.expandKey == SECTION_KEY_MORE_ENGINES) {
                        maisMotoresExpandidos = !maisMotoresExpandidos
                        aoAlterarMaisMotores(maisMotoresExpandidos)
                    } else {
                        outrasExpandidas = !outrasExpandidas
                        aoAlterarExpansao(outrasExpandidas)
                    }
                    rebuildRows()
                }
            }
        }

        fun submitFilter(value: String) {
            query = value
            rebuildRows()
        }

        fun submitCategory(value: FiltroCategoria) {
            categoria = value
            rebuildRows()
        }

        fun submitState(value: String, cat: FiltroCategoria) {
            query = value
            categoria = cat
            rebuildRows()
        }

        fun atualizarGrupos(novosGrupos: com.jonjonesbr.audiobookgen.util.GruposVozesPorIdioma) {
            grupos = novosGrupos
            rebuildRows()
        }

        @Suppress("CyclomaticComplexMethod", "LongMethod")
        private fun rebuildRows() {
            val semFiltro = query.isBlank() && categoria == FiltroCategoria.TODAS
            val vozAtual = if (semFiltro) {
                (grupos.recomendadas + grupos.outras).firstOrNull { it.id == selectedVoiceId }
            } else {
                null
            }
            val idNoTopo = vozAtual?.id
            val recomendadas = filtrar(grupos.recomendadas).filterNot { it.id == idNoTopo }
            val alternativas = filtrar(grupos.outras).filterNot { it.id == idNoTopo }
            val result = mutableListOf<VoiceRow>()

            if (vozAtual != null) {
                val emOutrosIdiomas = grupos.outras.any { it.id == vozAtual.id }
                result += VoiceRow.Section(getString(R.string.voice_section_em_uso))
                result += linhaDaVoz(vozAtual, comIdioma = emOutrosIdiomas, mostrarConexao = true)
            }

            if (semFiltro && grupos.recomendadas.isEmpty() && alternativas.isNotEmpty()) {
                result += VoiceRow.Section(
                    getString(
                        R.string.voice_no_recommended_for_language,
                        nomeDoIdioma(grupos.idiomaPreferido)
                    )
                )
            }
            // Vozes do idioma: a ordem das seções e das vozes vem de OrdemDasVozes.emSecoes. Favoritas e as do
            // Android (sem seção) mostram a conexão; nas do Android o idioma vai na linha de detalhe.
            OrdemDasVozes.emSecoes(recomendadas, favoritas, ::ehPropria, ::isModeloPronto).forEach { grupo ->
                val semSecao = grupo.secao == SecaoDaVoz.SEM_SECAO
                val comConexao = semSecao || grupo.secao == SecaoDaVoz.FAVORITAS
                if (grupo.secao == SecaoDaVoz.MAIS_MOTORES) {
                    val expandido = !semFiltro || maisMotoresExpandidos
                    result += VoiceRow.Section(
                        label = getString(R.string.voice_section_mais_motores_count, grupo.vozes.size),
                        expandable = semFiltro,
                        expanded = expandido,
                        expandKey = SECTION_KEY_MORE_ENGINES
                    )
                    if (expandido) {
                        result += grupo.vozes.map {
                            linhaDaVoz(it, comIdioma = false, mostrarConexao = false)
                        }
                    }
                } else {
                    result += VoiceRow.Section(tituloDaSecao(grupo.secao))
                    result += grupo.vozes.map {
                        linhaDaVoz(it, comIdioma = it.engine == "android", mostrarConexao = comConexao)
                    }
                }
            }

            if (alternativas.isNotEmpty()) {
                val expandido = !semFiltro || outrasExpandidas
                val ordenadas = OrdemDasVozes.ordenar(alternativas, favoritas, ::estaPronta)
                result += VoiceRow.Section(
                    label = getString(R.string.voice_other_languages_count, ordenadas.size),
                    expandable = semFiltro,
                    expanded = expandido,
                    expandKey = SECTION_KEY_OTHER_LANGUAGES
                )
                if (expandido) {
                    result += ordenadas.map { linhaDaVoz(it, comIdioma = true, mostrarConexao = true) }
                }
            }

            tvVazio?.visibility = if (result.isEmpty()) View.VISIBLE else View.GONE

            val antigos = items
            items = result
            DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = antigos.size
                override fun getNewListSize(): Int = result.size
                override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                    chaveDaLinha(antigos[oldPos]) == chaveDaLinha(result[newPos])
                override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                    antigos[oldPos] == result[newPos]
            }).dispatchUpdatesTo(this)
        }

        fun atualizarProntidao() {
            rebuildRows()
        }

        // A favorita e a prontidão fazem parte da linha: assim o DiffUtil redesenha quando mudam.
        private fun linhaDaVoz(voice: VoiceOption, comIdioma: Boolean = false, mostrarConexao: Boolean = false) =
            VoiceRow.Voice(
                voice,
                comIdioma,
                mostrarConexao,
                favorita = voice.id in favoritas,
                pronto = isModeloPronto(voice),
            )

        private fun estaPronta(voice: VoiceOption): Boolean = OrdemDasVozes.estaPronta(voice, ::isModeloPronto)

        private fun tituloDaSecao(secao: SecaoDaVoz): String = when (secao) {
            SecaoDaVoz.FAVORITAS -> getString(R.string.voice_section_favoritas)
            SecaoDaVoz.SUAS_VOZES -> getString(R.string.voice_section_suas)
            SecaoDaVoz.RECOMENDADAS -> getString(R.string.voice_section_recomendadas)
            SecaoDaVoz.NO_APARELHO -> getString(R.string.voice_section_aparelho)
            SecaoDaVoz.MAIS_MOTORES -> getString(R.string.voice_section_mais_motores)
            SecaoDaVoz.ONLINE -> getString(R.string.voice_section_online)
            SecaoDaVoz.SEM_SECAO -> getString(
                R.string.voice_recommended_for_language,
                nomeDoIdioma(grupos.idiomaPreferido)
            )
        }

        /** Marca ou desmarca a estrela, sem selecionar a voz, tocar amostra nem baixar nada. */
        private fun alternarFavorita(vozId: String) {
            favoritas = if (vozId in favoritas) favoritas - vozId else favoritas + vozId
            AppPrefs(requireContext()).vozesFavoritas = favoritas
            val lista = view?.findViewById<RecyclerView>(R.id.rvVozes)
            val noTopo = lista?.canScrollVertically(-1) == false
            rebuildRows()
            // A seção Favoritas pode nascer acima da primeira linha visível: no topo, continua no topo.
            if (noTopo) lista?.scrollToPosition(0)
            anunciarFavorita(lista, vozId)
        }

        // A linha muda de seção ao marcar: o anúncio dá o retorno ao TalkBack onde quer que o foco fique.
        @Suppress("DEPRECATION") // announceForAccessibility: descontinuado no Android 16, sem troca direta.
        private fun anunciarFavorita(lista: RecyclerView?, vozId: String) {
            val voz = (grupos.recomendadas + grupos.outras).firstOrNull { it.id == vozId } ?: return
            val nome = TextoDaListaDeVozes.nomeSemMotor(
                voz.nomeExibido(requireContext()), rotuloDoMotor(voz).orEmpty()
            )
            val aviso = if (vozId in favoritas) R.string.voice_favoritada else R.string.voice_desfavoritada
            lista?.announceForAccessibility(getString(aviso, nome))
        }

        private fun bindFavorita(holder: VH, row: VoiceRow.Voice, nome: String) {
            holder.favoriteBtn.setImageResource(
                if (row.favorita) R.drawable.ic_estrela_cheia else R.drawable.ic_estrela_vazia
            )
            holder.favoriteBtn.imageTintList = ContextCompat.getColorStateList(
                requireContext(),
                if (row.favorita) R.color.color_primary else R.color.color_on_surface_dim
            )
            holder.favoriteBtn.contentDescription = getString(
                if (row.favorita) R.string.voice_desfavoritar_desc else R.string.voice_favoritar_desc,
                nome
            )
            holder.favoriteBtn.setOnClickListener { alternarFavorita(row.option.id) }
        }

        // Identidade estável da linha: seção pela chave/rótulo, voz pelo id.
        private fun chaveDaLinha(row: VoiceRow): String = when (row) {
            is VoiceRow.Section -> "s:${row.expandKey ?: row.label}"
            is VoiceRow.Voice -> "v:${row.option.id}"
        }

        private fun correspondeCategoria(voice: VoiceOption): Boolean = when (categoria) {
            FiltroCategoria.TODAS -> true
            FiltroCategoria.PRONTAS -> NetworkStatus.engineRequiresNetwork(voice.engine) || isModeloPronto(voice)
            FiltroCategoria.OFFLINE -> !NetworkStatus.engineRequiresNetwork(voice.engine)
            FiltroCategoria.ONLINE -> NetworkStatus.engineRequiresNetwork(voice.engine)
        }

        // Busca pelo nome, pelo idioma e pelo motor (sem acento e com múltiplos termos).
        private fun filtrar(list: List<VoiceOption>): List<VoiceOption> =
            list.filter { voice ->
                correspondeCategoria(voice) && (
                    query.isBlank() || TextoDaListaDeVozes.correspondeBusca(
                        query,
                        voice.nomeExibido(requireContext()),
                        rotuloDoMotor(voice),
                        rotuloDetalheExtra(voice),
                        rotuloDePerfilRecomendado(requireContext(), voice),
                        nomeDoIdioma(voice.language),
                        voice.language
                    )
                )
            }

        private fun rotuloDetalheExtra(voice: VoiceOption): String? = when (voice.engine) {
            "phonon" -> getString(
                if (PhononVozes.ehPacotePt(voice.id)) R.string.voice_phonon_ptbr
                else R.string.voice_phonon_multilingue
            )
            "zonos" -> ZonosVozes.rotuloEstilo(ZonosVozes.spec(voice.id)?.estilo)?.let { getString(it) }
            else -> null
        }

        private fun rotuloPrecisaBaixar(voice: VoiceOption): String {
            val mb = VoiceCatalog.pacoteDaVoz(voice.id)?.tamanhoDownloadMb ?: 0
            if (mb <= 0) return getString(R.string.voice_precisa_baixar)
            val tamanho = android.text.format.Formatter.formatShortFileSize(
                requireContext(), mb.toLong() * BYTES_POR_MB
            )
            return getString(R.string.voice_precisa_baixar_tamanho, tamanho)
        }

        /** Rótulo do motor na linha de detalhe; null para vozes do Android, que não mostram motor. */
        private fun rotuloDoMotor(voice: VoiceOption): String? =
            TextoDaListaDeVozes.rotuloDoMotor(voice, getString(R.string.voice_motor_importada))

        /** Clonada pelo usuário, estilo Supertonic importado ou BYOM: o pacote é dela, não do catálogo. */
        private fun ehPropria(voice: VoiceOption): Boolean {
            // Pacote importado não tem download pelo catálogo (download == null).
            val pacote = com.jonjonesbr.audiobookgen.util.VoiceCatalog.pacoteDaVoz(voice.id)
            return PocketCustomVoices.isCustom(voice.id) || MossCustomVoices.isCustom(voice.id) ||
                NeuTtsCustomVoices.isCustom(voice.id) ||
                SupertonicCustomStyles.isCustom(voice.id) ||
                (pacote != null && pacote.download == null)
        }

        private fun rotuloDaConexao(online: Boolean): String =
            getString(if (online) R.string.voice_precisa_internet else R.string.voice_offline)

        private fun rotuloDoIdioma(tag: String): String =
            if (tag == "multilingual") getString(R.string.voice_language_multilingual) else nomeDoIdioma(tag)

        private fun rotuloDaQualidade(qualidade: Int): String? = when {
            qualidade >= QUALIDADE_ALTA -> getString(R.string.voz_qualidade_alta)
            qualidade >= QUALIDADE_NORMAL -> getString(R.string.voz_qualidade_normal)
            else -> null
        }

        /** Linha 2 da voz: idioma (se [comIdioma]), motor, gênero e conexão (se [mostrarConexao]). */
        private fun linhaDeDetalhe(voice: VoiceOption, comIdioma: Boolean, mostrarConexao: Boolean): String {
            val ritmo = rotuloDeRitmoMedido(requireContext(), estimativaRitmo, voice)
            if (voice.engine == "android") {
                // O gênero não vem da API do Android, então não aparece.
                return TextoDaListaDeVozes.linhaDeDetalhe(
                    rotuloDoIdioma(voice.language),
                    rotuloDaQualidade(voice.qualidade),
                    rotuloDaConexao(voice.precisaInternet),
                    if (voice.precisaBaixarNoSistema) getString(R.string.voice_precisa_baixar_no_sistema) else null,
                    ritmo,
                )
            }
            val online = NetworkStatus.engineRequiresNetwork(voice.engine)
            val precisaBaixar = !online && !isModeloPronto(voice)
            return TextoDaListaDeVozes.linhaDeDetalhe(
                if (comIdioma) rotuloDoIdioma(voice.language) else null,
                rotuloDoMotor(voice),
                rotuloDetalheExtra(voice),
                rotuloDePerfilRecomendado(requireContext(), voice),
                if (voice.generoConhecido) {
                    getString(if (voice.isMale) R.string.voice_gender_male else R.string.voice_gender_female)
                } else {
                    null
                },
                if (mostrarConexao) rotuloDaConexao(online) else null,
                if (precisaBaixar) rotuloPrecisaBaixar(voice) else null,
                ritmo,
            )
        }

        @Suppress("LongMethod", "CyclomaticComplexMethod")
        private fun bindVoice(holder: VH, row: VoiceRow.Voice) {
            val voice = row.option
            val isSelected = voice.id == selectedVoiceId
            val nome = TextoDaListaDeVozes.nomeSemMotor(
                voice.nomeExibido(requireContext()), rotuloDoMotor(voice).orEmpty()
            )
            holder.name.text = if (isSelected) "✓ $nome" else nome
            bindFavorita(holder, row, nome)
            holder.name.setTextColor(
                ContextCompat.getColor(
                    requireContext(),
                    if (isSelected) R.color.color_primary else R.color.color_on_surface
                )
            )

            if (voice.isGenerico) {
                holder.meta.visibility = View.GONE
            } else {
                holder.meta.visibility = View.VISIBLE
                holder.meta.text = linhaDeDetalhe(voice, row.comIdioma, row.mostrarConexao)
            }

            val ehExcluivel = PocketCustomVoices.isCustom(voice.id) || MossCustomVoices.isCustom(voice.id) ||
                NeuTtsCustomVoices.isCustom(voice.id) ||
                SupertonicCustomStyles.isCustom(voice.id)
            holder.deleteBtn.visibility = if (ehExcluivel) View.VISIBLE else View.GONE
            holder.deleteBtn.setOnClickListener {
                if (ehExcluivel) confirmarExclusaoClonada(voice)
            }

            holder.itemView.setOnClickListener {
                if (onVoiceSelected != null) onVoiceSelected?.invoke(voice)
                else parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply {
                    putString(RESULT_ACTION, ACTION_SELECT)
                    putBundle(RESULT_VOICE, voiceToBundle(voice))
                })
                dismiss()
            }
            val canPreview = onVoicePreview != null || arguments?.getBoolean(ARG_HAS_PREVIEW) == true
            // O container some inteiro sem prévia, para não deixar vão à direita da linha.
            holder.previewContainer.visibility = if (canPreview) View.VISIBLE else View.GONE
            // Estado da amostra desta voz (ou o padrão): a linha reciclada sempre mostra a verdade.
            bindAmostra(holder, voice)
            holder.preview.setOnClickListener {
                // Com a amostra desta voz em curso, o botão é o ■ (ou cancela a geração): para, sem iniciar outra.
                if (amostra.faseDa(voice.id) != FaseDaAmostra.PARADA) {
                    pedirParada()
                    return@setOnClickListener
                }
                // Voz com clipe embarcado (assets/previas/) toca sem o pacote baixado.
                val temClipeEmbarcado = comparador.trecho == null &&
                    com.jonjonesbr.audiobookgen.util.VoiceCatalog.previewAssetName(voice.id) != null
                val precisaBaixarAntes = ((voice.engine == "onnx" || voice.engine == "kokoro" ||
                    voice.engine == "pocket" || voice.engine == "phonon" ||
                    voice.engine == "moss" || voice.engine == "neutts" || voice.engine == "zonos" ||
                    voice.engine == "pokka") &&
                    !isModeloPronto(voice) && !temClipeEmbarcado) ||
                    (voice.engine == "android" && voice.precisaBaixarNoSistema)
                if (precisaBaixarAntes) baixarParaAmostra(voice) else iniciarAmostra(voice)
            }
        }

        /** Amostra de voz que ainda não está no aparelho: abre o mesmo download da escolha e toca quando terminar. */
        private fun baixarParaAmostra(voice: VoiceOption) {
            val lista = this@VoiceBottomSheet
            VoiceDownloadFlow(lista.requireActivity() as AppCompatActivity).verificarEBaixarSeNecessario(voice) {
                // Lista fechada durante o download: não há linha para atualizar nem amostra para tocar.
                if (!lista.isAdded || lista.view == null) return@verificarEBaixarSeNecessario
                val appCtx = lista.requireContext().applicationContext
                lista.viewLifecycleOwner.lifecycleScope.launch {
                    val pronto = withContext(Dispatchers.IO) {
                        VoiceCatalog.modeloProntoParaVoz(voice.id, appCtx)
                    }
                    prontidaoPorModelo[VoiceCatalog.modelRootId(voice.id)] = pronto
                    rebuildRows()
                    iniciarAmostra(voice)
                }
            }
        }

        private fun iniciarAmostra(voice: VoiceOption) {
            // A linha muda já (círculo) e só depois chama o host: ele pode responder PARADA na hora
            // (ElevenLabs sem chave), e esse aviso precisa encontrar a voz já ativa.
            val antes = amostra
            amostra = amostra.aoTocar(voice.id)
            atualizarAmostra(antes.vozId, voice.id)
            if (onVoicePreview != null) onVoicePreview?.invoke(voice) { fase -> aplicarFase(voice.id, fase) }
            else {
                parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply {
                    putString(RESULT_ACTION, ACTION_PREVIEW)
                    putBundle(RESULT_VOICE, voiceToBundle(voice))
                })
            }
        }

        init {
            rebuildRows()
        }

    }
}

private fun rotuloDeRitmoMedido(
    context: android.content.Context,
    estimativa: EstimativaDeGeracao,
    voice: VoiceOption
): String? = when (estimativa.ritmoMedido(voice.id, ehGemini = voice.engine == "gemini")) {
    RitmoMedidoMotor.TEMPO_REAL -> context.getString(R.string.voz_ritmo_tempo_real)
    RitmoMedidoMotor.MODERADO -> context.getString(R.string.voz_ritmo_moderado)
    RitmoMedidoMotor.LENTO -> context.getString(R.string.voz_ritmo_lento)
    null -> null
}

private fun rotuloDePerfilRecomendado(
    context: android.content.Context,
    voice: VoiceOption
): String? = when (OrdemDasVozes.perfilRecomendado(voice)) {
    PerfilRecomendacao.EQUILIBRADO -> context.getString(R.string.voice_perfil_equilibrado)
    PerfilRecomendacao.EXPRESSIVO_PT_BR -> context.getString(R.string.voice_perfil_expressivo_ptbr)
    PerfilRecomendacao.ULTRALEVE -> context.getString(R.string.voice_perfil_ultraleve)
    PerfilRecomendacao.PREMIUM -> context.getString(R.string.voice_perfil_premium)
    null -> null
}
