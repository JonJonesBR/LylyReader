package com.jonjonesbr.audiobookgen.ui

import android.media.MediaPlayer
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.domain.AmostraVozUseCase
import com.jonjonesbr.audiobookgen.domain.DetectedSpeaker
import com.jonjonesbr.audiobookgen.domain.PerfilVozPersonagem
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.domain.ResultadoAmostra
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionResult
import com.jonjonesbr.audiobookgen.domain.SpeakerGender
import com.jonjonesbr.audiobookgen.domain.elencoUsaMultiplosMotores
import com.jonjonesbr.audiobookgen.domain.primeiraFalaDoPersonagem
import com.jonjonesbr.audiobookgen.player.AgudosNoEqualizador
import com.jonjonesbr.audiobookgen.tts.AndroidVoiceId
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.abrirExpandida
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class ElencoSheetConfig(
    val result: SpeakerAttributionResult,
    val generos: Map<String, SpeakerGender>,
    val vozesAtivas: Boolean,
    val narratorVoiceId: String,
    val narratorEngine: String,
    val rotuloBotaoSecundario: String? = null
)

internal data class ElencoSheetCallbacks(
    val onAlternarAtivo: (Boolean) -> Unit,
    val onAutoElenco: () -> Unit,
    val onClicarPersonagem: (DetectedSpeaker) -> Unit,
    val onAnalisarIa: (() -> Unit)? = null,
    val onBotaoSecundario: (() -> Unit)? = null
)

/**
 * Folha dedicada de "Elenco do livro", compartilhada entre o Leitor e a tela do Livro.
 * Mostra chave de modo (elenco vs só narrador), aviso de múltiplos motores, auto-elenco,
 * fala real de cada personagem e prévia direta da voz nessa fala.
 */
internal class ElencoDoLivroSheet(private val activity: AppCompatActivity) {
    private var folhaAtual: BottomSheetDialog? = null
    private val previa = PreviaFalaElenco(activity)

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = previa.parar()
            override fun onDestroy(owner: LifecycleOwner) = fechar()
        })
    }

    fun fechar() {
        previa.parar()
        folhaAtual?.takeIf { it.isShowing }?.dismiss()
        folhaAtual = null
    }

    fun mostrar(config: ElencoSheetConfig, callbacks: ElencoSheetCallbacks) {
        fechar()
        val folha = BottomSheetDialog(activity)
        val vista = activity.layoutInflater.inflate(R.layout.bottom_sheet_elenco_livro, null)
        folha.setContentView(vista)
        folha.abrirExpandida()
        folha.manterAcimaDaBarraDeNavegacao(vista)
        folha.setOnDismissListener {
            previa.parar()
            if (folhaAtual === folha) folhaAtual = null
        }

        vincularCabecalho(vista, config, callbacks, folha)
        vincularBotoesAcao(vista, config, callbacks, folha)
        vincularLista(vista, config, callbacks, folha)

        folhaAtual = folha
        folha.show()
    }

    private fun vincularCabecalho(
        vista: View,
        config: ElencoSheetConfig,
        callbacks: ElencoSheetCallbacks,
        folha: BottomSheetDialog
    ) {
        val comVoz = config.result.speakers.count {
            !it.voiceId.isNullOrBlank() || it.voiceProfile?.ativo == true
        }
        vista.findViewById<TextView>(R.id.tvElencoResumo).text =
            activity.getString(R.string.elenco_resumo, config.result.speakers.size, comVoz)

        val chave = vista.findViewById<MaterialSwitch>(R.id.swElencoAtivo)
        chave.isChecked = config.vozesAtivas && comVoz > 0
        chave.setOnCheckedChangeListener { _, ativo ->
            if (ativo && comVoz == 0) {
                folha.dismiss()
                callbacks.onAutoElenco()
            } else {
                callbacks.onAlternarAtivo(ativo)
            }
        }

        val multiMotor = config.vozesAtivas && elencoUsaMultiplosMotores(
            config.result, config.narratorVoiceId, config.narratorEngine, VoiceCatalog::effectiveEngine
        )
        vista.findViewById<View>(R.id.tvElencoAvisoMultiMotor).visibility =
            if (multiMotor) View.VISIBLE else View.GONE
    }

    private fun vincularBotoesAcao(
        vista: View,
        config: ElencoSheetConfig,
        callbacks: ElencoSheetCallbacks,
        folha: BottomSheetDialog
    ) {
        vista.findViewById<Button>(R.id.btnElencoAuto).setOnClickListener {
            folha.dismiss()
            callbacks.onAutoElenco()
        }
        val btnIa = vista.findViewById<Button>(R.id.btnElencoIa)
        val btnSecundario = vista.findViewById<Button>(R.id.btnElencoPronuncia)
        val espaco = vista.findViewById<View>(R.id.spElencoAcoes)
        val temIa = callbacks.onAnalisarIa != null
        val temSecundario = callbacks.onBotaoSecundario != null
        btnIa.visibility = if (temIa) View.VISIBLE else View.GONE
        btnSecundario.visibility = if (temSecundario) View.VISIBLE else View.GONE
        espaco.visibility = if (temIa && temSecundario) View.VISIBLE else View.GONE
        config.rotuloBotaoSecundario?.let { btnSecundario.text = it }
        btnIa.setOnClickListener {
            folha.dismiss()
            callbacks.onAnalisarIa?.invoke()
        }
        btnSecundario.setOnClickListener {
            folha.dismiss()
            callbacks.onBotaoSecundario?.invoke()
        }
    }

    private fun vincularLista(
        vista: View,
        config: ElencoSheetConfig,
        callbacks: ElencoSheetCallbacks,
        folha: BottomSheetDialog
    ) {
        val rv = vista.findViewById<RecyclerView>(R.id.rvElencoPersonagens)
        rv.layoutManager = LinearLayoutManager(activity)
        val itens = config.result.speakers.map { speaker ->
            ItemElenco(
                speaker = speaker,
                genero = config.generos[speaker.id] ?: SpeakerGender.UNKNOWN,
                falaExemplo = primeiraFalaDoPersonagem(config.result, speaker.id),
                nomeVoz = resolverRotuloVoz(activity, speaker)
            )
        }
        lateinit var adapter: ElencoPersonagensAdapter
        adapter = ElencoPersonagensAdapter(
            activity = activity,
            itens = itens,
            emPrevia = { previa.idAtivo },
            onClicarVoz = { speaker ->
                folha.dismiss()
                callbacks.onClicarPersonagem(speaker)
            },
            onAlternarPrevia = { item ->
                val vozId = item.speaker.voiceId?.takeIf { it.isNotBlank() } ?: config.narratorVoiceId
                val fala = item.falaExemplo ?: item.speaker.name
                previa.alternar(
                    item.speaker.id,
                    vozId,
                    config.narratorEngine,
                    fala,
                    item.speaker.voiceProfile
                ) {
                    adapter.notifyDataSetChanged()
                }
            }
        )
        rv.adapter = adapter
    }
}

