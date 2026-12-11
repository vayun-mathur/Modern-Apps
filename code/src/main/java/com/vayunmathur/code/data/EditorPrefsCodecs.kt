package com.vayunmathur.code.data

import com.vayunmathur.code.domain.UserSnippet
import com.vayunmathur.library.log.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val CODECS_TAG = "EditorPrefsCodecs"

/** JSON codecs for the snippet list and fold state stored in [EditorPrefs]. */
internal fun encodeSnippets(snippets: List<UserSnippet>): String {
    val array = JSONArray()
    for (s in snippets) {
        val obj =
            JSONObject()
                .put("trigger", s.trigger)
                .put("template", s.template)
        if (s.languageId != null) obj.put("lang", s.languageId)
        array.put(obj)
    }
    return array.toString()
}

internal fun decodeSnippets(raw: String?): List<UserSnippet> {
    if (raw.isNullOrEmpty()) return emptyList()
    return try {
        val array = JSONArray(raw)
        (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            UserSnippet(
                trigger = obj.optString("trigger"),
                template = obj.optString("template"),
                languageId = if (!obj.isNull("lang")) obj.getString("lang") else null,
            )
        }
    } catch (e: JSONException) {
        Log.error(CODECS_TAG, "Corrupt snippets preference; resetting to empty", e)
        emptyList()
    }
}

internal fun encodeFoldState(state: Map<String, List<Int>>): String {
    val obj = JSONObject()
    for ((path, lines) in state) obj.put(path, JSONArray(lines))
    return obj.toString()
}

internal fun decodeFoldState(raw: String?): Map<String, List<Int>> {
    if (raw.isNullOrEmpty()) return emptyMap()
    return try {
        val obj = JSONObject(raw)
        buildMap {
            for (key in obj.keys()) {
                val arr = obj.getJSONArray(key)
                put(key, (0 until arr.length()).map { arr.getInt(it) })
            }
        }
    } catch (e: JSONException) {
        Log.error(CODECS_TAG, "Corrupt fold-state preference; resetting to empty", e)
        emptyMap()
    }
}
