package com.vayunmathur.rewind.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnlineSpeakerClustererTest {
    @Test fun sameSpeakerStaysAndNewSpeakerSplits() {
        val clusterer = OnlineSpeakerClusterer(threshold = 0.70)
        assertEquals("Speaker 1", clusterer.assign(floatArrayOf(1f, 0f)))
        assertEquals("Speaker 1", clusterer.assign(floatArrayOf(0.99f, 0.1f)))
        assertEquals("Speaker 2", clusterer.assign(floatArrayOf(0f, 1f)))
        assertEquals(2, clusterer.speakerCount)
    }

    @Test fun cosineIsOneForIdenticalVectors() {
        assertEquals(1.0, OnlineSpeakerClusterer.cosine(floatArrayOf(3f, 4f), floatArrayOf(3f, 4f)), 0.001)
    }

    @Test fun onlineDiarizerClustersRealEmbeddingsAndResetsAcrossConversationGap() {
        val diarizer = OnlineDiarizer(threshold = 0.70)
        val alice = floatArrayOf(1f, 0f, 0f)
        val alice2 = floatArrayOf(0.98f, 0.1f, 0f)
        val bob = floatArrayOf(0f, 1f, 0f)

        val s1 = diarizer.accept(1_000L, "Hello", alice)!!
        val s2 = diarizer.accept(5_000L, "Still me", alice2)!!
        val s3 = diarizer.accept(10_000L, "Hi Alice", bob)!!
        // Gap > 60s starts a new conversation and resets speaker numbering.
        val s4 = diarizer.accept(100_000L, "New chat", bob)!!

        assertEquals("Speaker 1", s1.speaker)
        assertEquals("conversation-0", s1.conversationId)
        assertEquals("Speaker 1", s2.speaker)
        assertEquals("Speaker 2", s3.speaker)
        assertEquals("conversation-0", s3.conversationId)
        assertEquals("Speaker 1", s4.speaker)
        assertEquals("conversation-1", s4.conversationId)
        assertNull(diarizer.accept(101_000L, "   ", alice))
    }

    @Test fun onlineDiarizerFallsBackToTurnHeuristicWithoutEmbeddings() {
        val diarizer = OnlineDiarizer(threshold = 0.70)
        assertEquals("Speaker 1", diarizer.accept(1_000L, "First", null)!!.speaker)
        assertEquals("Speaker 2", diarizer.accept(5_000L, "Second", null)!!.speaker)
        assertEquals("Speaker 1", diarizer.accept(10_000L, "Third", null)!!.speaker)
    }
}
