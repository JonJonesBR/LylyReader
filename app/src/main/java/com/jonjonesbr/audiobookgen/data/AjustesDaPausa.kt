package com.jonjonesbr.audiobookgen.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Identifica exatamente a versão do áudio que o usuário pode autorizar a substituir. */
internal data class MudancaDeAjustes(val chave: String, val compativel: Boolean)

internal fun ajustesAlterados(context: Context, job: String?): MudancaDeAjustes? {
    if (job == null || !Regex("[0-9a-f]{16}").matches(job)) return null
    val arquivo = File(context.filesDir, "temp/job_$job/progress.json")
    val salvos = runCatching {
        val dados = JSONObject(arquivo.readText())
        dados.optString("ajustes").takeIf { (dados.optJSONArray("completed")?.length() ?: 0) > 0 }
    }.getOrNull() ?: return null
    val prefs = AppPrefs(context)
    val atuais = salvos.split('|').joinToString("|") { parte ->
        when {
            parte.startsWith("st=") -> "st=${prefs.supertonicSteps};folga=0"
            parte.startsWith("pk=") -> "pk=${prefs.pocketPassos};t=${prefs.pocketExpressividade}"
            else -> parte
        }
    }
    val st = "st=([2-9]|1[0-9]|20);folga=0"
    val pk = "pk=([1-9]|1[0-9]|20);t=([1-9]|10)"
    val compativel = Regex("($st|$pk|$st[|]$pk)").matches(salvos)
    return MudancaDeAjustes("$job:$salvos", compativel).takeIf { salvos != atuais }
}