private data class ItemElenco(
    val speaker: DetectedSpeaker,
    val genero: SpeakerGender,
    val falaExemplo: String?,
    val nomeVoz: String
)

private class ElencoPersonagensAdapter(
    private val activity: AppCompatActivity,
    private val itens: List<ItemElenco>,
    private val emPrevia: () -> String?,
    private val onClicarVoz: (DetectedSpeaker) -> Unit,
    private val onAlternarPrevia: (ItemElenco) -> Unit
) : RecyclerView.Adapter<ElencoPersonagensAdapter.Holder>() {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val tvNome: TextView = view.findViewById(R.id.tvElencoNome)
        val tvMeta: TextView = view.findViewById(R.id.tvElencoMeta)
        val tvFala: TextView = view.findViewById(R.id.tvElencoFala)
        val btnVoz: Button = view.findViewById(R.id.btnElencoVoz)
        val btnPrevia: Button = view.findViewById(R.id.btnElencoPrevia)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_elenco_personagem, parent, false))

    override fun getItemCount(): Int = itens.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = itens[position]
        holder.tvNome.text = item.speaker.name
        holder.tvMeta.text = activity.getString(
            R.string.elenco_fala_meta,
            item.speaker.utteranceCount,
            rotuloGeneroElenco(activity, item.genero)
        )
        if (item.falaExemplo.isNullOrBlank()) {
            holder.tvFala.visibility = View.GONE
        } else {
            holder.tvFala.visibility = View.VISIBLE
            holder.tvFala.text = "“${item.falaExemplo}”"
        }
        holder.btnVoz.text = item.nomeVoz
        holder.btnVoz.setOnClickListener { onClicarVoz(item.speaker) }
        val ativo = emPrevia() == item.speaker.id
        holder.btnPrevia.text = if (ativo) "■" else "▶"
        holder.btnPrevia.setOnClickListener { onAlternarPrevia(item) }
    }
}

internal class PreviaFalaElenco(private val activity: AppCompatActivity) {
    private val appPrefs by lazy { AppPrefs(activity) }
    private val pythonEngine by lazy { PythonEngineUseCase(activity.applicationContext) }
    private val amostraUseCase by lazy { AmostraVozUseCase(activity.application, pythonEngine) }
    private val agudos = AgudosNoEqualizador()
    private var job: Job? = null
    private var player: MediaPlayer? = null
    private var aoMudarAtual: (() -> Unit)? = null
    private var ultimaChaveAmostra: Triple<String, String, String>? = null
    private var ultimoCaminhoAmostra: String? = null

