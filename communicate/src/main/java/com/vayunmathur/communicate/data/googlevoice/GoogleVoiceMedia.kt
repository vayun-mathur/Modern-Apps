package com.vayunmathur.communicate.data.googlevoice

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Media/phone/tree helpers for [GoogleVoiceParser] (split for file length).
 * Behavior identical, call sites unchanged.
 */

internal fun JsonArray.normalizedBodyText(hasMedia: Boolean): String {
    val raw = strAt(GoogleVoiceParser.ITEM_BODY).orEmpty()
    return if (hasMedia && raw.trim().isMmsStatusLabel()) "" else raw
}

internal fun String.isMmsStatusLabel(): Boolean = when (trim().lowercase()) {
    "mms sent", "mms received" -> true
    else -> false
}

internal fun JsonArray.hasMediaMetadata(): Boolean =
    getOrNull(GoogleVoiceParser.ITEM_MEDIA_FLAG)?.let(::hasMediaMetadataIn) == true

internal fun hasMediaMetadataIn(el: JsonElement): Boolean = allStrings(el).any {
    it.looksLikeMimeType() || it.looksLikeAttachmentId()
}

internal fun String.looksLikeMimeType(): Boolean {
    val lower = trim().lowercase()
    return lower.startsWith("image/") || lower.startsWith("video/") || lower.startsWith("audio/")
}

internal fun String.looksLikeAttachmentId(): Boolean =
    Regex("^[A-Za-z0-9_.-]+-\\d+$").matches(trim())

internal fun JsonArray.mediaUrlsIn(): List<String> {
    val text = strAt(GoogleVoiceParser.ITEM_BODY).orEmpty()
    val knownNonMedia = buildSet {
        strAt(GoogleVoiceParser.ITEM_ID)?.let(::add)
        strAt(GoogleVoiceParser.ITEM_OWN)?.let(::add)
        text.takeIf { it.isNotBlank() }?.let(::add)
        strAt(GoogleVoiceParser.ITEM_COUNTERPARTY)?.let(::add)
    }
    return mediaUrlStrings(this)
        .filterNot { it in knownNonMedia }
        .distinct()
}

internal fun mediaUrlStrings(el: JsonElement): List<String> {
    val out = mutableListOf<String>()
    fun visit(e: JsonElement) {
        when (e) {
            is JsonArray -> e.forEach { visit(it) }
            is JsonObject -> e.values.forEach { visit(it) }
            is JsonPrimitive -> if (e.isString) {
                val url = e.content.trim()
                if (looksLikeMediaUrl(url)) out.add(url)
            }
        }
    }
    visit(el)
    return out
}

internal fun looksLikeMediaUrl(raw: String): Boolean {
    val parsed = runCatching { java.net.URI(raw) }.getOrNull() ?: return false
    if (!parsed.scheme.equals("https", ignoreCase = true)) return false
    val host = parsed.host?.lowercase() ?: return false
    val path = parsed.rawPath?.lowercase().orEmpty()
    val isGoogleAttachmentHost = host == "googleusercontent.com" ||
        host.endsWith(".googleusercontent.com") ||
        host == "ggpht.com" ||
        host.endsWith(".ggpht.com") ||
        host == "lh3.google.com" ||
        (host == "voice.google.com" && path.startsWith("/media"))
    if (!isGoogleAttachmentHost) return false
    val lower = raw.lowercase()
    return lower.contains("=s") ||
        lower.contains("/mms") ||
        lower.contains("/media") ||
        lower.contains("image") ||
        lower.endsWith(".jpg") ||
        lower.endsWith(".jpeg") ||
        lower.endsWith(".png") ||
        lower.endsWith(".gif") ||
        lower.endsWith(".webp")
}

internal fun recordId(record: JsonArray): String? =
    (record.firstOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * Carrier transcription for a folder-4 voicemail item: slot 6 holds
 * `[overallConfidence, [[word, null, null, wordConfidence], ...]]`, or null
 * when the message hasn't been transcribed yet. Words join with single spaces.
 */
internal fun JsonArray.transcriptText(): String? {
    val block = getOrNull(GoogleVoiceParser.ITEM_TRANSCRIPT) as? JsonArray ?: return null
    val words = block.getOrNull(1) as? JsonArray ?: return null
    return words.mapNotNull { (it as? JsonArray)?.getOrNull(0) as? JsonPrimitive }
        .filter { it.isString }
        .map { it.content }
        .filter { it.isNotBlank() }
        .joinToString(" ")
        .takeIf { it.isNotBlank() }
}

internal fun JsonArray.strAt(i: Int): String? =
    (getOrNull(i) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonArray.longAt(i: Int): Long? =
    (getOrNull(i) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()

internal fun JsonArray.arrAt(i: Int): JsonArray? = getOrNull(i) as? JsonArray
