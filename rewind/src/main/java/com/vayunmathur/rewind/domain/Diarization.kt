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

object Journal {
    fun group(segments: List<DiarizedSegment>): Map<Long, List<List<DiarizedSegment>>> =
        segments.sortedBy { it.startedAt }
            .groupBy { Math.floorDiv(it.startedAt, 86_400_000L) }
            .mapValues { entry -> entry.value.groupBy { it.conversationId }.values.toList() }
}
