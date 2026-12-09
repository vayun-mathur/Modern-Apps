package com.vayunmathur.cast.tv.platform

import android.media.MediaCodec
import android.media.MediaCrypto
import android.media.MediaFormat
import android.view.Surface
import com.vayunmathur.cast.protocol.VideoCodec
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowMediaCodec

@Implements(MediaCodec::class)
class ShadowTvMediaCodecFailing : ShadowMediaCodec() {

    @Suppress("UnusedParameter")
    @Implementation
    fun configure(
        format: MediaFormat?,
        surface: Surface?,
        crypto: MediaCrypto?,
        flags: Int,
    ) {
        failWith?.let { throw it }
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
        var failWith: Throwable? = null
        var releaseCalls: Int = 0

        fun reset() {
            failWith = null
            releaseCalls = 0
        }
    }
}

/**
 * Regression tests proving VideoDecoder.start() releases the allocated MediaCodec when
 * configure fails and handles IOException without crashing the receiver loop.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowTvMediaCodecFailing::class])
class VideoDecoderLeakTest {

    @BeforeTest
    fun setUp() {
        FakeDecoders.install()
        ShadowTvMediaCodecFailing.reset()
    }

    @AfterTest
    fun tearDown() {
        ShadowTvMediaCodecFailing.reset()
        FakeDecoders.reset()
    }

    @Test
    fun videoDecoderReleasesCodecWhenConfigureThrows() {
        ShadowTvMediaCodecFailing.failWith = IllegalStateException("simulated decoder configure failure")
        val surface = TestSurface()
        try {
            val decoder = VideoDecoder(surface.surface, VideoCodec.Hevc)
            assertFalse(decoder.start(1920, 1080))
            assertEquals(1, ShadowTvMediaCodecFailing.releaseCalls)
        } finally {
            surface.texture.release()
        }
    }

    @Test
    fun videoDecoderCatchesIoExceptionAndReleasesCodec() {
        ShadowTvMediaCodecFailing.failWith = IOException("simulated codec allocation I/O failure")
        val surface = TestSurface()
        try {
            val decoder = VideoDecoder(surface.surface, VideoCodec.Hevc)
            assertFalse(decoder.start(1920, 1080))
            assertEquals(1, ShadowTvMediaCodecFailing.releaseCalls)
        } finally {
            surface.texture.release()
        }
    }
}
