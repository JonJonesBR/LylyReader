package com.jonjonesbr.audiobookgen.data

import android.content.SharedPreferences
import org.json.JSONException

/** Preserva o original antes que uma edição grave uma nova lista sobre JSON ilegível. */
internal fun <T> lerListaProtegida(
    prefs: SharedPreferences,
    chave: String,
    raw: String,
    converter: (String) -> List<T>
): List<T> = try {
    converter(raw)
} catch (_: JSONException) {
    val copia = "${chave}_json_ilegivel"
    if (prefs.getString(copia, null) != raw) prefs.edit().putString(copia, raw).apply()
    emptyList()
}
