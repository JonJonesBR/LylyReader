package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.domain.CoresApp
import com.jonjonesbr.audiobookgen.domain.CoresLeitura
import com.jonjonesbr.audiobookgen.domain.PaletaFavorita

import com.jonjonesbr.audiobookgen.domain.EstiloDeRitmo
import com.jonjonesbr.audiobookgen.domain.MetaDiaria
import org.json.JSONArray
import org.json.JSONObject

private const val CAMPO_VOZES_FAVORITAS = "vozes_favoritas"
private const val CAMPO_META = "meta_diaria_min"

/** Tetos folgados (há poucas centenas de vozes): só barram um backup adulterado. */
internal const val MAX_VOZES_FAVORITAS = 2000
internal const val MAX_ID_VOZ_FAVORITA = 200

/**
 * Serializa/aplica as prefs do app ([AppPrefs]) em JSON. Fonte única de verdade do conjunto
 * de campos exportados — usada tanto pela exportação de configurações isolada quanto pelo
 * backup completo (Fase 5), pra não divergir entre os dois pontos de uso.
 */
object AppPrefsBackup {
    fun paraJson(appPrefs: AppPrefs): JSONObject {
        return JSONObject().apply {
            put("ritmo", appPrefs.ritmo)
            put(CAMPO_META, appPrefs.metaDiaria?.minutos ?: 0)
            put("motor_tts", appPrefs.motorTts)
            put("voz_selecionada", appPrefs.vozSelecionada ?: "")
            put(CAMPO_VOZES_FAVORITAS, JSONArray(appPrefs.vozesFavoritas.sorted()))
            put("pausa_ms", appPrefs.pausaMs)
            put("supertonic_steps", appPrefs.supertonicSteps)
            put("pocket_passos", appPrefs.pocketPassos)
            put("pocket_expressividade", appPrefs.pocketExpressividade)
            put("vits_variacao", appPrefs.vitsVariacao)
            put("estilo_ritmo", appPrefs.estiloDeRitmo.id)
            // Legado (não é mais lido pela leitura guiada): mantido no backup para quem restaura versões antigas.
            put("entonacao_continua", appPrefs.entonacaoContinua)
            put("acabamento_audio", appPrefs.acabamentoAudio)
            put("dialogos_vivos", appPrefs.dialogosVivos)
            put("folga_frases_curtas", appPrefs.folgaFrasesCurtas)
            put("teto_cache_audio_mb", appPrefs.tetoCacheAudioMb)
            put("timbre_tom_meios_tons", appPrefs.tomVozMeiosTons)
            put("timbre_agudos_db", appPrefs.suavizarAgudosDb)
            put("timbre_tom_falas", appPrefs.tomNasFalasMeiosTons)
            put("gemini_modelo_analise", appPrefs.geminiModeloAnalise)
            // Destino de IA (ia_provedor, ia_personalizada_url, ia_personalizada_modelo) e de TTS
            // personalizado (openai_tts_url/model/voices/instructions) ficam só neste aparelho.
            put("pronuncias_json", appPrefs.pronunciasJson)
            // pasta_destino fica de fora: é uma permissão de pasta (SAF) que só vale neste aparelho e nesta instalação.
            put("guided_speed_mult", appPrefs.guidedSpeedMult.toDouble())
            put(
                "guided_speed_familias",
                JSONObject(appPrefs.velocidadesGuiadasPorFamilia().mapValues { it.value.toDouble() })
            )
            put("player_audiotrack", appPrefs.playerAudioTrack)
            put("onboarding_done", appPrefs.onboardingDone)
            put("voice_download_onboarding_done", appPrefs.voiceDownloadOnboardingDone)
            put("aviso_voz_generica_dispensado", appPrefs.avisoVozGenericaDispensado)
            put("blacklist_words", appPrefs.blacklistWordsJson)
            put("reader_fonte", appPrefs.readerFonte.toDouble())
            put("reader_espacamento", appPrefs.readerEspacamento.toDouble())
            put("cores_app", appPrefs.coresApp.json())
            put("cores_leitura", appPrefs.coresLeitura.json())
            put("paletas_favoritas", JSONArray(appPrefs.paletasFavoritas.map { it.json() }))
            put("reader_tema", appPrefs.readerTema)
            put("reader_cor_destaque", appPrefs.readerCorDestaque)
        }
    }

