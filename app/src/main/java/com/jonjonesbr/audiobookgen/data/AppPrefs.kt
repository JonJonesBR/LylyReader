package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.domain.ChavesDeLivro
import com.jonjonesbr.audiobookgen.domain.CoresApp
import com.jonjonesbr.audiobookgen.domain.CoresLeitura
import com.jonjonesbr.audiobookgen.domain.PaletaFavorita

import android.content.Context
import android.content.SharedPreferences
import com.jonjonesbr.audiobookgen.domain.BordaLateral
import com.jonjonesbr.audiobookgen.domain.DOWNLOADS_SIMULTANEOS_MAX
import com.jonjonesbr.audiobookgen.domain.DOWNLOADS_SIMULTANEOS_MIN
import com.jonjonesbr.audiobookgen.domain.ESPACO_NIVEL_MAX
import com.jonjonesbr.audiobookgen.domain.ESPACO_NIVEL_PADRAO
import com.jonjonesbr.audiobookgen.domain.EstiloDeRitmo
import com.jonjonesbr.audiobookgen.domain.FonteLeitura
import com.jonjonesbr.audiobookgen.domain.FrequenciaAtualizacao
import com.jonjonesbr.audiobookgen.domain.LeituraSalva
import com.jonjonesbr.audiobookgen.domain.MARGEM_NIVEL_PADRAO
import com.jonjonesbr.audiobookgen.domain.MetaDiaria
import com.jonjonesbr.audiobookgen.domain.PosicaoFlutuante
import com.jonjonesbr.audiobookgen.domain.RegistroDeEstatisticas
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.domain.UltimoAudiobook
import com.jonjonesbr.audiobookgen.domain.VERSAO_DA_LIMPEZA
import com.jonjonesbr.audiobookgen.domain.VariacaoVits
import com.jonjonesbr.audiobookgen.util.AutoRewindMode

/**
 * Acesso tipado e centralizado às preferências de configuração do app (arquivo
 * "audiobookgen_prefs"). Substitui os acessos diretos a `getSharedPreferences` espalhados por
 * vários arquivos, com chaves e defaults definidos em um único lugar.
 *
 * Motivação concreta: o default de `ritmo` era **90** na UI e **87** na síntese ONNX, fazendo a
 * velocidade real divergir da exibida no primeiro uso. Centralizar elimina essa classe de bug.
 *
 * Stores especializados ([ThemePrefs][com.jonjonesbr.audiobookgen.util.ThemePrefs],
 * [PlaybackProgressStore][com.jonjonesbr.audiobookgen.service.PlaybackProgressStore],
 * [RecentReadingsStore], [TtsChunkCache][com.jonjonesbr.audiobookgen.tts.TtsChunkCache])
 * continuam separados; aqui ficam as preferências de configuração compartilhadas.
 */
class AppPrefs(context: Context) {