    var idAtivo: String? = null
        private set

    fun parar() {
        job?.cancel()
        job = null
        runCatching { agudos.liberar() }
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        val mudou = idAtivo != null
        idAtivo = null
        if (mudou) aoMudarAtual?.invoke()
        aoMudarAtual = null
    }

    @Suppress("LongParameterList")
    fun alternar(
        speakerId: String,
        voiceId: String,
        fallbackEngine: String,
        fala: String,
        perfilVoz: PerfilVozPersonagem? = null,
        aoMudar: () -> Unit
    ) {
        val mesmo = idAtivo == speakerId
        parar()
        if (!mesmo) {
            idAtivo = speakerId
            aoMudarAtual = aoMudar
            aoMudar()
            job = activity.lifecycleScope.launch {
                gerarETocar(speakerId, voiceId, fallbackEngine, fala, perfilVoz)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun gerarETocar(
        speakerId: String,
        voiceId: String,
        fallbackEngine: String,
        fala: String,
        perfilVoz: PerfilVozPersonagem?
    ) {
        try {
            val chaveAmostra = Triple(voiceId, fallbackEngine, fala)
            val cache = ultimoCaminhoAmostra?.takeIf {
                ultimaChaveAmostra == chaveAmostra && java.io.File(it).isFile
            }
            if (cache != null) {
                if (idAtivo == speakerId) tocarArquivo(cache, perfilVoz)
                return
            }
            val motor = VoiceCatalog.effectiveEngine(voiceId, fallbackEngine)
            val chave = SecurePreferences.getGeminiKeys(activity)
            val res = amostraUseCase.gerar(
                voz = voiceId,
                ritmo = appPrefs.ritmo,
                motor = motor,
                chaveGemini = chave,
                texto = fala,
                comparar = true
            )
            if (idAtivo == speakerId) {
                if (res is ResultadoAmostra.Pronta) {
                    ultimaChaveAmostra = chaveAmostra
                    ultimoCaminhoAmostra = res.caminho
                }
                aplicarResultadoPrevia(res, perfilVoz)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            parar()
        }
    }

    private fun aplicarResultadoPrevia(res: ResultadoAmostra, perfilVoz: PerfilVozPersonagem?) {
        when (res) {
            is ResultadoAmostra.Pronta -> tocarArquivo(res.caminho, perfilVoz)
            is ResultadoAmostra.Falha -> {
                Toast.makeText(activity, res.mensagem, Toast.LENGTH_SHORT).show()
                parar()
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun tocarArquivo(caminho: String, perfilVoz: PerfilVozPersonagem?) {
        try {
            val mp = MediaPlayer()
            mp.setDataSource(caminho)
            mp.setOnCompletionListener { parar() }
            mp.setOnErrorListener { _, _, _ ->
                parar()
                true
            }
            mp.prepare()
            if (perfilVoz?.ativo == true) {
                runCatching {
                    val params = mp.playbackParams
                    params.pitch = perfilVoz.fatorDeTom
                    params.speed = perfilVoz.fatorVelocidade
                    mp.playbackParams = params
                }
                if (perfilVoz.agudosDb > 0) {
                    agudos.aplicar(mp.audioSessionId, perfilVoz.agudosDb)
                }
            }
            mp.start()
            player = mp
        } catch (_: Exception) {
            parar()
        }
    }
}

private fun resolverRotuloVoz(activity: AppCompatActivity, speaker: DetectedSpeaker): String {
    val base = resolverNomeVoz(activity, speaker.voiceId)
    val resumo = speaker.voiceProfile?.resumoCurto()
    return if (resumo == null) base else "$base · $resumo"
}

private fun resolverNomeVoz(activity: AppCompatActivity, voiceId: String?): String {
    if (voiceId.isNullOrBlank()) return activity.getString(R.string.character_voice_narrator)
    return VoiceCatalog.findAny(voiceId)?.name
        ?: AndroidVoiceId.decode(voiceId)?.second
        ?: voiceId
}

private fun rotuloGeneroElenco(activity: AppCompatActivity, genero: SpeakerGender): String = when (genero) {
    SpeakerGender.FEMALE -> activity.getString(R.string.character_gender_female)
    SpeakerGender.MALE -> activity.getString(R.string.character_gender_male)
    SpeakerGender.UNKNOWN -> activity.getString(R.string.character_gender_unknown)
}