    fun aplicar(appPrefs: AppPrefs, json: JSONObject) {
        val minutos = json.optInt(CAMPO_META, -1)
        if (minutos in 0..MetaDiaria.MAX_MINUTOS) appPrefs.metaDiaria = MetaDiaria.deMinutos(minutos)
        if (json.has("ritmo")) appPrefs.ritmo = json.optInt("ritmo", appPrefs.ritmo)
        if (json.has("motor_tts")) appPrefs.motorTts = json.optString("motor_tts", appPrefs.motorTts)
        if (json.has("voz_selecionada")) {
            val voz = json.optString("voz_selecionada", "")
            appPrefs.vozSelecionada = voz.ifEmpty { null }
        }
        if (json.has("pausa_ms")) appPrefs.pausaMs = json.optInt("pausa_ms", appPrefs.pausaMs)
        if (json.has("supertonic_steps")) {
            appPrefs.supertonicSteps = json.optInt("supertonic_steps", appPrefs.supertonicSteps)
        }
        if (json.has("teto_cache_audio_mb")) {
            appPrefs.tetoCacheAudioMb = json.optInt("teto_cache_audio_mb", appPrefs.tetoCacheAudioMb)
        }
        if (json.has("timbre_tom_meios_tons")) {
            appPrefs.tomVozMeiosTons = json.optInt("timbre_tom_meios_tons", appPrefs.tomVozMeiosTons)
        }
        // gemini_modelo_analise só é aplicado se o backup o tiver: um backup antigo não zera o atual.
        if (json.has("gemini_modelo_analise")) {
            appPrefs.geminiModeloAnalise = json.optString("gemini_modelo_analise", "")
        }
        // ia_provedor, ia_personalizada_url e ia_personalizada_modelo (backups antigos) são ignorados
        // para não mudar o destino para onde o texto e a credencial local são enviados.
        if (json.has("timbre_agudos_db")) {
            appPrefs.suavizarAgudosDb = json.optInt("timbre_agudos_db", appPrefs.suavizarAgudosDb)
        }
        if (json.has("timbre_tom_falas")) {
            appPrefs.tomNasFalasMeiosTons = json.optInt("timbre_tom_falas", appPrefs.tomNasFalasMeiosTons)
        }
        if (json.has("pocket_passos")) {
            appPrefs.pocketPassos = json.optInt("pocket_passos", appPrefs.pocketPassos)
        }
        if (json.has("pronuncias_json")) {
            appPrefs.pronunciasJson = json.optString("pronuncias_json", appPrefs.pronunciasJson)
        }
        // player_engine (backups antigos): o ExoPlayer saiu da guiada (rb-13), a chave é ignorada.
        if (json.has("guided_speed_mult")) {
            appPrefs.guidedSpeedMult = json.optDouble(
                "guided_speed_mult",
                appPrefs.guidedSpeedMult.toDouble()
            ).toFloat()
        }
        if (json.has("player_audiotrack")) {
            appPrefs.playerAudioTrack = json.optBoolean("player_audiotrack", appPrefs.playerAudioTrack)
        }
        if (json.has("onboarding_done")) {
            appPrefs.onboardingDone = json.optBoolean("onboarding_done", appPrefs.onboardingDone)
        }
        if (json.has("voice_download_onboarding_done")) {
            appPrefs.voiceDownloadOnboardingDone = json.optBoolean(
                "voice_download_onboarding_done",
                appPrefs.voiceDownloadOnboardingDone
            )
        }
        if (json.has("aviso_voz_generica_dispensado")) {
            appPrefs.avisoVozGenericaDispensado = json.optBoolean(
                "aviso_voz_generica_dispensado",
                appPrefs.avisoVozGenericaDispensado
            )
        }
        if (json.has("blacklist_words")) {
            appPrefs.blacklistWordsJson = json.optString("blacklist_words", appPrefs.blacklistWordsJson)
        }
        aplicarReaderPrefs(appPrefs, json)
        aplicarVelocidadesPorFamilia(appPrefs, json)
        aplicarNaturalidade(appPrefs, json)
        aplicarRitmo(appPrefs, json)
        aplicarVozesFavoritas(appPrefs, json)
    }

    /** União com as favoritas locais; campo ausente (backup antigo) ou malformado não altera nada. */
    private fun aplicarVozesFavoritas(appPrefs: AppPrefs, json: JSONObject) {
        val doBackup = json.optJSONArray(CAMPO_VOZES_FAVORITAS)?.let(::decodificarVozesFavoritas) ?: return
        appPrefs.vozesFavoritas = appPrefs.vozesFavoritas + doBackup
    }

