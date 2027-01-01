package com.jonjonesbr.audiobookgen.util

import androidx.annotation.StringRes
import com.jonjonesbr.audiobookgen.R

object TtsErrorMapper {
    /**
     * Converte uma mensagem técnica de erro num texto para o usuário. Devolve o ID do recurso
     * (string), para quem chama resolver com o idioma do app.
     */
    @StringRes
    @Suppress("CyclomaticComplexMethod")
    fun toUserMessageRes(raw: String, motorLocal: Boolean = false): Int {
        val r = raw.lowercase()
        val erroNuvem = erroDeMotorNuvem(r)
        return when {
            // O texto fala em "6 GB de memória": antes de qualquer palavra de outro motivo.
            ehZonosIncompativel(r) -> R.string.zonos_incompativel
            "cancelado pelo usuario" in r || "cancelado pelo usuário" in r || "cancelled" in r ->
                R.string.erro_tts_cancelado
            // Leitura do arquivo do livro: nada de rede nem de motor, então vem antes das palavras deles.
            "erro ao ler arquivo" in r -> falhaDeLeitura(r)
            // Motivos do processo isolado :supertonic — ANTES do caso de rede: as mensagens
            // desse motor contêm "voz offline", que colidiria com a keyword "offline" abaixo.
            "processo isolado" in r && ("morreu" in r || "crash" in r) ->
                R.string.erro_tts_offline_sem_memoria
            "processo isolado" in r ->
                R.string.erro_tts_offline_nao_respondeu
            ("nao baixado" in r || "não baixado" in r) && "modelo" in r ->
                R.string.erro_tts_offline_nao_baixada
            "network is unreachable" in r || "cannot connect" in r || "connection refused" in r ||
                "clientconnectorerror" in r || "connectionerror" in r || "gaierror" in r ||
                "nodename nor servname" in r || "failed to establish" in r ||
                // Mensagens de exceção de rede do Java (HttpURLConnection) — ex.: ElevenLabs
                "unable to resolve host" in r || "connect failed" in r || "failed to connect" in r ||
                // "offline" pega erros de rede em ingles, mas nao mensagens PT sobre "voz offline"
                ("offline" in r && "voz" !in r) ->
                R.string.erro_tts_sem_conexao
            "timeout" in r || "timed out" in r ->
                R.string.erro_tts_tempo_esgotado
            "too many requests" in r || "rate limit" in r || "quota" in r || "429" in r ->
                R.string.erro_tts_limite_requisicoes
            erroNuvem != null -> erroNuvem
            "voz" in r && ("indisponivel" in r || "indisponível" in r) ->
                R.string.erro_tts_voz_temporariamente_indisponivel
            "invalid voice" in r || "voice not found" in r ->
                R.string.erro_tts_voz_nao_disponivel
            "no audio was received" in r || "no audio data" in r ->
                R.string.erro_tts_sem_audio
            "badzipfile" in r || "bad zip" in r || "not a zip" in r ->
                R.string.erro_tts_epub_invalido
            "pdfreader" in r || "pdfexception" in r || "invalid pdf" in r || "startxref" in r ->
                R.string.erro_tts_pdf_ilegivel
            "drm" in r || "encrypted" in r || "senha" in r || ("permission" in r && "pdf" in r) ->
                R.string.erro_tts_protegido
            "formato" in r && ("nao suportado" in r || "não suportado" in r) ->
                R.string.erro_tts_formato_nao_suportado
            "texto vazio" in r || "nao contem texto" in r || "não contém texto" in r || "no text" in r ->
                R.string.erro_tts_sem_texto
            "nenhum chunk" in r ->
                R.string.erro_tts_texto_nao_separavel
            else -> falhaFinal(r, motorLocal)
        }
    }

    /** Mensagem `zonos_incompativel`, igual nos três idiomas nestes dois termos. Espera o texto em minúsculas. */
    internal fun ehZonosIncompativel(r: String): Boolean = "zonos3" in r && "armv8.2" in r

    @StringRes
    private fun erroDeMotorNuvem(r: String): Int? = when {
        "gemini" in r -> erroChaveOuRecusa(r, R.string.erro_tts_gemini_recusada, R.string.erro_tts_gemini_invalida)
        "elevenlabs" in r -> erroChaveOuRecusa(
            r, R.string.erro_tts_elevenlabs_recusada, R.string.erro_tts_elevenlabs_invalida
        )
        "openai" in r -> erroOpenAi(r)
        "azure" in r -> erroAzure(r)
        else -> null
    }

    @StringRes
    private fun erroChaveOuRecusa(r: String, @StringRes recusada: Int, @StringRes invalida: Int): Int? = when {
        r.temAlgum("401", "403", "unauthorized", "forbidden") -> recusada
        r.temAlgum("key", "api", "chave") -> invalida
        else -> null
    }

    @StringRes
    private fun erroOpenAi(r: String): Int? = when {
        r.temAlgum("401", "403", "unauthorized", "forbidden") -> R.string.erro_tts_openai_recusada
        "http apenas rede local" in r -> R.string.erro_tts_openai_http_publico
        "url" in r -> R.string.erro_tts_openai_url_invalida
        else -> null
    }

    @StringRes
    private fun erroAzure(r: String): Int? = when {
        r.temAlgum("401", "403", "unauthorized", "forbidden") -> R.string.erro_tts_azure_recusada
        r.temAlgum("regiao", "região", "region") -> R.string.erro_tts_azure_regiao_invalida
        r.temAlgum("key", "api", "chave") -> R.string.erro_tts_azure_invalida
        else -> null
    }

    /** "Erro ao ler arquivo: <motivo>", da extração do texto (utils.extrair_texto_limpo). */
    @StringRes
    private fun falhaDeLeitura(r: String): Int = when {
        "escaneado" in r -> R.string.extracao_pdf_escaneado
        r.temAlgum("senha", "drm", "encrypted") -> R.string.erro_tts_protegido
        "vazio" in r -> R.string.erro_tts_sem_texto
        r.temAlgum("versao_antiga", "não suportado") -> R.string.erro_tts_formato_nao_suportado
        "docx" in r -> R.string.erro_amigavel_arquivo_ilegivel // também diz "not a zip", como o EPUB
        r.temAlgum("arquivo epub", "not a zip") -> R.string.erro_tts_epub_invalido
        "pdf" in r -> R.string.erro_tts_pdf_ilegivel
        else -> R.string.erro_amigavel_arquivo_ilegivel
    }

    /**
     * Mensagens finais do core_processor_android.py. Ficam depois das causas específicas (rede, chave, timeout)
     * e antes do genérico.
     */
    @StringRes
    private fun falhaFinal(r: String, motorLocal: Boolean): Int = when {
        "openrouter" in r && r.temAlgum("chave", "key") -> R.string.erro_tts_openrouter_recusada
        r.temAlgum("blocos nao puderam", "blocos não puderam", "blocos estão ausentes") ->
            if (motorLocal) R.string.erro_tts_blocos_falharam_local else R.string.erro_tts_blocos_falharam
        "formatos incompatíveis" in r -> R.string.erro_tts_formatos_misturados
        r.temAlgum("no space left", "enospc") -> R.string.erro_amigavel_sem_espaco
        r.temAlgum("falha na concatenacao", "falha na concatenação", "falha ao finalizar", "falha ao publicar") ->
            R.string.erro_tts_juncao_falhou
        "memoryerror" in r -> R.string.erro_conversao_memoria
        else -> R.string.erro_tts_generico
    }

    private fun String.temAlgum(vararg termos: String): Boolean = termos.any { it in this }
}
