package com.vayunmathur.findfamily.platform

import android.content.Context
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Vibrator
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Shadows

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
            assertEquals(1, fake.started)
            RingController.stop(context)
            assertFalse(RingController.ringing.value)
            assertFalse(fake.isPlaying)
            assertTrue(fake.stopped >= 1)
        } finally {
            RingController.audioPlayerFactory = previous
            RingController.stop(context)
        }
    }

    @Test
    fun autoStopFiresMonotonicallyAndTokenPreventsStaleStop() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fake = FakePlayer()
        val prevFactory = RingController.audioPlayerFactory
        val prevDelay = RingController.autoStopDelayMs
        val prevClock = RingController.elapsedRealtimeProvider
        var monotonicMs = 10_000L
        RingController.audioPlayerFactory = { fake }
        RingController.autoStopDelayMs = 120L
        RingController.elapsedRealtimeProvider = { monotonicMs }
        try {
            RingController.start(context)
            assertTrue(RingController.ringing.value)
            assertEquals(10_000L, RingController.startedAtElapsedMs)

            // Wait for auto-stop to fire unconditionally after delay.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (RingController.ringing.value && System.nanoTime() < deadline) {
                Thread.sleep(20)
            }
            assertFalse(RingController.ringing.value)
            assertFalse(fake.isPlaying)

            // Restarting mid-ring increments the token so the first timer cannot stop the second ring.
            RingController.autoStopDelayMs = 150L
            RingController.start(context)
            Thread.sleep(80)
            RingController.autoStopDelayMs = 400L
            RingController.start(context)
            Thread.sleep(150) // Past the first timer's 150ms, before the second timer's 400ms.
            assertTrue(RingController.ringing.value)

            val deadline2 = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (RingController.ringing.value && System.nanoTime() < deadline2) {
                Thread.sleep(20)
            }
            assertFalse(RingController.ringing.value)
        } finally {
            RingController.audioPlayerFactory = prevFactory
            RingController.autoStopDelayMs = prevDelay
            RingController.elapsedRealtimeProvider = prevClock
            RingController.stop(context)
        }
    }

    @Test
    fun concurrentStartAndStopStayConsistent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prevFactory = RingController.audioPlayerFactory
        val prevDelay = RingController.autoStopDelayMs
        RingController.audioPlayerFactory = { FakePlayer() }
        RingController.autoStopDelayMs = 60_000L
        try {
            val latch = CountDownLatch(2)
            val t1 = Thread {
                repeat(50) { RingController.start(context) }
                latch.countDown()
            }
            val t2 = Thread {
                repeat(50) { RingController.stop(context) }
                latch.countDown()
            }
            t1.start()
            t2.start()
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            RingController.stop(context)
            assertFalse(RingController.ringing.value)
        } finally {
            RingController.audioPlayerFactory = prevFactory
            RingController.autoStopDelayMs = prevDelay
            RingController.stop(context)
        }
    }

    @Test
    fun androidRingAudioPlayerReleasesFailedPlayerFallsBackToAlarmAndVibrates() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ringtoneUri = Uri.parse("content://settings/system/ringtone")
        val alarmUri = Uri.parse("content://settings/system/alarm_alert")
        val attemptedUris = mutableListOf<Uri>()
        var releasedCount = 0
        var startedCount = 0

        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        val shadowVibrator = Shadows.shadowOf(vibrator)

        val player = AndroidRingAudioPlayer(
            context = context,
            mediaPlayerFactory = {
                object : MediaPlayer() {
                    private var uri: Uri? = null
                    private var playing = false
                    override fun setDataSource(context: Context, uri: Uri) {
                        this.uri = uri
                        attemptedUris.add(uri)
                        if (uri == ringtoneUri) throw IOException("ringtone unavailable")
                    }
                    override fun prepare() {}
                    override fun start() {
                        startedCount++
                        playing = true
                    }
                    override fun stop() {
                        playing = false
                    }
                    override fun isPlaying(): Boolean = playing
                    override fun release() {
                        releasedCount++
                        playing = false
                    }
                }
            },
            ringtoneUriProvider = { type ->
                when (type) {
                    RingtoneManager.TYPE_RINGTONE -> ringtoneUri
                    RingtoneManager.TYPE_ALARM -> alarmUri
                    else -> null
                }
            },
            vibratorOverride = { vibrator },
        )

        player.start()
        assertEquals(listOf(ringtoneUri, alarmUri), attemptedUris)
        assertEquals(1, releasedCount, "failed ringtone MediaPlayer must be released")
        assertEquals(1, startedCount, "alarm fallback MediaPlayer must start")
        assertTrue(shadowVibrator.isVibrating, "vibration must start independently of ringtone failure")
        assertTrue(player.isPlaying)

        player.stop()
        assertEquals(2, releasedCount)
        assertFalse(shadowVibrator.isVibrating)
        assertFalse(player.isPlaying)
    }

    @Test
    fun androidRingAudioPlayerStillVibratesWhenNoRingtoneUrisExist() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        val shadowVibrator = Shadows.shadowOf(vibrator)
        val player = AndroidRingAudioPlayer(
            context = context,
            ringtoneUriProvider = { null },
            vibratorOverride = { vibrator },
        )
        player.start()
        assertTrue(shadowVibrator.isVibrating)
        player.stop()
        assertFalse(shadowVibrator.isVibrating)
    }

    @Test
    fun duplicateRingIdWithinTtlDoesNotRestartPlayer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fake = FakePlayer()
        val prevFactory = RingController.audioPlayerFactory
        val prevClock = RingController.elapsedRealtimeProvider
        var nowElapsed = 50_000L
        RingController.audioPlayerFactory = { fake }
        RingController.elapsedRealtimeProvider = { nowElapsed }
        RingController.clearHandledRingIdForTest()
        try {
            RingController.start(context, ringId = "watch-1")
            assertEquals(1, fake.started)
            nowElapsed += 1_000L
            RingController.start(context, ringId = "watch-1")
            assertEquals(1, fake.started)
            RingController.start(context, ringId = "watch-2")
            assertEquals(2, fake.started)
        } finally {
            RingController.audioPlayerFactory = prevFactory
            RingController.elapsedRealtimeProvider = prevClock
            RingController.clearHandledRingIdForTest()
            RingController.stop(context)
        }
    }
}