    private val p: SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, modoDoProcesso)

    var coresApp: CoresApp
        get() {
            val raw = p.getString("cores_app", "{}") ?: "{}"
            return coresAppCache?.takeIf { it.first == raw }?.second
                ?: CoresApp.ler(org.json.JSONObject(raw)).also { coresAppCache = raw to it }
        }
        set(v) {
            val raw = v.json().toString()
            coresAppCache = raw to v
            p.edit().putString("cores_app", raw).apply()
        }

    var coresLeitura: CoresLeitura
        get() {
            val raw = p.getString("cores_leitura", "{}") ?: "{}"
            return coresLeituraCache?.takeIf { it.first == raw }?.second
                ?: CoresLeitura.ler(org.json.JSONObject(raw)).also { coresLeituraCache = raw to it }
        }
        set(v) {
            val raw = v.json().toString()
            coresLeituraCache = raw to v
            p.edit().putString("cores_leitura", raw).apply()
        }

    internal var paletasFavoritas: List<PaletaFavorita>
        get() {
            val raw = p.getString("paletas_favoritas", "[]") ?: "[]"
            return paletasFavoritasCache?.takeIf { it.first == raw }?.second
                ?: PaletaFavorita.ler(org.json.JSONArray(raw)).also { paletasFavoritasCache = raw to it }
        }
        set(v) {
            val raw = org.json.JSONArray(v.map { it.json() }).toString()
            paletasFavoritasCache = raw to v
            p.edit().putString("paletas_favoritas", raw).apply()
        }

    var ritmo: Int
        get() = p.getInt("ritmo", RITMO_DEFAULT)
        set(v) = p.edit().putInt("ritmo", v).apply()

    var motorTts: String
        get() = p.getString("motor_tts", "edge") ?: "edge"
        set(v) = p.edit().putString("motor_tts", v).apply()

    var vozSelecionada: String?
        get() = p.getString("voz_selecionada", null)
            ?.let(com.jonjonesbr.audiobookgen.tts.ParadeeVozes::migrarVozKokoroRemovida)
            ?.let(com.jonjonesbr.audiobookgen.util.VoiceCatalog::migrarVozEdgeRemovida)
        set(v) = p.edit().putString("voz_selecionada", v).apply()

    var pausaMs: Int
        get() = p.getInt("pausa_ms", PAUSA_MS_PADRAO)
        set(v) = p.edit().putInt("pausa_ms", v).apply()

    /** Última duração positiva escolhida no controle deslizante do timer, em minutos. */
    var sonecaPersonalizadaMin: Int
        get() = p.getInt("soneca_personalizada_min", 0)
        set(v) = p.edit().putInt("soneca_personalizada_min", v).apply()

    // Independentes do progresso normal: a pausa e a próxima abertura não apagam a origem do timer.
    data class InicioGuiada(val indice: Int, val hashTexto: Int)

    fun salvarInicioSonecaGuiada(caminho: String, inicio: InicioGuiada) {
        if (caminho.isBlank() || inicio.indice < 0) return
        p.edit().putInt("soneca_guiada_$caminho", inicio.indice)
            .putInt("soneca_texto_$caminho", inicio.hashTexto).apply()
    }

    fun inicioSonecaGuiada(caminho: String): InicioGuiada? {
        val indice = p.getInt("soneca_guiada_$caminho", -1)
        return if (indice < 0) null else InicioGuiada(indice, p.getInt("soneca_texto_$caminho", 0))
    }

    fun salvarInicioSonecaAudio(caminho: String, posicaoMs: Long) {
        if (caminho.isNotBlank() && posicaoMs >= 0) p.edit().putLong("soneca_audio_$caminho", posicaoMs).apply()
    }

    fun inicioSonecaAudio(caminho: String, duracaoMs: Int): Long? =
        p.getLong("soneca_audio_$caminho", -1L).takeIf { it in 0L until duracaoMs.toLong() }

    /** Dicionário de pronúncia do usuário (JSON: [{"word","spoken"}]). Ver PronunciationDictionary. */
    var pronunciasJson: String
        get() = p.getString("pronuncias_json", "[]") ?: "[]"
        set(v) = p.edit().putString("pronuncias_json", v).apply()

    /** Teto do cache de áudio das vozes em MB (0 = sem limite). Ver CachePolicy. */
    var tetoCacheAudioMb: Int
        get() = p.getInt("teto_cache_audio_mb", com.jonjonesbr.audiobookgen.tts.CachePolicy.TETO_PADRAO_MB)
        set(v) = p.edit().putInt("teto_cache_audio_mb", v.coerceAtLeast(0)).apply()

    /**
     * Timbre das vozes (leitura guiada e audiobooks novos). Tom em meios-tons de semitom (−6…+6 = −3…+3
     * semitons; 0 = original) e corte de agudos em dB (0…16; 8 = padrão). Ver [TimbreVoz].
     */
    /** Ids de [com.jonjonesbr.audiobookgen.domain.EventoAprendizado] já ocorridos (progresso da central "Aprender o app"). */
    var eventosAprendizado: Set<String>
        get() = p.getStringSet("eventos_aprendizado", emptySet())?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("eventos_aprendizado", v.toSet()).apply()

    fun registrarEvento(id: String) {
        val atuais = eventosAprendizado
        if (id !in atuais) eventosAprendizado = atuais + id
    }

    fun removerEvento(id: String) { eventosAprendizado = eventosAprendizado - id }

    /** Ids das dicas (Fase J) que a pessoa já viu; cada uma aparece uma vez. */
    var dicasVistas: Set<String>
        get() = p.getStringSet("dicas_vistas", emptySet())?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("dicas_vistas", v.toSet()).apply()

    fun marcarDicaVista(id: String) { dicasVistas = dicasVistas + id }

    /** Ids ([com.jonjonesbr.audiobookgen.util.VoiceOption.id]) das vozes marcadas com a estrela. */
    var vozesFavoritas: Set<String>
        get() = p.getStringSet("vozes_favoritas", emptySet())?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("vozes_favoritas", v.toSet()).apply()

    /** Id (na biblioteca) do livro de exemplo da Fase J, para não oferecê-lo de novo enquanto existir. */
    var livroExemploId: String?
        get() = p.getString("livro_exemplo_id", null)
        set(v) = p.edit().putString("livro_exemplo_id", v).apply()

    /** Ordem da biblioteca de livros (nome de [com.jonjonesbr.audiobookgen.domain.OrdemBiblioteca]). */
    var bibliotecaOrdem: String
        get() = p.getString("biblioteca_ordem", "RECENTES") ?: "RECENTES"
        set(v) = p.edit().putString("biblioteca_ordem", v).apply()

    /** A migração dos livros do cache para a biblioteca persistente (Fase N) já rodou. */
    var bibliotecaMigradaV1: Boolean
        get() = p.getBoolean("biblioteca_migrada_v1", false)
        set(v) = p.edit().putBoolean("biblioteca_migrada_v1", v).apply()

    /** Versão e idioma com que os atalhos do ícone foram publicados por último (ver `chaveDosAtalhos`). */
    var atalhosPublicados: String
        get() = p.getString("atalhos_publicados", "") ?: ""
        set(v) = p.edit().putString("atalhos_publicados", v).apply()
    /** Quantos pacotes a Central de downloads baixa ao mesmo tempo (mais que 2 esquenta o aparelho). */
    var downloadsSimultaneos: Int
        get() = p.getInt("downloads_simultaneos", DOWNLOADS_SIMULTANEOS_PADRAO)
            .coerceIn(DOWNLOADS_SIMULTANEOS_MIN, DOWNLOADS_SIMULTANEOS_MAX)
        set(v) = p.edit()
            .putInt("downloads_simultaneos", v.coerceIn(DOWNLOADS_SIMULTANEOS_MIN, DOWNLOADS_SIMULTANEOS_MAX)).apply()

    var tomVozMeiosTons: Int
        get() = p.getInt("timbre_tom_meios_tons", 0).coerceIn(TIMBRE_TOM_MIN, TIMBRE_TOM_MAX)
        set(v) = p.edit().putInt("timbre_tom_meios_tons", v.coerceIn(TIMBRE_TOM_MIN, TIMBRE_TOM_MAX)).apply()

    /** Mudança extra de tom (meios-tons) só nos trechos de fala/citação da leitura guiada; 0 = desligado. */
    var tomNasFalasMeiosTons: Int
        get() = p.getInt("timbre_tom_falas", 0).coerceIn(TIMBRE_TOM_MIN, TIMBRE_TOM_MAX)
        set(v) = p.edit().putInt("timbre_tom_falas", v.coerceIn(TIMBRE_TOM_MIN, TIMBRE_TOM_MAX)).apply()

    var suavizarAgudosDb: Int
        get() {
            if (!p.getBoolean("timbre_agudos_padrao8", false)) {
                val e = p.edit().putBoolean("timbre_agudos_padrao8", true)
                if (p.getInt("timbre_agudos_db", TIMBRE_AGUDOS_PADRAO) == TIMBRE_AGUDOS_PADRAO_ANTIGO_16) {
                    e.remove("timbre_agudos_db")
                }
                e.apply()
            }
            return p.getInt("timbre_agudos_db", TIMBRE_AGUDOS_PADRAO).coerceIn(0, TIMBRE_AGUDOS_MAX)
        }
        set(v) = p.edit()
            .putInt("timbre_agudos_db", v.coerceIn(0, TIMBRE_AGUDOS_MAX))
            .putBoolean("timbre_agudos_padrao8", true)
            .apply()

    /**
     * Modelo Gemini usado na análise de personagens por IA. Vazio = automático (lista padrão, dos de
     * maior cota gratuita para os de menor). O usuário pode escolher na lista da API ou digitar o nome.
     */
    var geminiModeloAnalise: String
        get() = p.getString("gemini_modelo_analise", "") ?: ""
        set(v) = p.edit().putString("gemini_modelo_analise", v.trim()).apply()

    /** Sem meta por padrão. Mudar a meta não liga o registro de estatísticas. */
    var metaDiaria: MetaDiaria?
        get() = MetaDiaria.deMinutos(p.getInt("meta_diaria_min", 0))
        set(v) = p.edit().putInt("meta_diaria_min", v?.minutos ?: 0).apply()

    /**
     * "Registrar estatísticas de leitura e audição" (ligado por padrão). Vale só neste aparelho: fica fora do
     * [AppPrefsBackup], para uma restauração não religar a coleta.
     */
    val registroDeEstatisticas: RegistroDeEstatisticas
        get() = RegistroDeEstatisticas(
            p.getBoolean("registrar_estatisticas", true),
            p.getLong("registrar_estatisticas_mudou_em_ms", 0L)
        )

    /** Liga ou pausa o registro; o instante só é gravado quando o valor muda de fato. */
    fun definirRegistroDeEstatisticas(ligado: Boolean, agoraMs: Long = System.currentTimeMillis()) {
        if (registroDeEstatisticas.ligado == ligado) return
        p.edit()
            .putBoolean("registrar_estatisticas", ligado)
            .putLong("registrar_estatisticas_mudou_em_ms", agoraMs)
            .apply()
    }

    var ultimaChecagemAtualizacaoMs: Long
        get() = p.getLong("ultima_checagem_atualizacao_ms", 0L)
        set(v) = p.edit().putLong("ultima_checagem_atualizacao_ms", v).apply()

    /**
     * De quanto em quanto tempo o app procura sozinho uma versão nova no GitHub (padrão: a cada 2 dias).
     * Quem tinha desligado a checagem automática antiga (1x por dia) continua com ela desligada ([NUNCA]).
     */
    var frequenciaAtualizacao: FrequenciaAtualizacao
        get() = when {
            p.contains("frequencia_atualizacao_dias") ->
                FrequenciaAtualizacao.deDias(p.getInt("frequencia_atualizacao_dias", FrequenciaAtualizacao.PADRAO.dias))
            p.getBoolean("verificar_atualizacoes_auto", true) -> FrequenciaAtualizacao.PADRAO
            else -> FrequenciaAtualizacao.NUNCA
        }
        set(v) = p.edit()
            .putInt("frequencia_atualizacao_dias", v.dias)
            .putBoolean("verificar_atualizacoes_auto", v != FrequenciaAtualizacao.NUNCA)
            .apply()

    /** Checagem automática ligada? Ligar de novo volta à frequência padrão; desligar é NUNCA. */
    var verificarAtualizacoesAuto: Boolean
        get() = frequenciaAtualizacao != FrequenciaAtualizacao.NUNCA
        set(v) {
            val atual = frequenciaAtualizacao
            frequenciaAtualizacao = when {
                !v -> FrequenciaAtualizacao.NUNCA
                atual == FrequenciaAtualizacao.NUNCA -> FrequenciaAtualizacao.PADRAO
                else -> atual
            }
        }

    /**
     * Quando o app começou a instalar uma atualização baixada por ele mesmo (0 = nenhuma). Lido no
     * `MY_PACKAGE_REPLACED` para reabrir o app só quando foi ele que pediu a atualização.
     */
    var atualizacaoIniciadaMs: Long
        get() = p.getLong("atualizacao_iniciada_ms", 0L)
        set(v) {
            // commit (não apply): logo depois o instalador encerra o processo e o valor não pode se perder.
            p.edit().putLong("atualizacao_iniciada_ms", v).commit()
        }

    var versaoAtualizacaoIgnorada: String?
        get() = p.getString("versao_atualizacao_ignorada", null)
        set(v) = p.edit().putString("versao_atualizacao_ignorada", v).apply()

    /** IA usada nas análises: "gemini" (chave própria), "pollinations" (grátis, sem chave) ou "custom" (compatível com OpenAI). */
    var iaProvedor: String
        get() = p.getString("ia_provedor", "gemini") ?: "gemini"
        set(v) = p.edit().putString("ia_provedor", v).apply()

    var iaPersonalizadaUrl: String
        get() = p.getString("ia_personalizada_url", "") ?: ""
        set(v) = p.edit().putString("ia_personalizada_url", v.trim()).apply()

    var iaPersonalizadaModelo: String
        get() = p.getString("ia_personalizada_modelo", "") ?: ""
        set(v) = p.edit().putString("ia_personalizada_modelo", v.trim()).apply()

    /** Motor TTS compatível com OpenAI (`/v1/audio/speech`); fica fora do backup por segurança. */
    var openAiTtsUrl: String
        get() = p.getString("openai_tts_url", "") ?: ""
        set(v) = p.edit().putString("openai_tts_url", v.trim()).apply()

    var openAiTtsModel: String
        get() = p.getString("openai_tts_model", "") ?: ""
        set(v) = p.edit().putString("openai_tts_model", v.trim()).apply()

    var openAiTtsVoices: String
        get() = p.getString("openai_tts_voices", "") ?: ""
        set(v) = p.edit().putString("openai_tts_voices", v.trim()).apply()

    var openAiTtsInstructions: String
        get() = p.getString("openai_tts_instructions", "") ?: ""
        set(v) = p.edit().putString("openai_tts_instructions", v.trim()).apply()

    /** Região do recurso Azure Speech (ex.: brazilsouth, eastus); fora do backup. */
    var azureSpeechRegion: String
        get() = p.getString("azure_speech_region", "") ?: ""
        set(v) = p.edit().putString("azure_speech_region", v.trim().lowercase(java.util.Locale.ROOT)).apply()

    /** Mês (`yyyy-MM`) do contador local estimado de caracteres enviados ao Azure Speech. */
    var azureUsoMes: String
        get() = p.getString("azure_uso_mes", "") ?: ""
        set(v) = p.edit().putString("azure_uso_mes", v.trim()).apply()

    /** Total local estimado de caracteres enviados ao Azure Speech no mês de [azureUsoMes]. */
    var azureUsoCaracteres: Long
        get() = p.getLong("azure_uso_caracteres", 0L).coerceAtLeast(0L)
        set(v) = p.edit().putLong("azure_uso_caracteres", v.coerceAtLeast(0L)).apply()

    var supertonicSteps: Int
        get() {
            // Migrações de uma vez só. Quem nunca mexeu no valor (gravado com um dos padrões antigos) passa para o
            // padrão novo; quem escolheu outro valor mantém. As duas são encadeadas: quem veio de 5 cai no 8 e
            // depois no 18.
            // Padrão 8: quem estava no padrão antigo (5 gravado) passa para o 8 (engole menos palavras).
            if (!p.getBoolean("supertonic_steps_padrao8", false)) {
                val e = p.edit().putBoolean("supertonic_steps_padrao8", true)
                if (p.getInt("supertonic_steps", SUPERTONIC_STEPS_PADRAO) == SUPERTONIC_STEPS_PADRAO_ANTIGO_5) {
                    e.remove("supertonic_steps")
                }
                e.apply()
            }
            // Padrão 18: quem estava no 5 ou no 8 gravado passa para o 18.
            if (!p.getBoolean("supertonic_steps_padrao18", false)) {
                val e = p.edit().putBoolean("supertonic_steps_padrao18", true)
                if (p.getInt("supertonic_steps", SUPERTONIC_STEPS_PADRAO) in SUPERTONIC_STEPS_PADROES_ANTIGOS) {
                    e.remove("supertonic_steps")
                }
                e.apply()
            }
            // Padrão 10: quem estava no 5, no 8 ou no 18 gravado passa para o 10.
            if (!p.getBoolean("supertonic_steps_padrao10", false)) {
                val e = p.edit().putBoolean("supertonic_steps_padrao10", true)
                if (p.getInt("supertonic_steps", SUPERTONIC_STEPS_PADRAO) in SUPERTONIC_STEPS_PADROES_ANTIGOS) {
                    e.remove("supertonic_steps")
                }
                e.apply()
            }
            return p.getInt("supertonic_steps", SUPERTONIC_STEPS_PADRAO)
        }
        set(v) {
            // Escolha explícita: marca as três migrações como feitas, para que a próxima leitura não apague o
            // valor escolhido (ex.: Rápida = 8, que a migração antiga trataria como padrão velho).
            p.edit()
                .putInt("supertonic_steps", v)
                .putBoolean("supertonic_steps_padrao8", true)
                .putBoolean("supertonic_steps_padrao18", true)
                .putBoolean("supertonic_steps_padrao10", true)
                .apply()
        }

    /**
     * Passos de decodificação por quadro do Pocket TTS. 10 é o padrão (antes 4, e 1 antes disso): mais passos
     * custam tempo de síntese e melhoram a fidelidade.
     */
    var pocketPassos: Int
        get() {
            // Migrações de uma vez só, como em supertonicSteps: quem nunca mexeu passa para o padrão novo.
            // Padrão 4: quem estava no padrão antigo (1 gravado) passa para o 4.
            if (!p.getBoolean("pocket_passos_padrao4", false)) {
                val e = p.edit().putBoolean("pocket_passos_padrao4", true)
                if (p.getInt("pocket_passos", POCKET_PASSOS_PADRAO) == POCKET_PASSOS_PADRAO_ANTIGO_1) {
                    e.remove("pocket_passos")
                }
                e.apply()
            }
            // Padrão 10: quem estava no 1 ou no 4 gravado passa para o 10.
            if (!p.getBoolean("pocket_passos_padrao10", false)) {
                val e = p.edit().putBoolean("pocket_passos_padrao10", true)
                if (p.getInt("pocket_passos", POCKET_PASSOS_PADRAO) in POCKET_PASSOS_PADROES_ANTIGOS) {
                    e.remove("pocket_passos")
                }
                e.apply()
            }
            return p.getInt("pocket_passos", POCKET_PASSOS_PADRAO).coerceIn(POCKET_PASSOS_MIN, POCKET_PASSOS_MAX)
        }
        set(v) = p.edit().putInt("pocket_passos", v.coerceIn(POCKET_PASSOS_MIN, POCKET_PASSOS_MAX)).apply()

    /**
     * Expressividade do Pocket TTS: a temperatura da amostragem, em décimos (3 = 0,3). Mais alta deixa a
     * entonação mais viva e variada, com mais risco de falhas; mais baixa, mais contida e estável.
     */
    var pocketExpressividade: Int
        get() {
            // Migração de uma vez só: o 1,0 gravado era o padrão anterior, então passa para o 0,7.
            if (!p.getBoolean("pocket_expressividade_padrao07", false)) {
                val e = p.edit().putBoolean("pocket_expressividade_padrao07", true)
                val gravada = p.getInt("pocket_expressividade", POCKET_EXPRESSIVIDADE_PADRAO)
                if (gravada == POCKET_EXPRESSIVIDADE_PADRAO_ANTIGO) {
                    e.remove("pocket_expressividade")
                }
                e.apply()
            }
            return p.getInt("pocket_expressividade", POCKET_EXPRESSIVIDADE_PADRAO)
                .coerceIn(POCKET_EXPRESSIVIDADE_MIN, POCKET_EXPRESSIVIDADE_MAX)
        }
        set(v) = p.edit()
            .putInt("pocket_expressividade", v.coerceIn(POCKET_EXPRESSIVIDADE_MIN, POCKET_EXPRESSIVIDADE_MAX))
            .putBoolean("pocket_expressividade_padrao07", true)
            .apply()

    /**
     * Variação da entonação das vozes Piper e das importadas de arquitetura VITS (ver VariacaoVits):
     * 0 = padrão (o comportamento de antes), 1 = viva, 2 = bem viva.
     */
    var vitsVariacao: Int
        get() = p.getInt("vits_variacao", VariacaoVits.PADRAO).coerceIn(VariacaoVits.PADRAO, VariacaoVits.MAX)
        set(v) = p.edit().putInt("vits_variacao", v.coerceIn(VariacaoVits.PADRAO, VariacaoVits.MAX)).apply()

    /**
     * "Pocket mais rápido (experimental)": a síntese Pocket usa mais núcleos do processador (ver
     * [com.jonjonesbr.audiobookgen.tts.PocketThreads]). Desligado por padrão: continua com 2 threads.
     */
    var pocketMaisRapido: Boolean
        get() = p.getBoolean("pocket_mais_rapido", false)
        set(v) = p.edit().putBoolean("pocket_mais_rapido", v).apply()

    /** Pausa entre orações (frases) na leitura guiada com kokoro (ms). Ver
     *  [GuidedPlayerManager][com.jonjonesbr.audiobookgen.service.GuidedPlayerManager].
     *  Legado: a leitura guiada não lê mais esta pausa fixa (usa o ritmo); fica por compatibilidade de backup. */
    var pausaFinalFraseMs: Int
        get() = p.getInt("pausa_final_frase_ms", PAUSA_FINAL_FRASE_MS_PADRAO)
        set(v) = p.edit().putInt("pausa_final_frase_ms", v).apply()

    /**
     * Pausas naturais (chave antiga "pausas_naturais"). Legado: a leitura guiada usa sempre as pausas naturais,
     * escaladas por [estiloDeRitmo]. A chave ainda é lida pela migração de [estiloDeRitmo] e pelo backup.
     */
    var pausasNaturais: Boolean
        get() = p.getBoolean("pausas_naturais", false)
        set(v) = p.edit().putBoolean("pausas_naturais", v).apply()

    /**
     * Ritmo da narração na leitura guiada: [EstiloDeRitmo.CALMA] por padrão. Na primeira leitura migra das
     * preferências antigas ("entonacao_continua" ligada ou "pausas_naturais" desligada de propósito, que viram
     * FLUIDA; "pausas_naturais" ligada de propósito vira NATURAL).
     * A própria chave "estilo_ritmo" marca a migração feita, então ela roda uma vez só.
     */
    var estiloDeRitmo: EstiloDeRitmo
        get() {
            if (!p.contains("estilo_ritmo")) {
                val migrado = EstiloDeRitmo.migrar(
                    p.getBoolean("entonacao_continua", false),
                    p.contains("pausas_naturais") && !p.getBoolean("pausas_naturais", true),
                    p.contains("pausas_naturais") && p.getBoolean("pausas_naturais", false)
                )
                p.edit().putString("estilo_ritmo", migrado.id).apply()
                return migrado
            }
            return EstiloDeRitmo.deId(p.getString("estilo_ritmo", null))
        }
        set(v) = p.edit().putString("estilo_ritmo", v.id).apply()

    // ── Legado: a leitura guiada não lê mais estas (o ritmo e o acabamento fixo as substituem) ──

    /** Legado: a entonação contínua agora vem de [estiloDeRitmo] (só em Fluida). Fica por compatibilidade. */
    var entonacaoContinua: Boolean
        get() = p.getBoolean("entonacao_continua", false)
        set(v) = p.edit().putBoolean("entonacao_continua", v).apply()

    /**
     * Motores locais: volume igual entre trechos. Na leitura guiada ficou sempre ligado; na conversão de audiobook
     * continua valendo esta preferência (ver AcabamentoAudio.modoNaConversao).
     */
    var acabamentoAudio: Boolean
        get() = p.getBoolean("acabamento_audio", false)
        set(v) = p.edit().putBoolean("acabamento_audio", v).apply()

    /** Legado: a folga de frases curtas foi removida. Fica só para o backup antigo ser lido sem erro. */
    var folgaFrasesCurtas: Boolean
        get() = p.getBoolean("folga_frases_curtas", false)
        set(v) = p.edit().putBoolean("folga_frases_curtas", v).apply()

    /** Leitura guiada: falas de personagem um pouco mais agudas e rápidas que a narração. */
    var dialogosVivos: Boolean
        get() = p.getBoolean("dialogos_vivos", false)
        set(v) = p.edit().putBoolean("dialogos_vivos", v).apply()

    /** Narração e audiobooks: pula marcadores numéricos de nota de rodapé (`[1]`, `¹`) na voz. */
    var pularNotasRodapeNaFala: Boolean
        get() = p.getBoolean("pular_notas_rodape_na_fala", true)
        set(v) = p.edit().putBoolean("pular_notas_rodape_na_fala", v).apply()

    /** True depois que o aviso "personagens encontrados" já foi mostrado para este livro. */
    fun avisoPersonagensVisto(caminhoLivro: String): Boolean =
        p.getBoolean("aviso_personagens_visto_$caminhoLivro", false)

    fun marcarAvisoPersonagensVisto(caminhoLivro: String) {
        p.edit().putBoolean("aviso_personagens_visto_$caminhoLivro", true).apply()
    }

    var pastaDestino: String?
        get() = p.getString("pasta_destino", null)
        set(v) = p.edit().putString("pasta_destino", v).apply()

    /**
     * Último audiolivro que começou a tocar, para retomar pelo fone ou painel com o app encerrado. Fica fora do
     * backup de propósito (a lista do AppPrefsBackup é explícita): o caminho é deste aparelho.
     */
    var ultimoAudiobook: UltimoAudiobook?
        get() = p.getString("ultimo_audiobook_caminho", null)?.let {
            UltimoAudiobook(it, p.getString("ultimo_audiobook_nome", null).orEmpty())
        }
        set(v) {
            val editor = p.edit()
            if (v == null) {
                editor.remove("ultimo_audiobook_caminho").remove("ultimo_audiobook_nome")
            } else {
                editor.putString("ultimo_audiobook_caminho", v.caminho).putString("ultimo_audiobook_nome", v.nome)
            }
            editor.apply()
        }

    /** Velocidade única de antes da velocidade por família de vozes; só fica para o backup e para a migração. */
    var guidedSpeedMult: Float
        get() = p.getFloat("guided_speed_mult", GUIDED_SPEED_DEFAULT)
        set(v) = p.edit().putFloat("guided_speed_mult", v).apply()

    /**
     * Velocidade da leitura guiada para a [voz] do [motor]: a última que o usuário ajustou nessa família de vozes,
     * ou o padrão dela ([VelocidadePorVoz]). A antiga velocidade única ([guidedSpeedMult]) não vale mais aqui,
     * para que cada família comece na velocidade que soa melhor nela.
     */
    fun guidedSpeedMultPara(motor: String, voz: String?): Float {
        val familia = VelocidadePorVoz.familia(motor, voz)
        return p.getFloat(chaveVelocidadeDaFamilia(familia), VelocidadePorVoz.padraoDaFamilia(familia))
    }

    /** Lembra a velocidade ajustada na leitura guiada para a família da [voz]; as outras famílias não mudam. */
    fun lembrarVelocidadeGuiada(motor: String, voz: String?, mult: Float) {
        p.edit().putFloat(chaveVelocidadeDaFamilia(VelocidadePorVoz.familia(motor, voz)), mult).apply()
    }

    /** Velocidades já ajustadas por família (família -> velocidade), para o backup. */
    fun velocidadesGuiadasPorFamilia(): Map<String, Float> = p.all.mapNotNull { (chave, valor) ->
        val familia = chave.removePrefix(PREFIXO_VELOCIDADE_FAMILIA)
        if (chave.startsWith(PREFIXO_VELOCIDADE_FAMILIA) && valor is Float) familia to valor else null
    }.toMap()

    fun restaurarVelocidadeGuiadaDaFamilia(familia: String, mult: Float) {
        p.edit().putFloat(chaveVelocidadeDaFamilia(familia), mult).apply()
    }

    private fun chaveVelocidadeDaFamilia(familia: String) = PREFIXO_VELOCIDADE_FAMILIA + familia

    /** A velocidade única de antes, se foi gravada: serve para reconhecer a que os livros gravavam sozinhos. */
    val velocidadeGuiadaUnicaAntiga: Float?
        get() = if (p.contains("guided_speed_mult")) p.getFloat("guided_speed_mult", GUIDED_SPEED_DEFAULT) else null

    /**
     * Leitura guiada: toca os WAV locais por AudioTrack (MODE_STATIC) em vez do MediaPlayer. MP3 e WAV que não
     * couberem continuam no MediaPlayer. Lida na criação de cada motor, ou seja, vale na próxima leitura.
     */
    var playerAudioTrack: Boolean
        get() = p.getBoolean("player_audiotrack", false)
        set(v) = p.edit().putBoolean("player_audiotrack", v).apply()

    /** Recuo automático ao retomar audiolivro pausado (off/curto/longo). Padrão: curto. */
    var autoRewindMode: AutoRewindMode
        get() = AutoRewindMode.entries.firstOrNull {
            it.name == p.getString("auto_rewind_mode", AutoRewindMode.CURTO.name)
        } ?: AutoRewindMode.CURTO
        set(v) = p.edit().putString("auto_rewind_mode", v.name).apply()

    var notificationPermissionPrompted: Boolean
        get() = p.getBoolean("notification_permission_prompted", false)
        set(v) = p.edit().putBoolean("notification_permission_prompted", v).apply()

    /** O pedido de acesso aos áudios do aparelho já foi feito (depois de recusado de vez, só pela tela do app). */
    var permissaoAudiosPedida: Boolean
        get() = p.getBoolean("permissao_audios_pedida", false)
        set(v) = p.edit().putBoolean("permissao_audios_pedida", v).apply()

    /** As permissões já foram oferecidas (página das boas-vindas ou o aviso único na Biblioteca). */
    var avisoNotificacoesVisto: Boolean
        get() = p.getBoolean("aviso_notificacoes_visto", false)
        set(v) = p.edit().putBoolean("aviso_notificacoes_visto", v).apply()

    /** O aviso de notificações desligadas ao iniciar uma conversão já apareceu. */
    var dicaNotificacaoConversaoVista: Boolean
        get() = p.getBoolean("dica_notificacao_conversao_vista", false)
        set(v) = p.edit().putBoolean("dica_notificacao_conversao_vista", v).apply()

    var onboardingDone: Boolean
        get() = p.getBoolean("onboarding_done", false)
        set(v) = p.edit().putBoolean("onboarding_done", v).apply()

    var voiceDownloadOnboardingDone: Boolean
        get() = p.getBoolean("voice_download_onboarding_done", false)
        set(v) = p.edit().putBoolean("voice_download_onboarding_done", v).apply()

    /**
     * Aviso de que o log de erro pode conter nomes de livros já foi mostrado (aparece só no primeiro compartilhamento).
     */
    var avisoCompartilharLogVisto: Boolean
        get() = p.getBoolean("aviso_compartilhar_log_visto", false)
        set(v) = p.edit().putBoolean("aviso_compartilhar_log_visto", v).apply()

    /**
     * Download silencioso do primeiro acesso (pacote recomendado) já decidido: baixado, ou a pessoa pausou, cancelou
     * ou apagou. Com true, não baixa mais sozinho. Ver PoliticaDownloadSilencioso.
     */
    var downloadOfflineSilenciosoIniciado: Boolean
        get() = p.getBoolean("download_offline_silencioso_iniciado", false)
        set(v) = p.edit().putBoolean("download_offline_silencioso_iniciado", v).apply()

    /**
     * Download silencioso ainda não decidido (rede tarifada, sem internet, sem espaço, pausa do sistema ou falha):
     * tenta de novo em Meus livros. Pausa ou cancelamento feitos pela pessoa limpam esta pendência.
     */
    var downloadOfflineSilenciosoPendente: Boolean
        get() = p.getBoolean("download_offline_silencioso_pendente", false)
        set(v) = p.edit().putBoolean("download_offline_silencioso_pendente", v).apply()

    /** "Não mostrar mais" do aviso sobre a voz genérica de motores de terceiros (ex.: MultiTTS). */
    var avisoVozGenericaDispensado: Boolean
        get() = p.getBoolean("aviso_voz_generica_dispensado", false)
        set(v) = p.edit().putBoolean("aviso_voz_generica_dispensado", v).apply()

    // Nota: `battery_opt_dismissed` NÃO entra aqui — vive em outro arquivo de prefs
    // ("lylyreader_prefs", ver BatteryOptimizationHelper). As chaves `reader_*` (aparência do
    // leitor) estão logo abaixo, nos métodos tipados.

    /** A dica de otimização de bateria (sugerida ao iniciar uma conversão) já foi mostrada. Ver DicaDeBateria. */
    var dicaBateriaVista: Boolean
        get() = p.getBoolean("dica_bateria_vista", false)
        set(v) = p.edit().putBoolean("dica_bateria_vista", v).apply()

    /** Audiobooks concluídos desde a última visita à aba Audiobooks (selo da barra). Ver ConclusoesDeAudiobook. */
    var audiobooksConcluidosNaoVistos: Int
        get() = p.getInt("audiobooks_concluidos_nao_vistos", 0)
        set(v) = p.edit().putInt("audiobooks_concluidos_nao_vistos", v.coerceAtLeast(0)).apply()

    var blacklistWordsJson: String
        get() = p.getString("blacklist_words", "[]") ?: "[]"
        set(v) = p.edit().putString("blacklist_words", v).apply()

    /** Player usado ao tocar na notificação de conversão concluída: null = "perguntar na
     * próxima vez" (ainda não escolhido), "app" = sempre abrir no player do LylyReader,
     * "sistema" = sempre mostrar o seletor do Android ("Abrir com..."). */
    var playerConversaoConcluida: String?
        get() = p.getString("player_conversao_concluida", null)
        set(v) = p.edit().putString("player_conversao_concluida", v).apply()

    /** Último `versionCode` para o qual a nota de novidades pós-atualização já foi mostrada
     * (ou registrada silenciosamente, na instalação nova). 0 = nunca aberto ainda. Ver
     * [ReleaseNotesDialog][com.jonjonesbr.audiobookgen.ui.ReleaseNotesDialog]. */
    var ultimaVersaoNotasVista: Int
        get() = p.getInt("ultima_versao_notas_vista", 0)
        set(v) = p.edit().putInt("ultima_versao_notas_vista", v).apply()

    /** Legado: o pré-carregamento é sempre automático (ver [BUFFER_ADIANTE_AUTOMATICO]); fica por compatibilidade.
     *  Quantas unidades (orações ou parágrafos, conforme o motor/modo) a leitura guiada
     *  sintetiza à frente da posição atual, substituindo o padrão interno de CADA motor —
     *  [BUFFER_ADIANTE_AUTOMATICO] mantém o comportamento de sempre (nenhuma mudança até o
     *  usuário mexer nisso em Ajustes). Ver uso em
     *  [GuidedPlayerManager][com.jonjonesbr.audiobookgen.service.GuidedPlayerManager]. */
    var bufferParagrafosAdiante: Int
        get() = p.getInt("buffer_paragrafos_adiante", BUFFER_ADIANTE_AUTOMATICO)
        set(v) = p.edit().putInt("buffer_paragrafos_adiante", v).apply()

    /** Quando true, limita o kokoro a 1 síntese por vez em vez do padrão de 2 concorrentes
     *  (único valor validado em device — ver
     *  [SherpaProcessClient][com.jonjonesbr.audiobookgen.tts.SherpaProcessClient]). Mais
     *  lento, porém mais conservador; não afeta os demais motores (só o kokoro tem essa
     *  forma de paralelismo real hoje). */
    var paralelismoKokoroReduzido: Boolean
        get() = p.getBoolean("paralelismo_kokoro_reduzido", false)
        set(v) = p.edit().putBoolean("paralelismo_kokoro_reduzido", v).apply()

    /** Legado: o Supertonic sempre usa uma vaga; a opção saiu da tela.
     *  Quando true, permite ao Supertonic (onnx) processar 2 sínteses concorrentes em vez
     *  do padrão histórico de 1 (sequencial, via mutex) — ver
     *  [SupertonicProcessClient][com.jonjonesbr.audiobookgen.tts.SupertonicProcessClient].
     *  EXPERIMENTAL: ao contrário do kokoro, a thread-safety do backend nativo do
     *  Supertonic para chamadas concorrentes nunca foi validada em device. Default false
     *  preserva o comportamento de sempre. */
    var paralelismoSupertonicoAumentado: Boolean
        get() = p.getBoolean("paralelismo_supertonico_aumentado", false)
        set(v) = p.edit().putBoolean("paralelismo_supertonico_aumentado", v).apply()

    /**
     * "Restaurar o padrão do som" (Ajustes › Som): ritmo da narração, tom da voz, repetir ao retomar, qualidade do
     * áudio, passos das vozes e buffering voltam ao padrão. Vozes, livros e pronúncias não mudam.
     */
    fun restaurarPadroesDeSom() {
        p.edit()
            // "estilo_ritmo" sai junto das chaves antigas, no mesmo edit(): senão a migração devolveria FLUIDA.
            .remove("estilo_ritmo")
            .remove("pausas_naturais")
            .remove("pausa_final_frase_ms")
            .remove("pausa_ms")
            .remove("bitrate") // chave antiga: o controle de bitrate saiu (não tinha efeito)
            .remove("supertonic_steps")
            .remove("pocket_passos")
            .remove("pocket_expressividade")
            .remove("vits_variacao")
            .remove("pocket_mais_rapido")
            .remove("entonacao_continua")
            .remove("acabamento_audio")
            .remove("dialogos_vivos")
            .remove("folga_frases_curtas")
            .remove("auto_rewind_mode")
            .remove("timbre_tom_meios_tons")
            .remove("timbre_tom_falas")
            .remove("timbre_agudos_db")
            .apply()
        resetarBufferingLeituraGuiada()
    }

    /** Restaura buffer/paralelismo da leitura guiada para o padrão de fábrica (por motor). */
    fun resetarBufferingLeituraGuiada() {
        p.edit()
            .remove("buffer_paragrafos_adiante")
            .remove("paralelismo_kokoro_reduzido")
            .remove("paralelismo_supertonico_aumentado")
            .apply()
    }

    /** Tamanho da fonte do leitor (sp). */
    var readerFonte: Float
        get() = p.getFloat("reader_fonte", READER_FONTE_PADRAO)
        set(v) = p.edit().putFloat("reader_fonte", v).apply()

    /** Espaçamento entre linhas do leitor. */
    var readerEspacamento: Float
        get() = p.getFloat("reader_espacamento", READER_ESPACAMENTO_PADRAO)
        set(v) = p.edit().putFloat("reader_espacamento", v).apply()

    /** Tema do leitor, como ordinal de [TemaLeitura] (o ordinal é persistido: não reordenar o enum). */
    var readerTema: Int
        get() = p.getInt("reader_tema", TemaLeitura.CLARO.ordinal)
        set(v) = p.edit().putInt("reader_tema", v).apply()

    /** Cor do destaque da leitura guiada (0 = padrão do tema; 0xFFRRGGBB = cor escolhida pelo usuário). */
    var readerCorDestaque: Int
        get() = com.jonjonesbr.audiobookgen.domain.normalizarCorDestaque(
            p.getInt("reader_cor_destaque", com.jonjonesbr.audiobookgen.domain.COR_DESTAQUE_PADRAO)
        )
        set(v) = p.edit().putInt(
            "reader_cor_destaque",
            com.jonjonesbr.audiobookgen.domain.normalizarCorDestaque(v)
        ).apply()

    /**
     * Fonte do texto no leitor: nome de [FonteLeitura]. Sem a preferência nova gravada, deriva da antiga
     * ("reader_fonte_serifada", liga/desliga da serifada), que não é mais gravada.
     */
    var readerFonteTipo: String
        get() = FonteLeitura.derivar(
            p.getString("reader_fonte_tipo", null),
            p.getBoolean("reader_fonte_serifada", false)
        ).name
        set(v) = p.edit().putString("reader_fonte_tipo", v).apply()

    /** Espaço entre letras do leitor: nível de [ESPACO_NIVEL_PADRAO] a [ESPACO_NIVEL_MAX] (ver espacoLetrasEm). */
    var readerEspacoLetras: Int
        get() = p.getInt("reader_espaco_letras", ESPACO_NIVEL_PADRAO)
        set(v) = p.edit().putInt("reader_espaco_letras", v).apply()

    /** Espaço entre parágrafos do leitor: nível de 0 a [ESPACO_NIVEL_MAX] (ver espacoParagrafosDp). */
    var readerEspacoParagrafos: Int
        get() = p.getInt("reader_espaco_paragrafos", ESPACO_NIVEL_PADRAO)
        set(v) = p.edit().putInt("reader_espaco_paragrafos", v).apply()

    /** Nível da margem horizontal do leitor (0=estreita, 1=média, 2=larga). */
    var readerMargemNivel: Int
        get() = p.getInt("reader_margem_nivel", MARGEM_NIVEL_PADRAO)
        set(v) = p.edit().putInt("reader_margem_nivel", v).apply()

    /** Alinhamento do texto do leitor: nome de [com.jonjonesbr.audiobookgen.domain.AlinhamentoTexto]. */
    var readerAlinhamento: String
        // Padrão à esquerda (ver AlinhamentoTexto); quem escolheu outro alinhamento continua com ele.
        get() = p.getString("reader_alinhamento", null) ?: "ESQUERDA"
        set(v) = p.edit().putString("reader_alinhamento", v).apply()

    /** Rolagem horizontal (paginada) no lugar do scroll vertical contínuo no leitor. */
    var readerRolagemHorizontal: Boolean
        get() = p.getBoolean("reader_rolagem_horizontal", false)
        set(v) = p.edit().putBoolean("reader_rolagem_horizontal", v).apply()

    /** Mantém a tela ligada enquanto o leitor está visível (desligado por padrão). */
    var readerManterTelaLigada: Boolean
        get() = p.getBoolean("reader_manter_tela_ligada", false)
        set(v) = p.edit().putBoolean("reader_manter_tela_ligada", v).apply()

    /** Modo da barra de cima do Leitor: "SEMPRE", "TEMPO" (recolhe sozinha, o padrão) ou "MANUAL" (rb-66). */
    var readerBarraDeCima: String
        get() = p.getString("reader_barra_cima", "TEMPO") ?: "TEMPO"
        set(v) = p.edit().putString("reader_barra_cima", v).apply()

    /** Modo da barra de baixo (painel da guiada) do Leitor, com os mesmos valores da de cima (rb-66). */
    var readerBarraDeBaixo: String
        get() = p.getString("reader_barra_baixo", "TEMPO") ?: "TEMPO"
        set(v) = p.edit().putString("reader_barra_baixo", v).apply()

    /** Grava toda a aparência do leitor de uma vez (um único apply). */
    fun salvarAparenciaLeitor(
        fonte: Float,
        espacamento: Float,
        temaOrdinal: Int,
        fonteTipo: FonteLeitura,
        margemNivel: Int,
        rolagemHorizontal: Boolean,
        espacoLetras: Int,
        espacoParagrafos: Int
    ) {
        p.edit()
            .putFloat("reader_fonte", fonte)
            .putFloat("reader_espacamento", espacamento)
            .putInt("reader_tema", temaOrdinal)
            .putString("reader_fonte_tipo", fonteTipo.name)
            .putInt("reader_margem_nivel", margemNivel)
            .putBoolean("reader_rolagem_horizontal", rolagemHorizontal)
            .putInt("reader_espaco_letras", espacoLetras)
            .putInt("reader_espaco_paragrafos", espacoParagrafos)
            .apply()
    }

    /** Posição de leitura (índice do primeiro parágrafo visível) gravada pelo leitor para o livro; [padrao] se nunca gravada. */
    fun posicaoLeitura(caminhoLivro: String, padrao: Int): Int =
        p.getInt("reader_scroll_$caminhoLivro", padrao)

    /**
     * Grava a posição de leitura e o total de parágrafos do livro (progresso = posição ÷ total na biblioteca), junto
     * com a versão da limpeza em que o índice foi feito (na mesma edição).
     */
    fun salvarPosicaoLeitura(caminhoLivro: String, posicao: Int, totalParagrafos: Int) = synchronized(travaLeitura) {
        p.edit()
            .putInt("reader_scroll_$caminhoLivro", posicao)
            .putInt("reader_total_$caminhoLivro", totalParagrafos)
            .putInt("reader_limpeza_versao_$caminhoLivro", VERSAO_DA_LIMPEZA)
            .apply()
    }

    /** Versão da limpeza em que a posição, os marcadores e os destaques do livro foram gravados; ausente = 1. */
    fun versaoLimpeza(caminho: String): Int = p.getInt("reader_limpeza_versao_$caminho", 1)

    /**
     * Grava a posição migrada ([nova]) só se a posição e a versão ainda forem as lidas no início da migração (outra
     * gravação pode ter entrado no meio). Devolve false se mudaram.
     */
    fun migrarPosicaoLeitura(caminho: String, posicaoLida: Int, versaoLida: Int, nova: LeituraSalva): Boolean =
        synchronized(travaLeitura) {
            if (posicaoLeitura(caminho, -1) != posicaoLida || versaoLimpeza(caminho) != versaoLida) return false
            p.edit()
                .putInt("reader_scroll_$caminho", nova.posicao)
                .putInt("reader_total_$caminho", nova.total)
                .putInt("reader_limpeza_versao_$caminho", nova.versao)
                .apply()
            true
        }

    /** Versão da limpeza dos personagens (análise, correções e vozes); ausente = 1. Própria, não a da posição. */
    fun versaoPersonagens(caminho: String): Int = p.getInt("reader_personagens_versao_$caminho", 1)

    /** Grava a versão dos personagens depois que a migração (ou a análise do texto atual) salvou os dados. */
    fun salvarVersaoPersonagens(caminho: String, versao: Int) = synchronized(travaLeitura) {
        p.edit().putInt("reader_personagens_versao_$caminho", versao).apply()
    }

    /**
     * Se as vozes atribuídas aos personagens deste livro devem ser usadas (leitura guiada e audiobook).
     * Ausente = true (mantém livros já configurados; livros sem vozes atribuídas continuam só no narrador).
     */
    fun vozesPersonagensAtivas(caminho: String): Boolean =
        if (caminho.isBlank()) true else p.getBoolean("reader_personagens_ativos_$caminho", true)

    /** Alterna entre vozes dos personagens e só narrador para este livro, preservando o elenco salvo. */
    fun salvarVozesPersonagensAtivas(caminho: String, ativo: Boolean) {
        if (caminho.isBlank()) return
        p.edit().putBoolean("reader_personagens_ativos_$caminho", ativo).apply()
    }

    /** Restaura a posição de um backup, mantendo a versão da limpeza que o backup trazia (sem carimbar a atual). */
    internal fun restaurarLeitura(
        caminho: String,
        posicao: Int,
        total: Int,
        versao: Int,
    ): Boolean = synchronized(travaLeitura) {
        if (p.contains("reader_scroll_$caminho") || p.contains("reader_total_$caminho")) return false
        p.edit()
            .putInt("reader_scroll_$caminho", posicao)
            .putInt("reader_total_$caminho", total)
            .putInt("reader_limpeza_versao_$caminho", versao)
            .apply()
        true
    }

    /** Total de parágrafos gravado pelo leitor para o livro; 0 se nunca gravado. */
    fun totalParagrafosLeitura(caminhoLivro: String): Int = p.getInt("reader_total_$caminhoLivro", 0)

    /** Troca de caminho: a posição fica com a mais adiantada (ver [ChavesDeLivro.maiorInteiro]). */
    fun unirPosicaoLeitura(antigo: String, novo: String) {
        if (!p.contains("reader_scroll_$antigo")) return
        val existente = if (p.contains("reader_scroll_$novo")) p.getInt("reader_scroll_$novo", -1) else null
        val resultado = ChavesDeLivro.maiorInteiro(p.getInt("reader_scroll_$antigo", -1), existente) as Int
        synchronized(travaLeitura) { p.edit().putInt("reader_scroll_$novo", resultado).apply() }
    }

    /** Se já há um total de parágrafos gravado para o livro. */
    fun temTotalParagrafosLeitura(caminho: String): Boolean = p.contains("reader_total_$caminho")

    /** Grava só o total de parágrafos do livro (troca de caminho); a posição fica como está. */
    fun salvarTotalParagrafosLeitura(caminho: String, total: Int) = synchronized(travaLeitura) {
        p.edit().putInt("reader_total_$caminho", total).apply()
    }

    /** Grava só a versão da limpeza da posição do livro (troca de caminho). */
    fun salvarVersaoLimpeza(caminho: String, versao: Int) = synchronized(travaLeitura) {
        p.edit().putInt("reader_limpeza_versao_$caminho", versao).apply()
    }

    /** Se já há escolha gravada de vozes dos personagens para o livro (ver [vozesPersonagensAtivas]). */
    fun temVozesPersonagensAtivasSalvas(caminho: String): Boolean = p.contains("reader_personagens_ativos_$caminho")

    /** Apaga o que a leitura guarda do livro (posição, total, versões e vozes dos personagens). */
    fun apagarDadosDeLeitura(caminho: String) {
        p.edit()
            .remove("reader_scroll_$caminho").remove("reader_total_$caminho")
            .remove("reader_limpeza_versao_$caminho").remove("reader_personagens_versao_$caminho")
            .remove("reader_personagens_ativos_$caminho").apply()
    }

    /** Borda lateral onde o botão flutuante de conversão está ancorado. */
    var botaoConversaoBorda: BordaLateral
        get() = if (p.getBoolean("botao_conversao_borda_direita", true)) {
            BordaLateral.DIREITA
        } else {
            BordaLateral.ESQUERDA
        }
        set(v) = p.edit().putBoolean("botao_conversao_borda_direita", v == BordaLateral.DIREITA).apply()

    /** Altura relativa (0..1) do botão flutuante de conversão na área segura da tela. */
    var botaoConversaoFracaoY: Float
        get() = p.getFloat("botao_conversao_fracao_y", PosicaoFlutuante.FRACAO_VERTICAL_PADRAO).coerceIn(0f, 1f)
        set(v) = p.edit().putFloat("botao_conversao_fracao_y", v.coerceIn(0f, 1f)).apply()

    fun getPrefs(): SharedPreferences = p

    companion object {
        private val travaLeitura = Any()
        @Volatile private var coresAppCache: Pair<String, CoresApp>? = null
        @Volatile private var coresLeituraCache: Pair<String, CoresLeitura>? = null
        @Volatile private var paletasFavoritasCache: Pair<String, List<PaletaFavorita>>? = null
        /**
         * Nos processos de síntese (":supertonic", ":pocket", ":sherpa") o Android guarda as preferências lidas na
         * primeira vez e não vê o que a tela de ajustes grava depois: passos e ritmo trocados só valiam quando o
         * processo reiniciava. Lá elas são relidas quando o arquivo muda; no processo do app, nada muda.
         */
        @Suppress("DEPRECATION")
        private val modoDoProcesso: Int by lazy {
            if (processoSecundario()) Context.MODE_PRIVATE or Context.MODE_MULTI_PROCESS else Context.MODE_PRIVATE
        }

        private fun processoSecundario(): Boolean = runCatching {
            val nome = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                android.app.Application.getProcessName()
            } else {
                java.io.File("/proc/self/cmdline").readText().trimEnd('\u0000')
            }
            ':' in nome
        }.getOrDefault(false)

        const val NAME = "audiobookgen_prefs"
        /** Velocidade de narração canônica (a UI mostra este valor; a síntese deve casar). */
        const val RITMO_DEFAULT = 100
        /** Velocidade padrão da leitura guiada para as vozes fora da tabela de [VelocidadePorVoz]. */
        const val GUIDED_SPEED_DEFAULT = 0.9f
        private const val PREFIXO_VELOCIDADE_FAMILIA = "guided_speed_mult_familia_"

        /** Pausa entre blocos da conversão (ms). */
        private const val PAUSA_MS_PADRAO = 600
        const val POCKET_PASSOS_MIN = 1
        const val POCKET_PASSOS_MAX = 20
        const val DOWNLOADS_SIMULTANEOS_PADRAO = 2
        const val TIMBRE_TOM_MIN = -6
        const val TIMBRE_TOM_MAX = 6
        const val TIMBRE_AGUDOS_MAX = 16
        /** Suavização de agudos padrão (dB): −8 dB para as vozes neurais soarem menos metálicas. */
        const val TIMBRE_AGUDOS_PADRAO = 8
        private const val TIMBRE_AGUDOS_PADRAO_ANTIGO_16 = 16
        /** Passos padrão do Pocket TTS (antes 4): a síntese fica mais lenta, mas com mais fidelidade. */
        const val POCKET_PASSOS_PADRAO = 12
        /** Padrões antigos do Pocket: 1 (versão muito antiga) e 4. Quem ainda tem um deles gravado nunca escolheu.
         */
        private const val POCKET_PASSOS_PADRAO_ANTIGO_1 = 1
        private val POCKET_PASSOS_PADROES_ANTIGOS = setOf(POCKET_PASSOS_PADRAO_ANTIGO_1, 4)
        /** Temperatura do Pocket em décimos: 3 (0,3) é o valor estável no aparelho; 7 é o padrão da Kyutai. */
        /** 0,1: no uso, a expressividade baixa é a que menos suprime palavras. */
        /** Expressividade padrão do Pocket: 0,7 (antes 1,0, e 0,1 antes disso). Quem escolheu outro fica com ele. */
        const val POCKET_EXPRESSIVIDADE_PADRAO = 7
        /** 1,0: o padrão anterior. Quem ainda o tem gravado passa uma vez para o padrão novo. */
        private const val POCKET_EXPRESSIVIDADE_PADRAO_ANTIGO = 10
        /** 0,1: a expressividade mais contida (o padrão antigo). */
        const val POCKET_EXPRESSIVIDADE_CONTIDA = 1
        const val POCKET_EXPRESSIVIDADE_MIN = 1
        const val POCKET_EXPRESSIVIDADE_MAX = 10
        /** Tamanho de fonte padrão do leitor (sp). */
        const val READER_FONTE_PADRAO = 16f
        /** Espaçamento padrão entre linhas do leitor. */
        const val READER_ESPACAMENTO_PADRAO = 1.5f
        /** Passos padrão do modelo Supertonic (antes 8, e 5 antes disso: com poucos passos o modelo engolia
         *  mais palavras). */
        const val SUPERTONIC_STEPS_PADRAO = 14
        /** Padrões antigos do Supertonic: 5, 8 e 18 (cada um foi o padrão de uma versão anterior). */
        private const val SUPERTONIC_STEPS_PADRAO_ANTIGO_5 = 5
        private const val SUPERTONIC_STEPS_PADRAO_ANTIGO_8 = 8
        private const val SUPERTONIC_STEPS_PADRAO_ANTIGO_18 = 18
        private val SUPERTONIC_STEPS_PADROES_ANTIGOS = setOf(
            SUPERTONIC_STEPS_PADRAO_ANTIGO_5, SUPERTONIC_STEPS_PADRAO_ANTIGO_8, SUPERTONIC_STEPS_PADRAO_ANTIGO_18,
        )
        const val SUPERTONIC_STEPS_MIN = 2
        const val SUPERTONIC_STEPS_MAX = 20
        /** Pausa padrão entre orações na leitura guiada com kokoro (ms). */
        private const val PAUSA_FINAL_FRASE_MS_PADRAO = 500
        /** Sentinela: usa o padrão interno de cada motor (nunca sobrescreve). */
        const val BUFFER_ADIANTE_AUTOMATICO = -1
        /** Faixa segura exposta ao usuário para [bufferParagrafosAdiante]. */
        const val BUFFER_ADIANTE_MIN = 1
        const val BUFFER_ADIANTE_MAX = 8
    }
}
