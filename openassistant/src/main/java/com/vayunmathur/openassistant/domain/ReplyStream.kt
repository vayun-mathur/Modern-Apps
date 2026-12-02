package com.vayunmathur.openassistant.domain

/** One piece of a streaming reply, as drained by the writer. */
sealed interface StreamChunk {
    /** Append [text] to the live snapshot. */
    data class Delta(val text: String) : StreamChunk

    /** Replace the live snapshot with [text] (transient progress labels, restarted streams). */
    data class Reset(val text: String) : StreamChunk
}

/**
 * Chunk-at-a-time sink between the model's cumulative callbacks and the DB writer.
 *
 * The engine reports the reply so far on every token; forwarding that string
 * straight to storage re-scans and re-writes the whole reply per token. This
 * buffer turns cumulative reports into deltas, queues them for the writer's
 * 100 ms cadence, and coalesces the queue when the writer falls behind, so
 * the stream path never holds more than [MAX_PENDING_CHUNKS] entries no
 * matter how many tokens arrive. A non-append report (a tool-progress label,
 * a restarted round) becomes a [StreamChunk.Reset].
 *
 * Retained state per conversation: the pending queue (<= [MAX_PENDING_CHUNKS]
 * chunks, coalesced into one when full) plus the last cumulative string the
 * model reported, which is bounded by the reply itself (<= 1024 tokens per
 * round over at most 6 rounds). Drained chunks are the writer's, not held here.
 */
class ReplyStreamBuffer {
    private val pending = ArrayDeque<StreamChunk>()
    private var lastCumulative = ""

    /** Offers the model's cumulative visible text; returns nothing, queueing a delta/reset. */
    @Synchronized
    fun offer(cumulative: String) {
        if (cumulative == lastCumulative) return
        val chunk: StreamChunk = when {
            cumulative.startsWith(lastCumulative) -> StreamChunk.Delta(cumulative.drop(lastCumulative.length))
            else -> StreamChunk.Reset(cumulative)
        }
        lastCumulative = cumulative
        if (chunk is StreamChunk.Delta && chunk.text.isEmpty()) return
        pending.addLast(chunk)
        if (pending.size > MAX_PENDING_CHUNKS) coalesce()
    }

    /** Everything queued since the last drain, in order. */
    @Synchronized
    fun drain(): List<StreamChunk> {
        if (pending.isEmpty()) return emptyList()
        val out = pending.toList()
        pending.clear()
        return out
    }

    /** Queued chunk count, for tests and the writer's bound check. */
    @Synchronized
    fun pendingChunks(): Int = pending.size

    private fun coalesce() {
        // Merge into a single Reset carrying the full current text: the writer
        // replaces its snapshot, which is exactly the cumulative value, so no
        // output is lost and the queue drops back to one entry.
        pending.clear()
        pending.addLast(StreamChunk.Reset(lastCumulative))
    }

    companion object {
        const val MAX_PENDING_CHUNKS = 64

        /** Live DB snapshot cap: past this the writer stops updating until the final reply lands. */
        const val MAX_LIVE_SNAPSHOT_CHARS = 32_768
    }
}

/** Applies [chunks] to a live snapshot builder, capped at [ReplyStreamBuffer.MAX_LIVE_SNAPSHOT_CHARS]. */
fun applyStreamChunks(snapshot: StringBuilder, chunks: List<StreamChunk>) {
    for (chunk in chunks) {
        when (chunk) {
            is StreamChunk.Delta -> {
                val room = ReplyStreamBuffer.MAX_LIVE_SNAPSHOT_CHARS - snapshot.length
                if (room > 0) snapshot.append(chunk.text.take(room))
            }
            is StreamChunk.Reset -> {
                snapshot.setLength(0)
                snapshot.append(chunk.text.take(ReplyStreamBuffer.MAX_LIVE_SNAPSHOT_CHARS))
            }
        }
    }
}
