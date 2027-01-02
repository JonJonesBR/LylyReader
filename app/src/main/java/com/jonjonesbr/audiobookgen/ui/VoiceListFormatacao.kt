package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.text.format.Formatter
import androidx.recyclerview.widget.DiffUtil
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.EstimativaDeGeracao
import com.jonjonesbr.audiobookgen.domain.RitmoMedidoMotor
import com.jonjonesbr.audiobookgen.tts.MossCustomVoices
import com.jonjonesbr.audiobookgen.tts.NeuTtsCustomVoices
import com.jonjonesbr.audiobookgen.tts.PhononVozes
import com.jonjonesbr.audiobookgen.tts.PocketCustomVoices
import com.jonjonesbr.audiobookgen.tts.SupertonicCustomStyles
import com.jonjonesbr.audiobookgen.tts.ZonosVozes
import com.jonjonesbr.audiobookgen.util.GruposVozesPorIdioma
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import com.jonjonesbr.audiobookgen.util.OrdemDasVozes
import com.jonjonesbr.audiobookgen.util.PerfilRecomendacao
import com.jonjonesbr.audiobookgen.util.SecaoDaVoz
import com.jonjonesbr.audiobookgen.util.TextoDaListaDeVozes
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption

internal enum class FiltroCategoria { TODAS, PRONTAS, OFFLINE, ONLINE }

/** Linhas exibidas no seletor de vozes (cabeçalho de seção ou opção de voz). */
internal sealed class VoiceRow {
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

internal class EstadoListaVozes(
    val selectedVoiceId: () -> String?,
    val favoritas: () -> Set<String>,
    val estimativaRitmo: () -> EstimativaDeGeracao,
    val isModeloPronto: (VoiceOption) -> Boolean,
    val faseDaAmostra: (String) -> FaseDaAmostra,
    val nomeDoIdioma: (String?) -> String,
    val podeFazerPrevia: () -> Boolean,
)

internal class AcoesListaVozes(
    val aoAlterarExpansao: (outrasExpandidas: Boolean, maisMotoresExpandidos: Boolean) -> Unit,
    val aoAlternarFavorita: (voiceId: String, nomeExibido: String) -> Unit,
    val aoExcluirClonada: (VoiceOption) -> Unit,
    val aoSelecionarVoz: (VoiceOption) -> Unit,
    val aoClicarPrevia: (VoiceOption) -> Unit,
    val aoPararPrevia: () -> Unit,
    val aoMudarListaVazia: (Boolean) -> Unit,
)

internal data class FiltroAtualLista(
    val grupos: GruposVozesPorIdioma,
    val query: String,
    val categoria: FiltroCategoria,
    val outrasExpandidas: Boolean,
    val maisMotoresExpandidos: Boolean,
)

internal object VoiceListFormatacao {
    internal const val SECTION_KEY_OTHER_LANGUAGES = "outras_idiomas"
    internal const val SECTION_KEY_MORE_ENGINES = "mais_motores"

    // Valores de android.speech.tts.Voice.QUALITY_HIGH e QUALITY_NORMAL
    private const val QUALIDADE_ALTA = 400
    private const val QUALIDADE_NORMAL = 300
    private const val BYTES_POR_MB = 1_000_000L

    fun ehExcluivel(voice: VoiceOption): Boolean = when {
        PocketCustomVoices.isCustom(voice.id) -> true
        MossCustomVoices.isCustom(voice.id) -> true
        NeuTtsCustomVoices.isCustom(voice.id) -> true
        else -> SupertonicCustomStyles.isCustom(voice.id)
    }

    fun nomeSemMotor(ctx: Context, voice: VoiceOption): String {
        val motor = TextoDaListaDeVozes.rotuloDoMotor(voice, ctx.getString(R.string.voice_motor_importada))
        return TextoDaListaDeVozes.nomeSemMotor(voice.nomeExibido(ctx), motor.orEmpty())
    }

