package com.vayunmathur.cast.platform.mirror

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import com.vayunmathur.library.log.Log
import com.vayunmathur.cast.protocol.AudioCodec
import com.vayunmathur.cast.protocol.CodecLimits
import com.vayunmathur.cast.protocol.CodecNegotiation
import com.vayunmathur.cast.protocol.VideoCodec

private const val TAG = "EncoderSupport"

/** Bits per megabit, for turning a bitrate range into a log line. */
private const val BITS_PER_MEGABIT = 1_000_000.0

/**
 * What this device can actually encode.
 *
 * Deliberately **not** built on `camera/.../CodecSupport.kt`: that asks CameraX what the camera
 * pipeline supports, which says nothing about a `MediaCodec` fed by a `VirtualDisplay`. The two
 * questions only look alike.
 *
 * Both answers gate real behaviour rather than being informational: without a hardware surface
 * encoder for any negotiated codec there is nothing to mirror, and `audio/opus` encoders are genuinely absent
 * on some devices, which the UI has to be able to explain.
 *
 * **Hardware is a requirement, not a preference.** This used to take the first `MediaCodecList` match
 * for one MIME type, which worked only because every device has a hardware H.264 encoder listed
 * first. With AV1 in the picture that assumption breaks: `c2.android.av1.encoder` is a software codec
 * that publishes a very large envelope, so trusting list order would advertise 1344x2992 realtime
 * from something that cannot do it - and the negotiation would believe it.
 */
object EncoderSupport {

    /**
     * From the protocol rather than from `MediaFormat`.
     *
     * The TV looks up its decoder by the same name, and the two used to be written out
     * independently on each side - one agreement kept in two places, which is one place too many.
     * A `val` rather than a `const` because the protocol's enum is where it now lives.
     */
    val AUDIO_MIME = AudioCodec.Opus.mimeType

    fun audioEncoderName(): String? {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        return codecs.firstOrNull { info ->
            info.isEncoder &&
                info.supportedTypes.any { it.equals(AUDIO_MIME, ignoreCase = true) } &&
                runCatching { info.getCapabilitiesForType(AUDIO_MIME) }.isSuccess
        }?.name
    }

    /**
     * Every codec this phone has a hardware surface encoder for, with each one's frame rate stated
     * **for [width] x [height]** rather than for the easiest frame in its envelope.
     *
     * This is one half of what [CodecNegotiation.choose] intersects; the other comes off the wire.
     * An empty list means this device cannot mirror at all, which is a named refusal. H.264 is in
     * the list it walks, behind AV1 and H.265, so a phone with only a hardware H.264 encoder -
     * and a television that advertised only H.264 - still mirrors, at H.264's higher bitrate.
     *
     * **The geometry is a parameter because a rate without one means nothing.**
     * `supportedFrameRates` is the ceiling for the *smallest* frame the encoder accepts: on the
     * Pixel 9 Pro XL AV1 reports 480 there while holding around 10 fps at 4K. Since
     * [CodecNegotiation.choose] enforces the 30 fps floor against this list, an envelope-wide figure
     * meant AV1 was selected for a frame it cannot encode, and all the downstream clamp could do
     * about it was give up resolution instead.
     */
    fun videoCodecs(width: Int, height: Int): List<CodecLimits> =
        CodecNegotiation.PREFERENCE.mapNotNull { codec ->
            val info = hardwareSurfaceEncoder(codec) ?: run {
                Log.status(TAG, "no hardware surface encoder for ${codec.label} (${codec.mimeType})")
                return@mapNotNull null
            }
            val video = info.videoCapabilities(codec) ?: return@mapNotNull null
            val limits = runCatching {
                CodecLimits(
                    codec = codec,
                    maxWidth = video.supportedWidths.upper,
                    maxHeight = video.supportedHeights.upper,
                    // Truncated to the Int this envelope is expressed in, and truncated rather
                    // than rounded so the cap is never advertised above what was measured.
                    maxFrameRate = video.sustainableFrameRate(width, height).toInt(),
                    maxBitRate = video.bitrateRange.upper,
                )
            }.getOrNull() ?: return@mapNotNull null
            Log.status(
                TAG,
                "${codec.label} encodes up to ${limits.maxWidth}x${limits.maxHeight} and holds " +
                    "${limits.maxFrameRate}fps at ${width}x$height, " +
                    "${limits.maxBitRate / BITS_PER_MEGABIT} Mbit/s on ${info.name}",
            )
            limits
        }

    /**
     * The hardware encoder [codec] will be instantiated on.
     *
     * `COLOR_FormatSurface` is the requirement that matters. An encoder that only accepts byte
     * buffers would mean reading pixels back from the display and pushing them in by hand, which is
     * both slow and pointless when `createInputSurface()` exists.
     */
    fun videoEncoderName(codec: VideoCodec): String? = hardwareSurfaceEncoder(codec)?.name

