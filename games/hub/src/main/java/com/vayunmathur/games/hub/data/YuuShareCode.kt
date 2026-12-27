package com.vayunmathur.games.hub.data

import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64

/** Decoded offline Yuu share payload ready to preview or import into Room. */
@Serializable
data class YuuSharePayload(
    val name: String,
    val config: YuuFaceConfig,
)

/**
 * Compact, offline, versioned share-code codec for exchanging Yuus between phones
 * via copy/paste with zero networking (`YUU1:<url-safe-base64-json>`).
 */
object YuuShareCode {
    const val PREFIX = "YUU1:"
    private const val MAX_CODE_CHARS = 2048
    private const val MAX_NAME_CHARS = 48

    private val compactJson =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

    /** Encodes a Yuu [name] and [config] into a compact copyable share code. */
    fun encode(
        name: String,
        config: YuuFaceConfig,
    ): String {
        val cleanName = name.trim().take(MAX_NAME_CHARS).ifBlank { "Yuu" }
        val payload = YuuSharePayload(name = cleanName, config = config.sanitized())
        val jsonBytes = compactJson.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(jsonBytes)
        return "$PREFIX$encoded"
    }

    /**
     * Validates and decodes an offline share code. Returns `null` for any blank,
     * oversized, wrong-prefix, corrupt-Base64, or invalid-JSON input without throwing.
     */
    fun decode(raw: String): YuuSharePayload? {
        val trimmed = raw.trim().replace(Regex("\\s+"), "")
        if (trimmed.isEmpty() || trimmed.length > MAX_CODE_CHARS || !trimmed.startsWith(PREFIX)) {
            return null
        }
        val body = trimmed.removePrefix(PREFIX)
        if (body.isEmpty()) return null
        val jsonText =
            try {
                val bytes = Base64.getUrlDecoder().decode(body)
                bytes.toString(Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                return null
            }
        val parsed =
            try {
                compactJson.decodeFromString<YuuSharePayload>(jsonText)
            } catch (_: SerializationException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
        val cleanName = parsed.name.trim().take(MAX_NAME_CHARS)
        if (cleanName.isBlank()) return null
        return YuuSharePayload(name = cleanName, config = parsed.config.sanitized())
    }
}
