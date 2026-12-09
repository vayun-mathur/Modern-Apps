package com.vayunmathur.cast.platform.mirror

import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCrypto
import android.media.MediaFormat
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.cast.protocol.VideoCodec
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowMediaCodec

@Implements(MediaCodec::class)
class ShadowMediaCodecFailingConfigure : ShadowMediaCodec() {

    @Suppress("UnusedParameter")
    @Implementation
    fun configure(
        format: MediaFormat?,
        surface: Surface?,
        crypto: MediaCrypto?,
        flags: Int,
    ) {
        if (failConfigure) throw IllegalStateException("simulated configure failure")
    }

    @Implementation
    fun start() = Unit

    @Implementation
    fun stop() = Unit

    @Implementation
    fun release() {
        releaseCalls++
    }

    companion object {
        var failConfigure: Boolean = false
        var releaseCalls: Int = 0

        fun reset() {
            failConfigure = false
            releaseCalls = 0
        }
    }
}

@Implements(AudioRecord::class)
class ShadowAudioRecordFailingStart {

    @Implementation
    fun getState(): Int = AudioRecord.STATE_INITIALIZED

    @Implementation
    fun startRecording() {
        if (failStartRecording) throw IllegalStateException("simulated startRecording failure")
    }

    @Implementation
    fun stop() = Unit

    @Implementation
    fun release() {
        releaseCalls++
    }

    companion object {
        var failStartRecording: Boolean = false
        var releaseCalls: Int = 0

        fun reset() {
            failStartRecording = false
            releaseCalls = 0
        }
    }
}

/**
 * Regression tests proving failed encoder startup releases allocated native MediaCodec /
 * AudioRecord handles rather than leaking them.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(shadows = [ShadowMediaCodecFailingConfigure::class, ShadowAudioRecordFailingStart::class])
class CodecLeakTest {

    @Before
    fun setUp() {
        FakeEncoders.install()
        ShadowMediaCodecFailingConfigure.reset()
        ShadowAudioRecordFailingStart.reset()
    }

    @After
    fun tearDown() {
        ShadowMediaCodecFailingConfigure.reset()
        ShadowAudioRecordFailingStart.reset()
        FakeEncoders.reset()
    }

    @Test
    fun `video encoder releases MediaCodec when configure throws`() {
        ShadowMediaCodecFailingConfigure.failConfigure = true
        val encoder = VideoEncoder(VideoCodec.Hevc, 640, 480, 30f, 1_000_000)
        assertFalse(encoder.start())
        assertEquals(1, ShadowMediaCodecFailingConfigure.releaseCalls)
    }

    @Test
    fun `opus encoder releases MediaCodec when configure throws`() {
        ShadowMediaCodecFailingConfigure.failConfigure = true
        val opus = OpusEncoder()
        assertFalse(opus.start())
        assertEquals(1, ShadowMediaCodecFailingConfigure.releaseCalls)
    }

    @Test
    fun `audio encoder releases AudioRecord and Opus codec when startRecording throws`() {
        ShadowAudioRecordFailingStart.failStartRecording = true
        val encoder = AudioEncoder(projection = null)
        assertFalse(encoder.start())
        assertEquals(1, ShadowAudioRecordFailingStart.releaseCalls)
        assertEquals(1, ShadowMediaCodecFailingConfigure.releaseCalls)
    }
}
