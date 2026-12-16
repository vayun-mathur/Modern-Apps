package com.vayunmathur.rewind.domain

import org.junit.Assert.assertEquals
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
}