    /**
     * CBR if this encoder advertises it, VBR otherwise.
     *
     * CBR is what makes a screen encoder spend the bitrate it was given - left on VBR, this one
     * answered a 12 Mbit/s target with a measured 4.18 Mbit/s. It is asked for rather than assumed
     * because `configure()` throws on a mode the encoder does not support, and no picture at all
     * would be a worse outcome than a soft one.
     */
    fun videoBitrateMode(codec: VideoCodec, name: String): Int {
        val supported = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS)
                .codecInfos
                .first { it.name == name }
                .getCapabilitiesForType(codec.mimeType)
                .encoderCapabilities
                ?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        }.getOrNull() == true
        return if (supported) {
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
        } else {
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
        }
    }

    /**
     * The rate [codec]'s hardware encoder actually holds at [width] x [height], or `0` when there
     * is no encoder or no answer.
     *
     * The public face of [sustainableFrameRate], for callers deciding what rate to *ask* for rather
     * than what size to send. [clampToEncoder] answers the opposite question - it treats the rate as
     * fixed and gives up resolution - which is right for mirroring, where the rate was negotiated,
     * and wrong for a desktop, where the panel's resolution is the point and the rate is what should
     * yield. Asking here first is what stops a 4K desktop being stepped down to 1080p to chase 60fps.
     */
    fun sustainableFrameRate(codec: VideoCodec, width: Int, height: Int): Float {
        val info = hardwareSurfaceEncoder(codec) ?: return 0f
        val video = info.videoCapabilities(codec) ?: return 0f
        return runCatching { video.sustainableFrameRate(width, height) }.getOrDefault(0f)
    }

    /**
     * Reduce [width] x [height] to something [codec]'s encoder will accept **at [frameRate]**.
     *
     * Native phone resolutions are not always encodable: `MediaCodec` advertises a maximum size, an
     * alignment requirement, and a supported-performance envelope, and a portrait 1344x2992 sits
     * outside what some encoders will take even though the same pixel count in landscape is fine.
     * Rather than let `configure()` throw, the aspect ratio is preserved and the size stepped down
     * until the codec agrees.
     *
     * **The rate is part of the question, and used not to be.** This asked `isSizeSupported`, which
     * answers only whether the frame fits the envelope - a 4-megapixel portrait frame an encoder will
     * take at 15 fps passes it. Nothing then held the encoder to the 30 fps the handshake had already
     * advertised, so it under-delivered in silence: measured at 11 fps against a negotiated 30. Frame
     * rate is the floor here and resolution is what yields to it.
     *
     * Returns the input unchanged when there is no encoder to ask, so the caller's own failure
     * handling stays the single place that deals with "this device cannot encode".
     */
    fun clampToEncoder(
        codec: VideoCodec,
        width: Int,
        height: Int,
        frameRate: Float,
    ): Pair<Int, Int> {
        val info = hardwareSurfaceEncoder(codec) ?: return width to height
        val video = info.videoCapabilities(codec) ?: return width to height

        // **Stepped down, not transposed.** A previous version of this comment claimed it would
        // "believe the transposed limits instead" when an encoder reports only a landscape envelope,
        // which the code never did - and could not: transposing the limits would mean sending a
        // rotated picture, since nothing between here and the TV turns the frame back. Portrait
        // 1344x2992 against a landscape-only envelope therefore rides the ladder down to something
        // that fits, which costs resolution and is logged rather than silent.
        if (video.realtime(width, height, frameRate)) return width to height
        val ceiling = video.sustainableFrameRate(width, height)
        var scale = 1.0
        repeat(MAX_CLAMP_STEPS) {
            scale *= CLAMP_STEP
            val w = (width * scale).toInt().alignedDown(video.widthAlignment)
            val h = (height * scale).toInt().alignedDown(video.heightAlignment)
            if (w <= 0 || h <= 0) return width to height
            if (video.realtime(w, h, frameRate)) {
                Log.status(
                    TAG,
                    "${width}x$height tops out at ${ceiling}fps on " +
                        "${info.name}; stepping down to ${w}x$h to hold ${frameRate}fps",
                )
                return w to h
            }
        }
        // Nothing in the ladder satisfied both. The caller's size is returned rather than a guess,
        // and this line is the only warning that the advertised frame rate is now aspirational.
        Log.status(
            TAG,
            "no size with this aspect ratio does ${frameRate}fps on ${info.name}; " +
                "sending ${width}x$height, which tops out at ${ceiling}fps",
        )
        return width to height
    }

    /**
     * Whether this encoder will do [width] x [height] at [frameRate] *in realtime*.
     *
     * **Measured rates first, because the advertised ones are optimistic.** This used to argue that
     * `getSupportedPerformancePoints` was the platform's own honest statement of what it could
     * sustain. On the Pixel 9 Pro XL it is not: the performance points put `c2.google.av1.encoder`
     * at 180 fps for 1080p and 60 fps for 4K, while the same device's `measured-frame-rate-*` data
     * says 40 fps at 1080p, which interpolates to around 10 at 4K. `c2.exynos.hevc.encoder` measures
     * 45-54 fps at 4K. AV1 is first in [CodecNegotiation.PREFERENCE], so believing the performance
     * points hands 4K to the one encoder that cannot hold 30 fps at it.
     *
     * So the three tests run in order of how much each was actually measured: [achievableFrameRate],
     * then the performance points, then `areSizeAndRateSupported` - which is derived from a
     * macroblock-throughput figure and is exactly why a software AV1 encoder would say yes to
     * 1344x2992@30.
     *
     * **An unmeasured geometry defers to the next test rather than being refused.** Measured data is
     * optional and some encoders publish none at all; treating silence as a no would exclude codecs
     * that are fine. The hardware filter has already run by the time anything asks, so the remaining
     * risk is the mild one - a hardware encoder refused a size it would in fact have taken.
     */
    private fun MediaCodecInfo.VideoCapabilities.realtime(
        width: Int,
        height: Int,
        frameRate: Float,
    ): Boolean = runCatching {
        achievableFrameRate(width, height)?.let { return@runCatching it >= frameRate }
        val points = supportedPerformancePoints
        if (points.isNullOrEmpty()) {
            areSizeAndRateSupported(width, height, frameRate.toDouble())
        } else {
            val wanted = MediaCodecInfo.VideoCapabilities.PerformancePoint(
                width,
                height,
                Math.ceil(frameRate.toDouble()).toInt(),
            )
            points.any { it.covers(wanted) }
        }
    }.getOrDefault(false)

    /**
     * The rate this encoder holds at [width] x [height], from the most measured source with an
     * answer.
     *
     * [achievableFrameRate] first for the reason [realtime] gives. `getSupportedFrameRatesFor` is
     * next because it is at least size-aware, generous though it is. `supportedFrameRates` is the
     * last resort and is only truthful for very small frames - it is what this used to hand
     * [CodecNegotiation.choose] for every geometry.
     */
    private fun MediaCodecInfo.VideoCapabilities.sustainableFrameRate(
        width: Int,
        height: Int,
    ): Float {
        if (width <= 0 || height <= 0) return supportedFrameRates.upper.toFloat()
        achievableFrameRate(width, height)?.let { return it.toFloat() }
        runCatching { getSupportedFrameRatesFor(width, height).upper }.getOrNull()?.let {
            return it.toFloat()
        }
        return supportedFrameRates.upper.toFloat()
    }

    /**
     * What this device *measured* this encoder doing at [width] x [height], or null if it has no
     * measurement to interpolate from.
     *
     * `getAchievableFrameRatesFor` reads the `measured-frame-rate-*` entries of the platform's media
     * codec profile and scales them by block count to sizes that were never measured directly, which
     * is what turns "AV1 manages 40 fps at 1080p" into the ~10 fps it gets at four times the pixels.
     *
     * A throw is the same answer as a null - "no measurement", not "refused" - because a size that
     * genuinely cannot be encoded is still caught by the tests that follow.
     */
    private fun MediaCodecInfo.VideoCapabilities.achievableFrameRate(
        width: Int,
        height: Int,
    ): Double? = runCatching { getAchievableFrameRatesFor(width, height)?.upper }.getOrNull()

    private fun Int.alignedDown(alignment: Int): Int =
        if (alignment <= 1) this / 2 * 2 else this / alignment * alignment

    private const val CLAMP_STEP = 0.9
    private const val MAX_CLAMP_STEPS = 12

    private fun MediaCodecInfo.videoCapabilities(
        codec: VideoCodec,
    ): MediaCodecInfo.VideoCapabilities? = runCatching {
        getCapabilitiesForType(codec.mimeType).videoCapabilities
    }.getOrNull()

    /**
     * The hardware surface encoder for [codec], or null.
     *
     * **Filtered explicitly and then ranked, rather than taking the first match.** `REGULAR_CODECS`
     * so the list matches what an ordinary app may instantiate; `isHardwareAccelerated` and
     * `!isSoftwareOnly` because a software encoder's advertised envelope is not a promise it can keep
     * at frame rate; and the largest advertised frame wins among what is left, so nothing here
     * depends on the order the platform happens to list its codecs in.
     */
    private fun hardwareSurfaceEncoder(codec: VideoCodec): MediaCodecInfo? {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        return codecs.filter { info ->
            info.isEncoder &&
                info.isHardwareAccelerated &&
                !info.isSoftwareOnly &&
                info.supportedTypes.any { it.equals(codec.mimeType, ignoreCase = true) } &&
                runCatching {
                    val caps = info.getCapabilitiesForType(codec.mimeType)
                    caps.videoCapabilities != null &&
                        caps.colorFormats.contains(
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                        )
                }.getOrDefault(false)
        }.maxByOrNull { info ->
            val video = info.videoCapabilities(codec)
            if (video == null) {
                0L
            } else {
                video.supportedWidths.upper.toLong() * video.supportedHeights.upper
            }
        }
    }
}
