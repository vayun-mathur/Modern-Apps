package com.vayunmathur.wallet.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime

private val RGB_NUMBER_REGEX = Regex("""\d+""")

/**
 * Pure .pkpass parsing: operates on the unzipped file map the data layer
 * supplies, so it has no Android or zip-stream dependencies and is unit
 * testable on synthetic maps.
 */
object PkPassParser {
    private val json = Json { ignoreUnknownKeys = true }

    /** Lowercase hex SHA-1 of [bytes], the manifest hash format. */
    fun sha1Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * [PassTrust.VERIFIED_MANIFEST] only when a `signature` file is present,
     * `manifest.json` parses as a filename-to-hash map, and every entry's
     * SHA-1 matches the actual file bytes. Anything else is
     * [PassTrust.UNSIGNED_OR_INVALID]. No Apple certificate chain is checked.
     */
    fun verifyManifest(files: Map<String, ByteArray>): PassTrust {
        val manifest = parseManifest(files) ?: return PassTrust.UNSIGNED_OR_INVALID
        val allMatch =
            manifest.entries.all { (name, expected) ->
                val bytes = files[name]
                val expectedHash = runCatching { expected.jsonPrimitive.content }.getOrNull()
                bytes != null && expectedHash != null && sha1Hex(bytes).equals(expectedHash, ignoreCase = true)
            }
        return if (allMatch) PassTrust.VERIFIED_MANIFEST else PassTrust.UNSIGNED_OR_INVALID
    }

    private fun parseManifest(files: Map<String, ByteArray>): JsonObject? {
        if (!files.containsKey("signature")) return null
        val manifestBytes = files["manifest.json"] ?: return null
        val manifest =
            runCatching {
                json.parseToJsonElement(manifestBytes.decodeToString()).jsonObject
            }.getOrNull()
        return manifest?.takeIf { it.isNotEmpty() && it.containsKey("pass.json") }
    }

    /** Parses [files] (unzipped .pkpass contents), or null when pass.json is unusable. */
    fun parse(files: Map<String, ByteArray>): ParsedPass? {
        val passBytes = files["pass.json"] ?: return null
        val root =
            runCatching {
                json.parseToJsonElement(passBytes.decodeToString()).jsonObject
            }.getOrNull() ?: return null
        val serial = root.string("serialNumber")
        val typeId = root.string("passTypeIdentifier")
        if (serial.isBlank() || typeId.isBlank()) return null
        val (kind, style) =
            listOf(
                PassKind.BOARDING_PASS to "boardingPass",
                PassKind.EVENT_TICKET to "eventTicket",
                PassKind.COUPON to "coupon",
                PassKind.GENERIC to "generic",
                PassKind.STORE_CARD to "storeCard",
            ).firstOrNull { (_, key) -> root[key] is JsonObject }
                ?.let { (k, key) -> k to (root[key] as JsonObject) }
                ?: (PassKind.GENERIC to JsonObject(emptyMap()))
        val barcodeObj =
            (root["barcode"] as? JsonObject)
                ?: (root["barcodes"] as? JsonArray)?.firstNotNullOfOrNull { it as? JsonObject }
        return ParsedPass(
            kind = kind,
            passTypeIdentifier = typeId,
            serialNumber = serial,
            organizationName = root.string("organizationName"),
            description = root.string("description"),
            logoText = root.string("logoText"),
            primaryFields = style.fields("primaryFields"),
            secondaryFields = style.fields("secondaryFields"),
            auxiliaryFields = style.fields("auxiliaryFields"),
            backFields = style.fields("backFields"),
            barcode =
                barcodeObj
                    ?.let {
                        PassBarcode(it.string("format"), it.string("message"))
                    }?.takeIf { it.message.isNotBlank() },
            relevantDate = root.string("relevantDate"),
            expirationDate = root.string("expirationDate"),
            backgroundColor = root.string("backgroundColor"),
            foregroundColor = root.string("foregroundColor"),
            trust = verifyManifest(files),
        )
    }

    private fun JsonObject.string(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull().orEmpty()

    private fun JsonObject.fields(key: String): List<PassField> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            PassField(obj.string("key"), obj.string("label"), obj.string("value"))
        }
    }
}

/** Primary, then secondary, then auxiliary fields in display order. */
fun ParsedPass.flattenedFrontFields(): List<PassField> = primaryFields + secondaryFields + auxiliaryFields

/** Epoch millis for an ISO-8601 date string, or null when blank/unparseable. */
fun isoToEpochMs(value: String): Long? {
    val text = value.trim()
    if (text.isEmpty()) return null
    return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
}

/** True when [expirationDate] is set and already past at [nowMs]. */
fun isExpired(
    expirationDate: String,
    nowMs: Long,
): Boolean {
    val expiry = isoToEpochMs(expirationDate) ?: return false
    return expiry < nowMs
}

/** Parses an `rgb(r, g, b)` colour string to an ARGB long, or null. */
fun parseRgbColor(value: String): Long? {
    val matches = RGB_NUMBER_REGEX.findAll(value.trim()).take(3).toList()
    if (matches.size < 3) return null
    val r = matches[0].value.toLongOrNull()?.coerceIn(0, 255) ?: return null
    val g = matches[1].value.toLongOrNull()?.coerceIn(0, 255) ?: return null
    val b = matches[2].value.toLongOrNull()?.coerceIn(0, 255) ?: return null
    return (0xFFL shl 24) or (r shl 16) or (g shl 8) or b
}

/**
 * Orders passes upcoming-first: non-expired before expired, then by relevant
 * date ascending (passes without one last), keeping input order within ties.
 */
fun <T> orderPasses(
    items: List<T>,
    relevantDate: (T) -> String,
    expirationDate: (T) -> String,
    nowMs: Long,
): List<T> =
    items.sortedWith(
        compareBy(
            { if (isExpired(expirationDate(it), nowMs)) 1 else 0 },
            { isoToEpochMs(relevantDate(it)) ?: Long.MAX_VALUE },
        ),
    )
