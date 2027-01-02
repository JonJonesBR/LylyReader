package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.VelocidadePorVoz
import com.jonjonesbr.audiobookgen.domain.FalaNoTrecho
import com.jonjonesbr.audiobookgen.domain.OfflineSpeakerAttributor
import com.jonjonesbr.audiobookgen.domain.PerfilAudioLivro
import com.jonjonesbr.audiobookgen.domain.PerfilVozPersonagem
import com.jonjonesbr.audiobookgen.player.TimbreVoz
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import com.jonjonesbr.audiobookgen.util.VoiceCatalog

/**
 * Perfil do livro na leitura guiada (voz/motor, velocidade e ajustes de áudio/timbre por documento,
 * com fallback nas preferências globais). Saiu do [GuidedPlayerManager], que controla a reprodução.
 */
@Suppress("TooManyFunctions") // perfil do livro, timbre e tom das falas: um assunto só
internal class PerfilDaLeituraGuiada(
    private val context: Context,
    private val appPrefs: AppPrefs,
    private val callbacks: Callbacks
) {
    private companion object {
        const val LIMITE_TOM_TOTAL_MEIOS_TONS = 12
        const val LIMITE_AGUDOS_TOTAL_DB = 16
        /** "Diálogos com mais vida": fala um semitom acima (2 meios-tons) e 6% mais rápida que a narração. */
        const val TOM_EXTRA_DIALOGOS_VIVOS = 2
        const val FATOR_VELOCIDADE_DIALOGOS_VIVOS = 1.06f
    }

    /** Ações sobre o player/preparo em curso disparadas quando o perfil ou o timbre mudam. */
    class Callbacks(
        val cancelarPreparo: () -> Unit,
        val aplicarVelocidadeAoVivo: (mult: Float) -> Unit,
        val aplicarTimbreNoPlayer: (timbre: TimbreVoz) -> Unit
    )

    // Multiplicador de velocidade ao vivo (controlado na leitura guiada), persistido.
    var speedMultiplier: Float = appPrefs.guidedSpeedMult
        private set

    // Voz/motor específicos do livro em leitura (perfil por documento, ver GuidedBookPrefsStore) —
    // têm prioridade sobre AppPrefs.vozSelecionada/motorTts (globais); null cai no fallback global.
    private var vozOverride: String? = null
    private var motorOverride: String? = null

    // Ajustes de áudio só deste livro ("Só neste livro" em Voz e motor); null usa os globais.
    private var perfilAudio: PerfilAudioLivro? = null

    private var timbreAplicado: TimbreVoz? = null

    /** Carrega os perfis de voz/velocidade e áudio salvos para o livro indicado. */
    fun carregarPara(caminhoArquivo: String) {
        val prefsLivro = GuidedBookPrefsStore.load(context, caminhoArquivo)
        vozOverride = prefsLivro?.voz
        motorOverride = prefsLivro?.motor
        val (voz, motor) = vozEMotorAtuais()
        speedMultiplier = prefsLivro?.speedMult ?: appPrefs.guidedSpeedMultPara(motor, voz)
        perfilAudio = GuidedBookAudioStore.load(context, caminhoArquivo)
        fixarTimbre(timbreAtual())
    }

    /** Atualiza a velocidade ao vivo e a guarda no perfil do livro e na família da voz atual. */
    fun definirVelocidade(mult: Float, caminhoArquivo: String) {
        speedMultiplier = mult
        val (voz, motor) = vozEMotorAtuais()
        appPrefs.lembrarVelocidadeGuiada(motor, voz, mult)
        callbacks.aplicarVelocidadeAoVivo(mult)
        salvarPrefsDoLivro(caminhoArquivo)
    }

    /** Registra a voz escolhida pelo usuário para o livro em leitura (perfil por documento). */
    fun registrarVozEscolhida(vozId: String, motor: String, caminhoArquivo: String) {
        callbacks.cancelarPreparo()
        val familiaAntes = vozOverride?.let { VelocidadePorVoz.familia(motorOverride ?: appPrefs.motorTts, it) }
        vozOverride = vozId
        motorOverride = motor
        acompanharVelocidadeDaFamilia(familiaAntes, motor, vozId)
        salvarPrefsDoLivro(caminhoArquivo)
    }

    /**
     * Relê o perfil do livro depois que "Voz e velocidade deste livro" (menu ⋮) o gravou direto no store:
     * aplica já a velocidade e, com voz nova, a próxima unidade sai nela. Sem isso, a escolha só valia ao
     * reabrir o livro e era desfeita pelo próximo [salvarPrefsDoLivro] com os valores da memória.
     */
    fun recarregarPerfilDoLivro(caminhoArquivo: String) {
        if (caminhoArquivo.isBlank()) return
        val prefsLivro = GuidedBookPrefsStore.load(context, caminhoArquivo) ?: return
        if (prefsLivro.voz != vozOverride || prefsLivro.motor != motorOverride) {
            callbacks.cancelarPreparo()
            vozOverride = prefsLivro.voz
            motorOverride = prefsLivro.motor
        }
        if (prefsLivro.speedMult != speedMultiplier) {
            speedMultiplier = prefsLivro.speedMult
            callbacks.aplicarVelocidadeAoVivo(speedMultiplier)
        }
    }

    /**
     * Voz de outra família de vozes: a velocidade passa para a dela (a última ajustada nela, ou o padrão dela).
     * Na mesma família, a velocidade fica. Sem voz própria do livro ([familiaAntes] nulo), não dá para comparar,
     * porque o seletor grava a voz global antes de chegar aqui; então vale a velocidade da família da voz nova.
     */
    private fun acompanharVelocidadeDaFamilia(familiaAntes: String?, motorNovo: String, vozNova: String) {
        if (familiaAntes == VelocidadePorVoz.familia(motorNovo, vozNova)) return
        val nova = appPrefs.guidedSpeedMultPara(motorNovo, vozNova)
        if (nova != speedMultiplier) {
            speedMultiplier = nova
            callbacks.aplicarVelocidadeAoVivo(nova)
        }
    }

    /** Voz/motor efetivos para a síntese: perfil do livro, com fallback nas prefs globais. */
    fun vozEMotorAtuais(): Pair<String, String> {
        val motor = motorOverride ?: appPrefs.motorTts
        val vozBruta = vozOverride
            ?: VoiceCatalog.vozCompativelComMotor(appPrefs.vozSelecionada, motor)
            ?: VoiceCatalog.defaultFor(motor).id
        val voz = ParadeeVozes.migrarVozKokoroRemovida(vozBruta)
        return voz to motor
    }

    /** Ajustes de áudio em vigor para este livro: o perfil dele, ou os globais de Configurações › Áudio. */
    fun ajustesDeAudio(): PerfilAudioLivro = perfilAudio ?: PerfilAudioLivro(
        tomMeiosTons = appPrefs.tomVozMeiosTons,
        agudosDb = appPrefs.suavizarAgudosDb,
        tomNasFalasMeiosTons = appPrefs.tomNasFalasMeiosTons,
        pausaFinalFraseMs = appPrefs.pausaFinalFraseMs,
        bufferAdiante = appPrefs.bufferParagrafosAdiante
    )

    fun temPerfilDeAudio(): Boolean = perfilAudio != null

    /** `null` apaga o perfil do livro (volta aos ajustes globais). Aplica o timbre na hora. */
    fun definirPerfilDeAudio(perfil: PerfilAudioLivro?, caminhoArquivo: String) {
        perfilAudio = perfil
        GuidedBookAudioStore.save(context, caminhoArquivo, perfil)
        aplicarTimbre()
    }

    fun timbreAtual(): TimbreVoz = ajustesDeAudio().let {
        TimbreVoz(it.tomMeiosTons, it.agudosDb)
    }

    /** Aplica já o timbre salvo nas preferências ao áudio em reprodução (diálogo de timbre). */
    fun aplicarTimbre() {
        fixarTimbre(timbreAtual())
    }

    fun fixarTimbre(timbre: TimbreVoz) {
        timbreAplicado = timbre
        callbacks.aplicarTimbreNoPlayer(timbre)
    }

    /**
     * Timbre da oração/parágrafo prestes a tocar: o do livro, mais o "tom nas falas" quando o trecho é fala
     * ou citação (o narrador "faz a voz" do personagem). [partes] vem da análise do parágrafo, null = sem fala.
     * Com "Diálogos com mais vida", a fala sobe mais um pouco. Devolve o fator de velocidade do trecho:
     * a fala, nesse modo, também fica um pouco mais rápida que a narração.
     */
    fun aplicarTimbreDoTrecho(
        partes: List<OfflineSpeakerAttributor.ParagraphPart>?,
        ini: Int,
        tamanho: Int,
        total: Int
    ): Float {
        val vivos = appPrefs.dialogosVivos
        val tomFalas = ajustesDeAudio().tomNasFalasMeiosTons + if (vivos) TOM_EXTRA_DIALOGOS_VIVOS else 0
        var timbre = timbreAtual()
        val ehFala = tomFalas != 0 && partes != null && FalaNoTrecho.ehFala(partes, ini, tamanho, total)
        if (ehFala) {
            timbre = timbre.copy(
                meiosTons = (timbre.meiosTons + tomFalas)
                    .coerceIn(-LIMITE_TOM_TOTAL_MEIOS_TONS, LIMITE_TOM_TOTAL_MEIOS_TONS)
            )
        }
        if (timbre != timbreAplicado) fixarTimbre(timbre)
        return if (ehFala && vivos) FATOR_VELOCIDADE_DIALOGOS_VIVOS else 1f
    }

    /**
     * Fator de fala de uma unidade: o timbre do personagem quando a unidade tem perfil de voz, senão o timbre do
     * trecho (com as falas, quando há atribuição). Mesma escolha que [GuidedPlayerManager] fazia em cada unidade.
     */
    fun fatorDaFala(
        perfilVoz: PerfilVozPersonagem?,
        partes: List<OfflineSpeakerAttributor.ParagraphPart>?,
        ini: Int,
        tamanho: Int,
        total: Int
    ): Float = if (perfilVoz != null) {
        aplicarTimbreDoPersonagem(perfilVoz)
    } else {
        aplicarTimbreDoTrecho(partes, ini, tamanho, total)
    }

    /**
     * Aplica o timbre do livro somado ao perfil personalizado de um personagem (tom e agudos) e
     * devolve o fator relativo de velocidade/entonação do personagem (1,0 quando sem alteração).
     */
    fun aplicarTimbreDoPersonagem(perfilVoz: PerfilVozPersonagem?): Float {
        val base = timbreAtual()
        val efetivo = if (perfilVoz?.ativo == true) {
            TimbreVoz(
                meiosTons = (base.meiosTons + perfilVoz.tomMeiosTons)
                    .coerceIn(-LIMITE_TOM_TOTAL_MEIOS_TONS, LIMITE_TOM_TOTAL_MEIOS_TONS),
                agudosDb = (base.agudosDb + perfilVoz.agudosDb).coerceIn(0, LIMITE_AGUDOS_TOTAL_DB)
            )
        } else {
            base
        }
        if (efetivo != timbreAplicado) fixarTimbre(efetivo)
        return perfilVoz?.fatorVelocidade ?: 1f
    }

    fun partesParaTomDasFalas(paragrafo: String): List<OfflineSpeakerAttributor.ParagraphPart>? =
        if (ajustesDeAudio().tomNasFalasMeiosTons == 0 && !appPrefs.dialogosVivos) {
            null
        } else {
            OfflineSpeakerAttributor.partsOf(paragrafo)
        }

    // Salva sempre a voz/motor EFETIVOS (override do livro, se houver, senão o global vigente
    // no momento) — assim um ajuste só de velocidade (sem nunca trocar de voz) ainda grava um
    // perfil completo e coerente para o livro, em vez de exigir as duas escolhas antes de salvar.
    private fun salvarPrefsDoLivro(caminhoArquivo: String) {
        if (caminhoArquivo.isBlank()) return
        val (voz, motor) = vozEMotorAtuais()
        GuidedBookPrefsStore.save(context, caminhoArquivo, voz, motor, speedMultiplier)
    }
}
