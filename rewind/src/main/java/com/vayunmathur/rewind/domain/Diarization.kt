package com.vayunmathur.rewind.domain

data class Utterance(val startedAt: Long, val text: String)

data class DiarizedSegment(
    val startedAt: Long,
    val text: String,
    val speaker: String,
    val conversationId: String,
)

object Diarization {
    const val CONVERSATION_GAP_MS = 60_000L

    fun assign(utterances: List<Utterance>): List<DiarizedSegment> {
        val sorted = utterances.sortedBy { it.startedAt }
        val out = ArrayList<DiarizedSegment>(sorted.size)
        var conversation = 0
        var turn = 0
        var previous: Long? = null
        for (utterance in sorted) {
            val prev = previous
            if (prev != null && utterance.startedAt - prev > CONVERSATION_GAP_MS) {
                conversation++
                turn = 0
            }
            out += DiarizedSegment(utterance.startedAt, utterance.text.trim(), "Speaker ${turn % 2 + 1}", "conversation-$conversation")
            turn++
            previous = utterance.startedAt
        }
        return out.filter { it.text.isNotEmpty() }
    }
}

/**
 * Online conversation and speaker assignment for live capture: splits conversations on gaps past
 * [conversationGapMs], clusters real speaker embeddings per conversation via
 * [OnlineSpeakerClusterer] when available, and falls back to the alternating-turn heuristic when an
 * utterance has no embedding.
 */
class OnlineDiarizer(
    threshold: Double = 0.70,
    private val conversationGapMs: Long = Diarization.CONVERSATION_GAP_MS,
) {
    private val clusterer = OnlineSpeakerClusterer(threshold = threshold)
    private var conversation = 0
    private var turn = 0
    private var previousAt: Long? = null

    fun accept(
        startedAt: Long,
        text: String,
        embedding: FloatArray?,
    ): DiarizedSegment? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val prev = previousAt
        if (prev != null && startedAt - prev > conversationGapMs) {
            conversation++
            turn = 0
            clusterer.reset()
        }
        val speaker =
            if (embedding != null && embedding.isNotEmpty()) {
                clusterer.assign(embedding)
            } else {
                "Speaker ${turn % 2 + 1}"
            }
        turn++
        previousAt = startedAt
        return DiarizedSegment(startedAt, trimmed, speaker, "conversation-$conversation")
    }
}

object Journal {
    fun group(segments: List<DiarizedSegment>): Map<Long, List<List<DiarizedSegment>>> =
        segments.sortedBy { it.startedAt }
            .groupBy { Math.floorDiv(it.startedAt, 86_400_000L) }
            .mapValues { entry -> entry.value.groupBy { it.conversationId }.values.toList() }
}
