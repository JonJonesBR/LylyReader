package com.jonjonesbr.audiobookgen.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.ChipGroup
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.EstimativaDeGeracao
import com.jonjonesbr.audiobookgen.tts.MossCustomVoices
import com.jonjonesbr.audiobookgen.tts.NeuTtsCustomVoices
import com.jonjonesbr.audiobookgen.tts.PocketCustomVoices
import com.jonjonesbr.audiobookgen.tts.SupertonicCustomStyles
import com.jonjonesbr.audiobookgen.util.GruposVozesPorIdioma
import com.jonjonesbr.audiobookgen.util.IdiomaDoSeletor
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class VoiceBottomSheet : BottomSheetDialogFragment() {

    companion object {
        private const val MAX_HEIGHT_DP = 720
        private val MOTORES_LOCAIS_PREVIA = setOf(
            "onnx", "kokoro", "pocket", "phonon", "moss", "neutts", "zonos", "pokka"
        )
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
    private var adapterDasVozes: VoiceListAdapter? = null
    private var onAndroidVoiceRequested: (() -> Unit)? = null
    private var onCloneVoiceRequested: (() -> Unit)? = null

    private var filtroVozes = ""
    private var filtroCategoria = FiltroCategoria.TODAS
    private var outrasVozesExpandidas = false
    private var maisMotoresExpandidos = false
    private var tvVazio: TextView? = null

    internal val comparador = ComparadorDeVozes()

    // Prontidão de download por raiz de modelo (supertonic-m1…), calculada no
    // máximo UMA vez por abertura do sheet, sempre em Dispatchers.IO.
    private val prontidaoPorModelo = mutableMapOf<String, Boolean>()
    private var estimativaRitmo: EstimativaDeGeracao = EstimativaDeGeracao(emptyMap())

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

    // Enquanto a checagem assíncrona não termina, só vozes de nuvem (sem pacote) contam como prontas.
    private fun isModeloPronto(voice: VoiceOption): Boolean =
        prontidaoPorModelo[VoiceCatalog.modelRootId(voice.id)]
            ?: (VoiceCatalog.pacoteDaVoz(voice.id) == null)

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

        val adapter = criarAdapter(grupos)
        adapterDasVozes = adapter
        view.findViewById<RecyclerView>(R.id.rvVozes).apply {
            layoutManager = LinearLayoutManager(requireContext())
            this.adapter = adapter
            addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL))
        }
        configurarBuscaEChips(view, savedInstanceState, adapter)
        carregarProntidaoERitmo(adapter)
    }

    private fun criarAdapter(grupos: GruposVozesPorIdioma): VoiceListAdapter {
        val sheet = this
        val estado = object : EstadoListaVozes {
            override val selectedVoiceId = { sheet.selectedVoiceId }
            override val favoritas = { sheet.favoritas }
            override val estimativaRitmo = { sheet.estimativaRitmo }
            override val isModeloPronto = sheet::isModeloPronto
            override val faseDaAmostra = { vozId: String -> sheet.amostra.faseDa(vozId) }
            override val nomeDoIdioma = sheet::nomeDoIdioma
            override val podeFazerPrevia = {
                sheet.onVoicePreview != null || sheet.arguments?.getBoolean(ARG_HAS_PREVIEW) == true
            }
        }
        val acoes = object : AcoesListaVozes {
            override val aoAlterarExpansao = { outras: Boolean, maisMotores: Boolean ->
                sheet.outrasVozesExpandidas = outras
                sheet.maisMotoresExpandidos = maisMotores
            }
            override val aoAlternarFavorita = sheet::alternarFavorita
            override val aoExcluirClonada = sheet::confirmarExclusaoClonada
            override val aoSelecionarVoz = sheet::selecionarVoz
            override val aoClicarPrevia = sheet::aoClicarPrevia
            override val aoPararPrevia = sheet::pedirParada
            override val aoMudarListaVazia = { vazia: Boolean ->
                sheet.tvVazio?.visibility = if (vazia) View.VISIBLE else View.GONE
            }
        }
        return VoiceListAdapter(
            context = requireContext(),
            estado = estado,
            acoes = acoes,
            grupos = grupos,
            inicialmenteExpandido = outrasVozesExpandidas,
            inicialmenteMaisMotoresExpandidos = maisMotoresExpandidos,
        )
    }

    private fun carregarProntidaoERitmo(adapter: VoiceListAdapter) {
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
            adapter.atualizar()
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

    private fun agruparVozesAtuais(): GruposVozesPorIdioma {
        val idiomaDaTela = resources.configuration.locales[0] ?: Locale.getDefault()
        val idioma = IdiomaDoSeletor.resolver(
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

    private fun configurarBuscaEChips(view: View, savedInstanceState: Bundle?, adapter: VoiceListAdapter) {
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
            adapter.atualizar(novaQuery = query)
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
                adapter.atualizar(novaCategoria = cat)
            }
        }
        adapter.atualizar(novaQuery = filtroVozes, novaCategoria = filtroCategoria)
    }

    /** Marca ou desmarca a estrela, sem selecionar a voz, tocar amostra nem baixar nada. */
    @Suppress("DEPRECATION") // announceForAccessibility: descontinuado no Android 16, sem troca direta.
    private fun alternarFavorita(vozId: String, nomeExibido: String) {
        favoritas = if (vozId in favoritas) favoritas - vozId else favoritas + vozId
        AppPrefs(requireContext()).vozesFavoritas = favoritas
        val lista = view?.findViewById<RecyclerView>(R.id.rvVozes)
        val noTopo = lista?.canScrollVertically(-1) == false
        adapterDasVozes?.atualizar()
        // A seção Favoritas pode nascer acima da primeira linha visível: no topo, continua no topo.
        if (noTopo) lista?.scrollToPosition(0)
        val aviso = if (vozId in favoritas) R.string.voice_favoritada else R.string.voice_desfavoritada
        lista?.announceForAccessibility(getString(aviso, nomeExibido))
    }

    private fun selecionarVoz(voice: VoiceOption) {
        if (onVoiceSelected != null) onVoiceSelected?.invoke(voice)
        else parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply {
            putString(RESULT_ACTION, ACTION_SELECT)
            putBundle(RESULT_VOICE, voiceToBundle(voice))
        })
        dismiss()
    }

    private fun aoClicarPrevia(voice: VoiceOption) {
        // Com a amostra desta voz em curso, o botão é o ■ (ou cancela a geração): para, sem iniciar outra.
        if (amostra.faseDa(voice.id) != FaseDaAmostra.PARADA) {
            pedirParada()
            return
        }
        // Voz com clipe embarcado (assets/previas/) toca sem o pacote baixado.
        val temClipeEmbarcado = comparador.trecho == null &&
            VoiceCatalog.previewAssetName(voice.id) != null
        val precisaBaixarLocal = voice.engine in MOTORES_LOCAIS_PREVIA &&
            !isModeloPronto(voice) && !temClipeEmbarcado
        val precisaBaixarSistema = voice.engine == "android" && voice.precisaBaixarNoSistema
        if (precisaBaixarLocal || precisaBaixarSistema) baixarParaAmostra(voice) else iniciarAmostra(voice)
    }

    /** Amostra de voz que ainda não está no aparelho: abre o mesmo download da escolha e toca quando terminar. */
    private fun baixarParaAmostra(voice: VoiceOption) {
        VoiceDownloadFlow(requireActivity() as AppCompatActivity).verificarEBaixarSeNecessario(voice) {
            // Lista fechada durante o download: não há linha para atualizar nem amostra para tocar.
            if (!isAdded || view == null) return@verificarEBaixarSeNecessario
            val appCtx = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val pronto = withContext(Dispatchers.IO) {
                    VoiceCatalog.modeloProntoParaVoz(voice.id, appCtx)
                }
                prontidaoPorModelo[VoiceCatalog.modelRootId(voice.id)] = pronto
                adapterDasVozes?.atualizar()
                iniciarAmostra(voice)
            }
        }
    }

    private fun iniciarAmostra(voice: VoiceOption) {
        // A linha muda já (círculo) e só depois chama o host: ele pode responder PARADA na hora
        // (ElevenLabs sem chave), e esse aviso precisa encontrar a voz já ativa.
        val antes = amostra
        amostra = amostra.aoTocar(voice.id)
        adapterDasVozes?.atualizarAmostra(antes.vozId, voice.id)
        if (onVoicePreview != null) onVoicePreview?.invoke(voice) { fase -> aplicarFase(voice.id, fase) }
        else {
            parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply {
                putString(RESULT_ACTION, ACTION_PREVIEW)
                putBundle(RESULT_VOICE, voiceToBundle(voice))
            })
        }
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
        adapterDasVozes?.atualizar(novosGrupos = agruparVozesAtuais())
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
}
