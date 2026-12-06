package com.vayunmathur.findfamily.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RingControllerTest {

    private class FakePlayer : RingAudioPlayer {
        var started = 0
        var stopped = 0
        override var isPlaying: Boolean = false
        override fun start() {
            started++
            isPlaying = true
        }

        override fun stop() {
            stopped++
            isPlaying = false
        }
    }

    @Test
    fun startThenStopUsesAudioSeam() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fake = FakePlayer()
        val previous = RingController.audioPlayerFactory
        RingController.audioPlayerFactory = { fake }
        try {
            RingController.start(context)
            assertTrue(RingController.ringing.value)
            assertTrue(fake.isPlaying)
            assertEqualsCount(1, fake.started)
            RingController.stop(context)
            assertFalse(RingController.ringing.value)
            assertFalse(fake.isPlaying)
            assertTrue(fake.stopped >= 1)
        } finally {
            RingController.audioPlayerFactory = previous
            RingController.stop(context)
        }
    }

    private fun assertEqualsCount(expected: Int, actual: Int) {
        kotlin.test.assertEquals(expected, actual)
    }
}
