package com.vayunmathur.uniflix.platform

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.util.Base64

private val sessionJsonFormat = Json { ignoreUnknownKeys = true }

/**
 * Session-state keys the maintained plugins save via `login()` (or a
 * refreshed resolve): the union of the per-plugin session tables in
 * `plugins/README.md`, including ancillary state (`deviceId`, `region`,
 * `profileId`, assertions and key material). This set drives secret
 * redaction ([configSecretValues]); it is NOT the signed-in definition
 * (that is [ADDON_SIGNIN_KEYS], expiry-aware) and NOT the sign-out removal
 * set (that is the [ADDON_SIGNOUT_KEYS] superset).
 */
internal val ADDON_SESSION_KEYS: Set<String> = setOf(
    "cookie", "accessToken", "refreshToken", "masterToken", "userIdToken",
    "esn", "securityLevel", "applicationSessionId", "keyId", "hmacKey",
    "deviceAssertion", "apiKey", "configJson", "expiresAt", "profileId",
)

/**
 * Keys whose presence actually establishes a saved session: the
 * cookie/token/master-token family. Ancillary saved state (`expiresAt`,
 * `profileId`, `apiKey`, `configJson`, `deviceAssertion`, `keyId`,
 * `hmacKey`, `deviceId`, `region`) alone never reads as signed in.
 * Expiry gates apply on top of presence — see [isAddonSignedIn].
 */
internal val ADDON_SIGNIN_KEYS: Set<String> = setOf(
    "cookie", "accessToken", "refreshToken", "masterToken", "userIdToken",
    "esn", "securityLevel", "applicationSessionId",
)

/**
 * Sign-out removal set: [ADDON_SESSION_KEYS] plus the extra session state
 * plugins actually save (Max anonymous/tenant state, device and region
 * binding), so Sign out leaves no resumable session behind. Credentials
 * and user-set options are never in this set.
 */
internal val ADDON_SIGNOUT_KEYS: Set<String> = ADDON_SESSION_KEYS + setOf(
    "anonToken", "sessionState", "fingerprintId", "homeMarket", "tenant",
    "deviceId", "region",
)

/** Non-blank string values in a config JSON object string, by key. */
internal fun configValues(configJson: String): Map<String, String> = runCatching {
    sessionJsonFormat.parseToJsonElement(configJson).jsonObject.entries.mapNotNull { (key, value) ->
        val text = (value as? JsonPrimitive)?.content
        if (text.isNullOrBlank()) null else key to text
    }.toMap()
}.getOrDefault(emptyMap())

/** Non-blank string keys present in a config JSON object string. */
internal fun configKeys(configJson: String): Set<String> = configValues(configJson).keys

/**
 * Normalises an epoch value (seconds or milliseconds) to epoch-ms, or null
 * when unparseable. Values below 1e11 are read as seconds (current epoch-s
 * is ~1.7e9, epoch-ms ~1.7e12), anything larger as milliseconds already.
 */
internal fun epochMs(raw: String?): Long? {
    val value = raw?.trim()?.toDoubleOrNull() ?: return null
    if (value <= 0) return null
    val asLong = value.toLong()
    return if (asLong < 100_000_000_000L) asLong * 1_000L else asLong
}

private fun decodeBase64(text: String): ByteArray? {
    val padded = text.trim().let { it + "=".repeat((4 - it.length % 4) % 4) }
    return runCatching { Base64.getUrlDecoder().decode(padded) }
        .recoverCatching { Base64.getDecoder().decode(padded) }
        .getOrNull()
}

private fun jsonObjectOf(text: String): JsonObject? = runCatching {
    sessionJsonFormat.parseToJsonElement(text).jsonObject
}.getOrNull()

/** The `exp` claim (epoch-ms) of a JWT access token, without verification. */
internal fun jwtExpiryMs(token: String): Long? {
    val parts = token.trim().split('.')
    if (parts.size != 3) return null
    val payload = decodeBase64(parts[1]) ?: return null
    val obj = jsonObjectOf(payload.toString(Charsets.UTF_8)) ?: return null
    return epochMs((obj["exp"] as? JsonPrimitive)?.content)
}

/**
 * Expiry (epoch-ms) of a Netflix master token: an `expiration` field on the
 * token JSON itself (seconds or ms), or inside its base64 `tokendata`
 * payload (seconds, per the plugin's token table). Null when unparseable.
 */
internal fun netflixMasterTokenExpiryMs(masterToken: String): Long? {
    val outer = jsonObjectOf(masterToken.trim()) ?: run {
        // A bare base64 token payload is the last shape to try.
        val decoded = decodeBase64(masterToken) ?: return null
        return epochMs(
            (jsonObjectOf(decoded.toString(Charsets.UTF_8))?.get("expiration") as? JsonPrimitive)
                ?.content,
        )
    }
    epochMs((outer["expiration"] as? JsonPrimitive)?.content)?.let { return it }
    val tokendata = (outer["tokendata"] as? JsonPrimitive)?.content ?: return null
    val decoded = decodeBase64(tokendata) ?: return null
    val inner = jsonObjectOf(decoded.toString(Charsets.UTF_8)) ?: return null
    return epochMs((inner["expiration"] as? JsonPrimitive)?.content)
}

/**
 * True when the config holds a live saved session. Presence in
 * [ADDON_SIGNIN_KEYS] is the base rule, gated by any parseable expiry the
 * config carries:
 *
 * - Netflix: a parseable master-token expiry gates the whole session (no
 *   refresh token exists); an unparseable token counts by presence.
 * - Disney+: a parseable `expiresAt` gates its access/refresh pair.
 * - Max: an expired JWT access token still counts when a refresh token is
 *   saved (Max can refresh it); without one, the JWT expiry gates it.
 * - Paramount+: the cookie carries no expiry data, so presence counts.
 *
 * An unparseable expiry never hides a session (presence counts), so a new
 * token shape cannot strand a signed-in viewer.
 */
internal fun isAddonSignedIn(configJson: String, nowMs: Long = System.currentTimeMillis()): Boolean {
    val values = configValues(configJson)
    val present = values.keys intersect ADDON_SIGNIN_KEYS
    if (present.isEmpty()) return false

    values["masterToken"]?.let { masterToken ->
        val expiry = netflixMasterTokenExpiryMs(masterToken)
        if (expiry != null) return expiry > nowMs
        return true
    }

    epochMs(values["expiresAt"])?.let { expiresAt ->
        if (expiresAt > nowMs) return true
        // Disney pair expired: only a non-token session key can still count.
        return (present - setOf("accessToken", "refreshToken")).isNotEmpty()
    }

    values["accessToken"]?.let { accessToken ->
        if ("refreshToken" in present) return true
        val expiry = jwtExpiryMs(accessToken)
        if (expiry != null && expiry <= nowMs) {
            return (present - setOf("accessToken")).isNotEmpty()
        }
    }
    return true
}
