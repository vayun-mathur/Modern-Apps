package com.vayunmathur.games.kart.platform

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.sin

/**
 * Zero-asset procedural SFX synthesizer backed by Android [AudioTrack].
 *
 * Generates 16-bit PCM clips mathematically on a background worker with a mute flag
 * persisted in `KartDataStore`. Safely degrades to a no-op in headless/Robolectric tests.
 */
@Suppress("TooManyFunctions", "MagicNumber")
class KartAudio {
    @Volatile
    var muted: Boolean = false

    private val executor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "kart-sfx").apply { isDaemon = true }
        }

    @Volatile
    private var lastEnginePulseMs: Long = 0L

    /** Countdown beep (`isGo = false` for 3-2-1, `true` for GO launch chord). */
    fun playCountdown(isGo: Boolean) {
        if (muted) return
        val pcm =
            if (isGo) {
                synthChord(floatArrayOf(523.25f, 659.25f, 783.99f, 1046.5f), durationMs = 280, gain = 0.28f)
            } else {
                synthTone(freqStart = 440f, freqEnd = 440f, durationMs = 150, gain = 0.24f)
            }
        playPcm(pcm)
    }

    /** Crisp dual-tone coin pickup chime. */
    fun playCoinPickup() {
        if (muted) return
        playPcm(synthSequence(listOf(987.77f to 65, 1318.51f to 130), gain = 0.22f))
    }

    /** Drift spark chime rising across Tier 1 (Blue), Tier 2 (Orange), Tier 3 (Purple). */
    fun playDriftSpark(tier: Int) {
        if (muted) return
        val base =
            when (tier) {
                1 -> 587.33f
                2 -> 783.99f
                else -> 1046.50f
            }
        playPcm(synthTone(freqStart = base, freqEnd = base * 1.25f, durationMs = 110, gain = 0.20f))
    }

    /** Rising turbine boost whoosh. */
    fun playBoost() {
        if (muted) return
        playPcm(synthWhoosh(freqStart = 220f, freqEnd = 860f, durationMs = 260, gain = 0.26f))
    }

    /** Item-box pickup roulette sparkle arpeggio. */
    fun playItemRoulette() {
        if (muted) return
        playPcm(synthSequence(listOf(523.25f to 45, 659.25f to 45, 783.99f to 45, 1046.50f to 90), gain = 0.20f))
    }

    /** Punchy shell / bomb / banana impact thud. */
    fun playShellHit() {
        if (muted) return
        playPcm(synthTone(freqStart = 210f, freqEnd = 58f, durationMs = 190, gain = 0.30f))
    }

    /** Resonant Sonic Horn shockwave blast. */
    fun playSonicHorn() {
        if (muted) return
        playPcm(synthChord(floatArrayOf(220f, 330f, 440f, 659.25f), durationMs = 280, gain = 0.28f))
    }

    /** Crackling Storm Zap (Lightning) descending sweep. */
    fun playLightning() {
        if (muted) return
        playPcm(synthWhoosh(freqStart = 1200f, freqEnd = 140f, durationMs = 340, gain = 0.28f))
    }

    /** Energetic 4-note Final Lap jingle. */
    fun playFinalLap() {
        if (muted) return
        playPcm(
            synthSequence(
                listOf(587.33f to 85, 739.99f to 85, 880.00f to 85, 1174.66f to 220),
                gain = 0.25f,
            ),
        )
    }

    /** Race finish fanfare. */
    fun playFinishFanfare(won: Boolean) {
        if (muted) return
        val notes =
            if (won) {
                listOf(523.25f to 95, 659.25f to 95, 783.99f to 95, 1046.50f to 300)
            } else {
                listOf(440.00f to 110, 392.00f to 110, 349.23f to 240)
            }
        playPcm(synthSequence(notes, gain = 0.26f))
    }

    /** Subtle periodic engine RPM hum pulse scaled by live speed (`km/h`). */
    fun pulseEngineRpm(
        speedKmh: Int,
        nowMs: Long,
    ) {
        if (muted || speedKmh < 15) return
        if (nowMs - lastEnginePulseMs < ENGINE_PULSE_INTERVAL_MS) return
        lastEnginePulseMs = nowMs
        val freq = 68f + speedKmh.coerceIn(0, 260) * 0.72f
        playPcm(synthTone(freqStart = freq, freqEnd = freq * 1.03f, durationMs = 85, gain = 0.05f))
    }

    /** Dispatch native SFX bitflags emitted in `standings_json`. */
    fun dispatchSfxFlags(flags: Int) {
        if (muted || flags == 0) return
        if (flags and SFX_COIN != 0) playCoinPickup()
        if (flags and SFX_BOOST != 0) playBoost()
        if (flags and SFX_ITEM != 0) playItemRoulette()
        if (flags and SFX_SHELL_HIT != 0) playShellHit()
        if (flags and SFX_HORN != 0) playSonicHorn()
        if (flags and SFX_LIGHTNING != 0) playLightning()
        if (flags and SFX_TRICK != 0) playDriftSpark(3)
    }

    /** Shut down background audio executor cleanly. */
    fun release() {
        executor.shutdownNow()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun playPcm(samples: ShortArray) {
        if (samples.isEmpty() || executor.isShutdown) return
        runCatching {
            executor.execute {
                try {
                    val bytes = samples.size * 2
                    val track =
                        AudioTrack
                            .Builder()
                            .setAudioAttributes(
                                AudioAttributes
                                    .Builder()
                                    .setUsage(AudioAttributes.USAGE_GAME)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                    .build(),
                            ).setAudioFormat(
                                AudioFormat
                                    .Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(SAMPLE_RATE)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                    .build(),
                            ).setBufferSizeInBytes(bytes.coerceAtLeast(MIN_BUFFER_BYTES))
                            .setTransferMode(AudioTrack.MODE_STATIC)
                            .build()
                    track.write(samples, 0, samples.size)
                    track.play()
                    Thread.sleep(((samples.size * 1000L) / SAMPLE_RATE + 25L).coerceAtMost(600L))
                    track.stop()
                    track.release()
                } catch (_: Throwable) {
                    // Headless/Robolectric or transient audio focus loss: safe silent fallback.
                }
            }
        }
    }

    /** Pure PCM waveform generators (package-visible for deterministic unit tests). */
    companion object {
        const val SAMPLE_RATE = 22_050
        private const val MIN_BUFFER_BYTES = 1_024
        private const val ENGINE_PULSE_INTERVAL_MS = 180L

        const val SFX_COIN = 1 shl 0
        const val SFX_BOOST = 1 shl 1
        const val SFX_ITEM = 1 shl 2
        const val SFX_SHELL_HIT = 1 shl 3
        const val SFX_HORN = 1 shl 4
        const val SFX_LIGHTNING = 1 shl 5
        const val SFX_TRICK = 1 shl 6

        internal fun synthTone(
            freqStart: Float,
            freqEnd: Float,
            durationMs: Int,
            gain: Float,
        ): ShortArray {
            val count = (SAMPLE_RATE * durationMs) / 1_000
            val out = ShortArray(count)
            var phase = 0.0
            for (i in 0 until count) {
                val t = i.toFloat() / count.coerceAtLeast(1)
                val freq = freqStart + (freqEnd - freqStart) * t
                val env = envelope(t)
                phase += 2.0 * PI * freq / SAMPLE_RATE
                val sample = sin(phase) * env * gain
                out[i] =
                    (sample * Short.MAX_VALUE)
                        .toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        .toShort()
            }
            return out
        }

        internal fun synthChord(
            freqs: FloatArray,
            durationMs: Int,
            gain: Float,
        ): ShortArray {
            val count = (SAMPLE_RATE * durationMs) / 1_000
            val out = ShortArray(count)
            val scale = gain / freqs.size.coerceAtLeast(1)
            for (i in 0 until count) {
                val t = i.toFloat() / count.coerceAtLeast(1)
                val env = envelope(t)
                var sum = 0.0
                for (f in freqs) {
                    sum += sin(2.0 * PI * f * i / SAMPLE_RATE)
                }
                out[i] =
                    (sum * env * scale * Short.MAX_VALUE)
                        .toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        .toShort()
            }
            return out
        }

        internal fun synthSequence(
            notes: List<Pair<Float, Int>>,
            gain: Float,
        ): ShortArray {
            val chunks = notes.map { (f, ms) -> synthTone(f, f, ms, gain) }
            val total = chunks.sumOf { it.size }
            val out = ShortArray(total)
            var offset = 0
            for (c in chunks) {
                c.copyInto(out, destinationOffset = offset)
                offset += c.size
            }
            return out
        }

        internal fun synthWhoosh(
            freqStart: Float,
            freqEnd: Float,
            durationMs: Int,
            gain: Float,
        ): ShortArray {
            val count = (SAMPLE_RATE * durationMs) / 1_000
            val out = ShortArray(count)
            var phase = 0.0
            var noise = 0x1357_9BDF
            for (i in 0 until count) {
                val t = i.toFloat() / count.coerceAtLeast(1)
                val freq = freqStart + (freqEnd - freqStart) * t
                phase += 2.0 * PI * freq / SAMPLE_RATE
                noise = noise xor (noise shl 13)
                noise = noise xor (noise ushr 17)
                noise = noise xor (noise shl 5)
                val n = (noise and 0xFFFF) / 32768.0 - 1.0
                val sample = (sin(phase) * 0.7 + n * 0.3) * envelope(t) * gain
                out[i] =
                    (sample * Short.MAX_VALUE)
                        .toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        .toShort()
            }
            return out
        }

        private fun envelope(t: Float): Float {
            val attack = (t / 0.08f).coerceIn(0f, 1f)
            val decay = ((1f - t) / 0.25f).coerceIn(0f, 1f)
            return attack * decay
        }
    }
}