    /**
     * Lista inteira ou nada: item que não é texto, vazio, longo demais ou repetido, ou lista grande demais,
     * devolve null. Voz que este aparelho não tem é mantida (nada é baixado).
     */
    private fun decodificarVozesFavoritas(lista: JSONArray): Set<String>? {
        if (lista.length() > MAX_VOZES_FAVORITAS) return null
        val ids = (0 until lista.length()).mapNotNull { i ->
            (lista.opt(i) as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_ID_VOZ_FAVORITA }
        }.toSet()
        return ids.takeIf { it.size == lista.length() }
    }

    /**
     * Ritmo da narração: o backup novo traz "estilo_ritmo". Um backup antigo, sem ele, só traz "entonacao_continua":
     * nesse caso o estilo sai da mesma migração da primeira leitura (ver AppPrefs.estiloDeRitmo). Roda por último.
     */
    private fun aplicarRitmo(appPrefs: AppPrefs, json: JSONObject) {
        when {
            json.has("estilo_ritmo") -> {
                appPrefs.estiloDeRitmo = EstiloDeRitmo.deId(json.optString("estilo_ritmo", ""))
            }
            json.has("entonacao_continua") -> {
                appPrefs.estiloDeRitmo = EstiloDeRitmo.migrar(json.optBoolean("entonacao_continua", false), false)
            }
        }
    }

    /**
     * Expressividade do Pocket, variação das vozes VITS e as opções legadas de "Naturalidade da voz"
     * (lidas só para backups antigos).
     */
    private fun aplicarNaturalidade(appPrefs: AppPrefs, json: JSONObject) {
        if (json.has("pocket_expressividade")) {
            appPrefs.pocketExpressividade = json.optInt("pocket_expressividade", appPrefs.pocketExpressividade)
        }
        if (json.has("vits_variacao")) {
            appPrefs.vitsVariacao = json.optInt("vits_variacao", appPrefs.vitsVariacao)
        }
        appPrefs.entonacaoContinua = json.optBoolean("entonacao_continua", appPrefs.entonacaoContinua)
        appPrefs.acabamentoAudio = json.optBoolean("acabamento_audio", appPrefs.acabamentoAudio)
        appPrefs.dialogosVivos = json.optBoolean("dialogos_vivos", appPrefs.dialogosVivos)
        appPrefs.folgaFrasesCurtas = json.optBoolean("folga_frases_curtas", appPrefs.folgaFrasesCurtas)
    }

    /** Velocidade da leitura guiada ajustada em cada família de vozes (ver [VelocidadePorVoz]). */
    private fun aplicarVelocidadesPorFamilia(appPrefs: AppPrefs, json: JSONObject) {
        val familias = json.optJSONObject("guided_speed_familias") ?: return
        familias.keys().forEach { familia ->
            val mult = familias.optDouble(familia, Double.NaN)
            if (!mult.isNaN()) appPrefs.restaurarVelocidadeGuiadaDaFamilia(familia, mult.toFloat())
        }
    }

    private fun aplicarReaderPrefs(appPrefs: AppPrefs, json: JSONObject) {
        if (json.has("reader_fonte")) {
            appPrefs.readerFonte = json.optDouble("reader_fonte", AppPrefs.READER_FONTE_PADRAO.toDouble()).toFloat()
        }
        if (json.has("reader_espacamento")) {
            appPrefs.readerEspacamento =
                json.optDouble("reader_espacamento", AppPrefs.READER_ESPACAMENTO_PADRAO.toDouble()).toFloat()
        }
        json.optJSONObject("cores_app")?.let { appPrefs.coresApp = CoresApp.ler(it) }
        json.optJSONObject("cores_leitura")?.let { appPrefs.coresLeitura = CoresLeitura.ler(it) }
        json.optJSONArray("paletas_favoritas")?.let { appPrefs.paletasFavoritas = PaletaFavorita.ler(it) }
        if (json.has("reader_tema")) {
            appPrefs.readerTema = json.optInt("reader_tema", 0)
        }
        if (json.has("reader_cor_destaque")) {
            appPrefs.readerCorDestaque = json.optInt("reader_cor_destaque", 0)
        }
    }
}