    /** Linha 2 da voz: idioma (se [row.comIdioma]), motor, gênero e conexão (se [row.mostrarConexao]). */
    @Suppress("CyclomaticComplexMethod")
    fun linhaDeDetalhe(ctx: Context, estado: EstadoListaVozes, row: VoiceRow.Voice): String {
        val voice = row.option
        val ritmo = when (estado.estimativaRitmo().ritmoMedido(voice.id, ehGemini = voice.engine == "gemini")) {
            RitmoMedidoMotor.TEMPO_REAL -> ctx.getString(R.string.voz_ritmo_tempo_real)
            RitmoMedidoMotor.MODERADO -> ctx.getString(R.string.voz_ritmo_moderado)
            RitmoMedidoMotor.LENTO -> ctx.getString(R.string.voz_ritmo_lento)
            null -> null
        }
        val rotuloIdioma = if (voice.language == "multilingual") {
            ctx.getString(R.string.voice_language_multilingual)
        } else {
            estado.nomeDoIdioma(voice.language)
        }
        if (voice.engine == "android") {
            val qualidade = when {
                voice.qualidade >= QUALIDADE_ALTA -> ctx.getString(R.string.voz_qualidade_alta)
                voice.qualidade >= QUALIDADE_NORMAL -> ctx.getString(R.string.voz_qualidade_normal)
                else -> null
            }
            val conexao = ctx.getString(
                if (voice.precisaInternet) R.string.voice_precisa_internet else R.string.voice_offline
            )
            val sistema = if (voice.precisaBaixarNoSistema) {
                ctx.getString(R.string.voice_precisa_baixar_no_sistema)
            } else {
                null
            }
            return TextoDaListaDeVozes.linhaDeDetalhe(rotuloIdioma, qualidade, conexao, sistema, ritmo)
        }
        val online = NetworkStatus.engineRequiresNetwork(voice.engine)
        val precisaBaixar = !online && !estado.isModeloPronto(voice)
        val rotuloBaixar = if (precisaBaixar) {
            val mb = VoiceCatalog.pacoteDaVoz(voice.id)?.tamanhoDownloadMb ?: 0
            if (mb <= 0) {
                ctx.getString(R.string.voice_precisa_baixar)
            } else {
                val tamanho = Formatter.formatShortFileSize(ctx, mb.toLong() * BYTES_POR_MB)
                ctx.getString(R.string.voice_precisa_baixar_tamanho, tamanho)
            }
        } else {
            null
        }
        val motor = TextoDaListaDeVozes.rotuloDoMotor(voice, ctx.getString(R.string.voice_motor_importada))
        val (detalheExtra, perfil) = extrasDeDetalhe(ctx, voice)
        val genero = if (voice.generoConhecido) {
            ctx.getString(if (voice.isMale) R.string.voice_gender_male else R.string.voice_gender_female)
        } else {
            null
        }
        val conexao = if (row.mostrarConexao) {
            ctx.getString(if (online) R.string.voice_precisa_internet else R.string.voice_offline)
        } else {
            null
        }
        return TextoDaListaDeVozes.linhaDeDetalhe(
            if (row.comIdioma) rotuloIdioma else null,
            motor,
            detalheExtra,
            perfil,
            genero,
            conexao,
            rotuloBaixar,
            ritmo,
        )
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    fun montarLinhas(ctx: Context, estado: EstadoListaVozes, filtro: FiltroAtualLista): List<VoiceRow> {
        val favoritas = estado.favoritas()
        val selectedId = estado.selectedVoiceId()
        val semFiltro = filtro.query.isBlank() && filtro.categoria == FiltroCategoria.TODAS
        val vozAtual = if (semFiltro) {
            (filtro.grupos.recomendadas + filtro.grupos.outras).firstOrNull { it.id == selectedId }
        } else {
            null
        }
        val idNoTopo = vozAtual?.id
        val filtrarLista: (List<VoiceOption>) -> List<VoiceOption> = { lista ->
            lista.filter { voice ->
                val catOk = when (filtro.categoria) {
                    FiltroCategoria.TODAS -> true
                    FiltroCategoria.PRONTAS -> NetworkStatus.engineRequiresNetwork(voice.engine) ||
                        estado.isModeloPronto(voice)
                    FiltroCategoria.OFFLINE -> !NetworkStatus.engineRequiresNetwork(voice.engine)
                    FiltroCategoria.ONLINE -> NetworkStatus.engineRequiresNetwork(voice.engine)
                }
                val motor = TextoDaListaDeVozes.rotuloDoMotor(
                    voice, ctx.getString(R.string.voice_motor_importada)
                )
                val (detalheExtra, perfil) = extrasDeDetalhe(ctx, voice)
                catOk && (
                    filtro.query.isBlank() || TextoDaListaDeVozes.correspondeBusca(
                        filtro.query,
                        voice.nomeExibido(ctx),
                        motor,
                        detalheExtra,
                        perfil,
                        estado.nomeDoIdioma(voice.language),
                        voice.language
                    )
                )
            }.filterNot { it.id == idNoTopo }
        }
        val linhaDaVoz: (VoiceOption, Boolean, Boolean) -> VoiceRow.Voice = { voice, comIdioma, mostrarConexao ->
            VoiceRow.Voice(
                voice,
                comIdioma,
                mostrarConexao,
                favorita = voice.id in favoritas,
                pronto = estado.isModeloPronto(voice),
            )
        }
        val recomendadas = filtrarLista(filtro.grupos.recomendadas)
        val alternativas = filtrarLista(filtro.grupos.outras)
        val result = mutableListOf<VoiceRow>()

        if (vozAtual != null) {
            val emOutrosIdiomas = filtro.grupos.outras.any { it.id == vozAtual.id }
            result += VoiceRow.Section(ctx.getString(R.string.voice_section_em_uso))
            result += linhaDaVoz(vozAtual, emOutrosIdiomas, true)
        }
        if (semFiltro && filtro.grupos.recomendadas.isEmpty() && alternativas.isNotEmpty()) {
            result += VoiceRow.Section(
                ctx.getString(
                    R.string.voice_no_recommended_for_language,
                    estado.nomeDoIdioma(filtro.grupos.idiomaPreferido)
                )
            )
        }
        val ehPropria: (VoiceOption) -> Boolean = { voice ->
            val pacote = VoiceCatalog.pacoteDaVoz(voice.id)
            ehExcluivel(voice) || (pacote != null && pacote.download == null)
        }
        OrdemDasVozes.emSecoes(recomendadas, favoritas, ehPropria, estado.isModeloPronto).forEach { grupo ->
            val semSecao = grupo.secao == SecaoDaVoz.SEM_SECAO
            val comConexao = semSecao || grupo.secao == SecaoDaVoz.FAVORITAS
            if (grupo.secao == SecaoDaVoz.MAIS_MOTORES) {
                val expandido = !semFiltro || filtro.maisMotoresExpandidos
                result += VoiceRow.Section(
                    label = ctx.getString(R.string.voice_section_mais_motores_count, grupo.vozes.size),
                    expandable = semFiltro,
                    expanded = expandido,
                    expandKey = SECTION_KEY_MORE_ENGINES
                )
                if (expandido) {
                    result += grupo.vozes.map { linhaDaVoz(it, false, false) }
                }
            } else {
                val titulo = when (grupo.secao) {
                    SecaoDaVoz.FAVORITAS -> ctx.getString(R.string.voice_section_favoritas)
                    SecaoDaVoz.SUAS_VOZES -> ctx.getString(R.string.voice_section_suas)
                    SecaoDaVoz.RECOMENDADAS -> ctx.getString(R.string.voice_section_recomendadas)
                    SecaoDaVoz.NO_APARELHO -> ctx.getString(R.string.voice_section_aparelho)
                    SecaoDaVoz.MAIS_MOTORES -> ctx.getString(R.string.voice_section_mais_motores)
                    SecaoDaVoz.ONLINE -> ctx.getString(R.string.voice_section_online)
                    SecaoDaVoz.SEM_SECAO -> ctx.getString(
                        R.string.voice_recommended_for_language,
                        estado.nomeDoIdioma(filtro.grupos.idiomaPreferido)
                    )
                }
                result += VoiceRow.Section(titulo)
                result += grupo.vozes.map { linhaDaVoz(it, it.engine == "android", comConexao) }
            }
        }
        if (alternativas.isNotEmpty()) {
            val expandido = !semFiltro || filtro.outrasExpandidas
            val estaPronta: (VoiceOption) -> Boolean = { OrdemDasVozes.estaPronta(it, estado.isModeloPronto) }
            val ordenadas = OrdemDasVozes.ordenar(alternativas, favoritas, estaPronta)
            result += VoiceRow.Section(
                label = ctx.getString(R.string.voice_other_languages_count, ordenadas.size),
                expandable = semFiltro,
                expanded = expandido,
                expandKey = SECTION_KEY_OTHER_LANGUAGES
            )
            if (expandido) {
                result += ordenadas.map { linhaDaVoz(it, true, true) }
            }
        }
        return result
    }

    fun calcularDiff(antigos: List<VoiceRow>, novos: List<VoiceRow>): DiffUtil.DiffResult {
        val chave: (VoiceRow) -> String = { row ->
            when (row) {
                is VoiceRow.Section -> "s:${row.expandKey ?: row.label}"
                is VoiceRow.Voice -> "v:${row.option.id}"
            }
        }
        return DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = antigos.size
            override fun getNewListSize(): Int = novos.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                chave(antigos[oldPos]) == chave(novos[newPos])
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                antigos[oldPos] == novos[newPos]
        })
    }

    private fun extrasDeDetalhe(ctx: Context, voice: VoiceOption): Pair<String?, String?> {
        val detalhe = when (voice.engine) {
            "phonon" -> ctx.getString(
                if (PhononVozes.ehPacotePt(voice.id)) R.string.voice_phonon_ptbr
                else R.string.voice_phonon_multilingue
            )
            "zonos" -> ZonosVozes.rotuloEstilo(ZonosVozes.spec(voice.id)?.estilo)?.let { ctx.getString(it) }
            else -> null
        }
        val perfil = when (OrdemDasVozes.perfilRecomendado(voice)) {
            PerfilRecomendacao.EQUILIBRADO -> ctx.getString(R.string.voice_perfil_equilibrado)
            PerfilRecomendacao.EXPRESSIVO_PT_BR -> ctx.getString(R.string.voice_perfil_expressivo_ptbr)
            PerfilRecomendacao.ULTRALEVE -> ctx.getString(R.string.voice_perfil_ultraleve)
            PerfilRecomendacao.PREMIUM -> ctx.getString(R.string.voice_perfil_premium)
            null -> null
        }
        return detalhe to perfil
    }
}
