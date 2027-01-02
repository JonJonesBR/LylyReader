package com.jonjonesbr.audiobookgen.domain

import androidx.annotation.StringRes
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper

/**
 * Motivo, no idioma do app, da falha de uma voz do aparelho (pacote baixado ou motor do Android). Nunca fala de
 * internet, de chave nem do arquivo do livro. Erro sem motivo conhecido devolve `erro_tts_generico`.
 */
@StringRes
internal fun motivoDaVozLocal(erro: String?): Int {
    val r = erro.orEmpty().lowercase()
    fun tem(vararg termos: String) = termos.any { it in r }
    return when {
        TtsErrorMapper.ehZonosIncompativel(r) -> R.string.zonos_incompativel
        tem("clonagem", "cloning", "clonación") -> R.string.clone_prep_needed
        tem(
            "baixe ", "download ", "descarga ", "não baixado", "nao baixado",
            "not downloaded", "no descargad", "modelo ausente"
        ) -> R.string.erro_tts_offline_nao_baixada
        tem("no space left", "enospc") -> R.string.erro_amigavel_sem_espaco
        tem("morreu", "encerrado", "memória", "outofmemory") -> R.string.erro_tts_offline_sem_memoria
        tem("processo", "timeout", "tempo esgotado", "conectar ao motor") -> R.string.erro_tts_offline_nao_respondeu
        tem(
            "não encontrada", "não foi encontrada", "não reconhecid", "inválido:", "indisponível",
            "not found", "not recognized", "unrecognized", "unavailable",
            "no encontrada", "no se encontró", "no reconocida", "no disponible",
        ) -> R.string.erro_tts_voz_nao_disponivel
        else -> R.string.erro_tts_generico
    }
}
