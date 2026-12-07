package com.vayunmathur.library.wearlink.openassistant

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Phone <-> watch protocol for the Wear OS OpenAssistant companion.
 *
 * Shared by the phone and watch experiences of the single `:openassistant`
 * APK through `:library:wearlink`; the golden-JSON tests in
 * `:openassistant` pin this code's wire format.
 *
 * Transport (Watch conduit client, `WearLinkClientNode`, appId
 * `openassistant`): the watch sends one transcribed query as a message
 * ([QUERY_PATH], watch -> phone); the phone runs its existing
 * tool-enabled inference engine and replies with one answer message
 * ([ANSWER_PATH], phone -> watch). The watch never runs a model: the
 * Gemma 4 engine stays on the phone, and the watch speaks the returned
 * text with its own text-to-speech. Delivery needs a live conduit
 * session; with no phone reachable the watch says so honestly and
 * nothing is queued as if answered.
 */
object WearAssistantProtocol {
    /** Message path (watch -> phone): one [WearAssistantQuery] JSON. */
    const val QUERY_PATH = "/openassistant/query"

    /** Message path (phone -> watch): one [WearAssistantAnswer] JSON. */
    const val ANSWER_PATH = "/openassistant/answer"

    /** Longest transcribed query, in chars; longer transcripts are truncated by the sender. */
    const val MAX_QUERY_CHARS = 2_000

    /** Longest answer text, in chars; the phone truncates spoken answers to this. */
    const val MAX_ANSWER_CHARS = 8_000

    /** Wire JSON: unknown keys ignored so a newer side never breaks an older one. */
    val json: Json = Json { ignoreUnknownKeys = true }
}

/** One watch-originated spoken query, as [WearAssistantProtocol.QUERY_PATH]. */
@Serializable
data class WearAssistantQuery(
    /** Correlation id chosen by the watch; the answer echoes it. */
    val id: String,
    /** Transcribed user speech (already capped at [WearAssistantProtocol.MAX_QUERY_CHARS]). */
    val text: String,
)

/** The phone's reply to one [WearAssistantQuery], as [WearAssistantProtocol.ANSWER_PATH]. */
@Serializable
data class WearAssistantAnswer(
    /** The [WearAssistantQuery.id] this answers; stale answers are dropped by the watch. */
    val id: String,
    /** Answer text to speak and caption; empty when [error] is set. */
    val text: String = "",
    /** Human-readable failure (phone unreachable engine, timeout, ...); empty on success. */
    val error: String = "",
)

/** Serialises [query] for the query message (the golden-pinned wire form). */
fun encodeWearAssistantQuery(query: WearAssistantQuery): ByteArray =
    WearAssistantProtocol.json.encodeToString(query).encodeToByteArray()

/** Parses a query message; null when malformed (the phone ignores it). */
fun decodeWearAssistantQuery(body: ByteArray): WearAssistantQuery? =
    runCatching {
        WearAssistantProtocol.json.decodeFromString<WearAssistantQuery>(body.decodeToString())
    }.getOrNull()?.takeIf { it.id.isNotBlank() && it.text.isNotBlank() }

/** Serialises [answer] for the answer message (the golden-pinned wire form). */
fun encodeWearAssistantAnswer(answer: WearAssistantAnswer): ByteArray =
    WearAssistantProtocol.json.encodeToString(answer).encodeToByteArray()

/** Parses an answer message; null when malformed (the watch keeps waiting or times out honestly). */
fun decodeWearAssistantAnswer(body: ByteArray): WearAssistantAnswer? =
    runCatching {
        WearAssistantProtocol.json.decodeFromString<WearAssistantAnswer>(body.decodeToString())
    }.getOrNull()?.takeIf { it.id.isNotBlank() }
