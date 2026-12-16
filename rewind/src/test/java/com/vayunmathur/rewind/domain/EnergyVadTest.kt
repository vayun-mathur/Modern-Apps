package com.vayunmathur.rewind.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyVadTest {
    @Test fun silenceIsNotSpeechAndToneIs() {
        val vad = EnergyVad()
        assertFalse(vad.isSpeech(FloatArray(512)))
        assertTrue(vad.isSpeech(FloatArray(512) { 0.5f }))
    }
    @Test fun splitterEndsUtteranceAfterPause() {
        val splitter = UtteranceSplitter(pauseMs = 500)
        assertFalse(splitter.accept(isSpeech = true, frameMs = 100))
        assertFalse(splitter.accept(isSpeech = false, frameMs = 400))
        assertTrue(splitter.accept(isSpeech = false, frameMs = 100))
    }
}
