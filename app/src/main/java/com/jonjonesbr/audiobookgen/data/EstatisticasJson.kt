package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.domain.TotaisArquivados
import org.json.JSONArray
import org.json.JSONObject

// Formato das estatísticas nas preferências e no backup (ver StatsStore).

internal fun diasParaJsonArray(dias: List<StatsStore.DiaStats>): JSONArray {
    val arr = JSONArray()
    dias.forEach {
        arr.put(JSONObject().put("data", it.data).put("ouvidos", it.minutosOuvidos).put("lidos", it.minutosLidos))
    }
    return arr
}

internal fun diasDeJsonArray(arr: JSONArray): List<StatsStore.DiaStats> =
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val data = o.optString("data", "")
        if (data.isBlank()) null else StatsStore.DiaStats(data, o.optInt("ouvidos", 0), o.optInt("lidos", 0))
    }

internal fun arquivadoParaJson(arquivado: TotaisArquivados): JSONObject {
    val obj = JSONObject().put("ouvidos", arquivado.ouvidos).put("lidos", arquivado.lidos)
    arquivado.ate?.let { obj.put("ate", it) }
    return obj
}

/** Backup sem o campo (ou com campo ilegível) vira arquivo zerado, sem data. */
internal fun arquivadoDeJson(obj: JSONObject?): TotaisArquivados {
    if (obj == null) return TotaisArquivados(0, 0, null)
    return TotaisArquivados(
        ouvidos = obj.optInt("ouvidos", 0),
        lidos = obj.optInt("lidos", 0),
        ate = obj.optString("ate", "").takeIf { it.isNotBlank() }
    )
}
