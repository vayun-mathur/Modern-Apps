package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReplyStreamTest {

    @Test fun deltasReconstructTheCumulativeReply() {
        val buffer = ReplyStreamBuffer()
        val snapshot = StringBuilder()
        var cumulative = ""
        for (piece in listOf("Hello", "Hello, ", "Hello, world", "Hello, world!")) {
            cumulative = piece
            buffer.offer(piece)
            applyStreamChunks(snapshot, buffer.drain())
        }
        assertEquals("Hello, world!", snapshot.toString())
        assertEquals(cumulative, snapshot.toString())
    }

    @Test fun nonAppendReportResetsTheSnapshot() {
        val buffer = ReplyStreamBuffer()
        val snapshot = StringBuilder()
        buffer.offer("Searching the web…")
        applyStreamChunks(snapshot, buffer.drain())
        assertEquals("Searching the web…", snapshot.toString())
        buffer.offer("The answer is 42.")
        applyStreamChunks(snapshot, buffer.drain())
        assertEquals("The answer is 42.", snapshot.toString())
    }

    @Test fun pendingQueueStaysBoundedWithoutDraining() {
        val buffer = ReplyStreamBuffer()
        var text = ""
        repeat(10_000) { i ->
            text += "x"
            buffer.offer(text)
            assertTrue(buffer.pendingChunks() <= ReplyStreamBuffer.MAX_PENDING_CHUNKS, "pending=${buffer.pendingChunks()} at $i")
        }
        val snapshot = StringBuilder()
        applyStreamChunks(snapshot, buffer.drain())
        assertEquals(text, snapshot.toString())
        assertEquals(0, buffer.pendingChunks())
    }

    @Test fun liveSnapshotIsCapped() {
        val buffer = ReplyStreamBuffer()
        val big = "y".repeat(ReplyStreamBuffer.MAX_LIVE_SNAPSHOT_CHARS + 5_000)
        buffer.offer(big)
        val snapshot = StringBuilder()
        applyStreamChunks(snapshot, buffer.drain())
        assertEquals(ReplyStreamBuffer.MAX_LIVE_SNAPSHOT_CHARS, snapshot.length)
    }
}
