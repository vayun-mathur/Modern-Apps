package com.vayunmathur.uniflix.platform

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

private val arkoseJsonFormat = Json { ignoreUnknownKeys = true }

/** Marker a plugin's `login()` throws when Max demands an Arkose challenge. */
internal const val ARKOSE_CHALLENGE_MARKER = "ARKOSE_CHALLENGE "

/** Transient Arkose proof keys: only the token is transient; the public site key persists. */
internal val ARKOSE_CONFIG_KEYS: Set<String> = setOf("arkoseToken")

/** One parsed Arkose challenge: the page inputs the plugin supplied. */
data class ParsedArkoseChallenge(
    val siteKey: String, val apiDomain: String, val blob: String = "", val language: String = "en-US",
)

/**
 * Parses the Arkose challenge marker out of a sign-in failure message: a
 * message that is exactly `ARKOSE_CHALLENGE ` followed by JSON (newer
 * plugins add `"blob"`/`"language"`; older markers default blob "" and
 * language "en-US"). The host's JS provider wraps plugin errors with the
 * display name, so the marker is located anywhere in the message. Null when
 * there is no marker, the JSON is malformed, or siteKey/apiDomain is blank.
 */
internal fun parseArkoseChallenge(message: String?): ParsedArkoseChallenge? {
    val text = message ?: return null
    val markerIndex = text.indexOf(ARKOSE_CHALLENGE_MARKER)
    if (markerIndex < 0) return null
    val jsonText = text.substring(markerIndex + ARKOSE_CHALLENGE_MARKER.length).trim()
    if (jsonText.isBlank()) return null
    val obj = runCatching {
        arkoseJsonFormat.parseToJsonElement(jsonText).jsonObject
    }.getOrNull() ?: return null
    val siteKey = (obj["siteKey"] as? JsonPrimitive)?.content?.trim().orEmpty()
    val apiDomain = (obj["apiDomain"] as? JsonPrimitive)?.content?.trim().orEmpty()
    if (siteKey.isBlank() || apiDomain.isBlank()) return null
    val blob = (obj["blob"] as? JsonPrimitive)?.content.orEmpty()
    val language = (obj["language"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() } ?: "en-US"
    return ParsedArkoseChallenge(siteKey, apiDomain, blob, language)
}

/** Returns [updates] without the one-shot Arkose token, which is never persisted. */
internal fun withoutArkoseKeys(updates: Map<String, String>): Map<String, String> =
    updates.filterKeys { key -> ARKOSE_CONFIG_KEYS.none { it.equals(key, ignoreCase = true) } }

