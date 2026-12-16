package com.vayunmathur.rewind.platform

import com.vayunmathur.library.ml.SpeakerEmbedderHandle
import com.vayunmathur.library.ml.StreamingAsrHandle
import com.vayunmathur.library.ml.TokenTable
import com.vayunmathur.library.ml.VadHandle
import com.vayunmathur.rewind.domain.EnergyVad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RewindEngineTest {
    private class StubEngine : TranscriptionEngine {
        override fun start(
            onUtterance: (Long, String, FloatArray?) -> Unit,
            onError: (String) -> Unit,
            onPartial: (String) -> Unit,
        ) {}

        override fun stop() {}
    }

    @Test
    fun selectsNativeEngineWhenOnlyAsrIsAvailable() {
        val asr = StreamingAsrHandle.create()
        val vad = VadHandle.create()
        val speaker = SpeakerEmbedderHandle.create()
        val native = StubEngine()
        val fallback = StubEngine()
        var capturedVad: VadHandle? = vad
        var capturedSpeaker: SpeakerEmbedderHandle? = speaker

        val chosen =
            RewindEngine.select(
                asr = asr,
                vad = vad,
                speaker = speaker,
                asrAvailable = true,
                vadAvailable = false,
                speakerAvailable = false,
                nativeFactory = { _, v, s ->
                    capturedVad = v
                    capturedSpeaker = s
                    native
                },
                fallbackFactory = { fallback },
            )

        assertSame(native, chosen)
        assertNull(capturedVad)
        assertNull(capturedSpeaker)
        asr.close()
    }

    @Test
    fun fallsBackWhenAsrIsUnavailable() {
        val asr = StreamingAsrHandle.create()
        val vad = VadHandle.create()
        val speaker = SpeakerEmbedderHandle.create()
        val fallback = StubEngine()

        val chosen =
            RewindEngine.select(
                asr = asr,
                vad = vad,
                speaker = speaker,
                asrAvailable = false,
                vadAvailable = false,
                speakerAvailable = false,
                nativeFactory = { _, _, _ -> error("must not build native without ASR") },
                fallbackFactory = { fallback },
            )

        assertSame(fallback, chosen)
    }

    @Test
    fun frameGateFlushesPreRollStreamsSpeechAndEndsOnPause() {
        val gate = StreamingFrameGate(pauseMs = 500L, preRollFrames = 2)
        val fed = mutableListOf<Float>()
        val starts = mutableListOf<Long>()
        var ends = 0

        // Silence populates pre-roll without feeding ASR.
        gate.accept(floatArrayOf(0.1f), false, 32L, 1_000L, starts::add, { fed += it[0] }, { ends++ })
        gate.accept(floatArrayOf(0.2f), false, 32L, 1_032L, starts::add, { fed += it[0] }, { ends++ })
        gate.accept(floatArrayOf(0.3f), false, 32L, 1_064L, starts::add, { fed += it[0] }, { ends++ })
        assertTrue(fed.isEmpty())
        assertFalse(gate.inSpeech)

        // Speech onset flushes the 2 most recent pre-roll frames plus the speech frame.
        gate.accept(floatArrayOf(0.9f), true, 32L, 1_096L, starts::add, { fed += it[0] }, { ends++ })
        assertEquals(listOf(1_096L), starts)
        assertEquals(listOf(0.2f, 0.3f, 0.9f), fed)
        assertTrue(gate.inSpeech)

        // Hangover silence feeds ASR until pauseMs elapses, then ends utterance.
        gate.accept(floatArrayOf(0.0f), false, 300L, 1_396L, starts::add, { fed += it[0] }, { ends++ })
        assertEquals(0, ends)
        assertTrue(gate.inSpeech)
        gate.accept(floatArrayOf(0.0f), false, 200L, 1_596L, starts::add, { fed += it[0] }, { ends++ })
        assertEquals(1, ends)
        assertFalse(gate.inSpeech)
        assertEquals(5, fed.size)
    }

    @Test
    fun vendoredTokensAssetParsesAndDecodesSentencePiece() {
        val tokensFile = File("src/main/assets/rewind-models/tokens.txt")
        assertTrue("vendored tokens.txt missing at ${tokensFile.absolutePath}", tokensFile.isFile)
        val table = TokenTable.parse(tokensFile.readText())
        assertNotNull(table)
        assertEquals(502, table!!.size)
        val wantIds =
            "266,54,36,31,385,38,20,58,4,224,58,150,129,17,21,3,148,417,176,22," +
                "26,7,153,4,35,371,124,12,34,371,23,83,9,4,51,89,228,25,131,3"
        assertEquals(
            "AFTER EARLY NIGHTFALL THE YELLOW LAMPS WOULD LIGHT UP HERE AND THERE " +
                "THE SQUALID QUARTER OF THE BRAFFLELS",
            table.decodeIds(wantIds.split(',').map(String::toInt).toIntArray()),
        )
    }

    @Test
    fun selectsNativeEngineWithVadWhenAsrAndVadAreAvailable() {
        val asr = StreamingAsrHandle.create()
        val vad = VadHandle.create()
        val speaker = SpeakerEmbedderHandle.create()
        val native = StubEngine()
        var capturedVad: VadHandle? = null

        val chosen =
            RewindEngine.select(
                asr = asr,
                vad = vad,
                speaker = speaker,
                asrAvailable = true,
                vadAvailable = true,
                speakerAvailable = false,
                nativeFactory = { _, v, _ ->
                    capturedVad = v
                    native
                },
                fallbackFactory = { error("must not fall back when ASR is available") },
            )

        assertSame(native, chosen)
        assertSame(vad, capturedVad)
        asr.close()
        vad.close()
    }

    @Test
    fun frameClassifierPrefersNativeVadOverEnergyVad() {
        val energy = EnergyVad(threshold = 0.02)
        val loud = FloatArray(VadHandle.WINDOW_SAMPLES) { 0.5f }
        val quiet = FloatArray(VadHandle.WINDOW_SAMPLES) { 0.0f }

        // Native VAD wins over EnergyVad in both directions when available.
        assertFalse(NativeStreamingEngine.classifyFrame(loud, nativeSpeech = false, energyVad = energy))
        assertTrue(NativeStreamingEngine.classifyFrame(quiet, nativeSpeech = true, energyVad = energy))

        // Falls back to EnergyVad when native VAD is absent or unavailable.
        assertTrue(NativeStreamingEngine.classifyFrame(loud, vad = null, energyVad = energy))
        assertFalse(NativeStreamingEngine.classifyFrame(quiet, vad = VadHandle.create(), energyVad = energy))
        assertTrue(NativeStreamingEngine.classifyFrame(loud, vad = VadHandle.create(), energyVad = energy))
    }

    @Test
    fun vendoredSileroVadAssetHasValidMamlHeader() {
        val vadFile = File("src/main/assets/rewind-models/${VadHandle.GRAPH}")
        assertTrue("vendored silero_vad_v5.maml missing at ${vadFile.absolutePath}", vadFile.isFile)
        val bytes = vadFile.readBytes()
        assertTrue("silero_vad_v5.maml unexpectedly small: ${bytes.size}", bytes.size > 600_000)
        assertEquals("MAML", String(bytes, 0, 4, Charsets.US_ASCII))
        val hdr = ByteBuffer.wrap(bytes, 0, 64).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, hdr.getInt(4))
        assertEquals(32, hdr.getInt(8))
        assertEquals(15, hdr.getInt(12))
    }

    @Test
    fun selectsNativeEngineWithSpeakerEmbedderWhenAvailable() {
        val asr = StreamingAsrHandle.create()
        val vad = VadHandle.create()
        val speaker = SpeakerEmbedderHandle.create()
        val native = StubEngine()
        var capturedSpeaker: SpeakerEmbedderHandle? = null

        val chosen =
            RewindEngine.select(
                asr = asr,
                vad = vad,
                speaker = speaker,
                asrAvailable = true,
                vadAvailable = true,
                speakerAvailable = true,
                nativeFactory = { _, _, s ->
                    capturedSpeaker = s
                    native
                },
                fallbackFactory = { error("must not fall back when ASR is available") },
            )

        assertSame(native, chosen)
        assertSame(speaker, capturedSpeaker)
        asr.close()
        vad.close()
        speaker.close()
    }

    @Test
    fun speechAudioBufferCapsAtMaxSamplesAndClearsOnSnapshot() {
        val buffer = SpeechAudioBuffer(maxSamples = 5)
        buffer.append(floatArrayOf(1f, 2f, 3f))
        buffer.append(floatArrayOf(4f, 5f, 6f, 7f))
        assertEquals(5, buffer.length)
        val snap = buffer.snapshotAndClear()
        assertEquals(listOf(1f, 2f, 3f, 4f, 5f), snap.toList())
        assertEquals(0, buffer.length)
    }

    @Test
    fun frameGateForwardsPreRollAndSpeechButExcludesHangoverFromSpeakerBuffer() {
        val gate = StreamingFrameGate(pauseMs = 500L, preRollFrames = 1)
        val speechFed = mutableListOf<Float>()
        gate.accept(floatArrayOf(0.2f), false, 32L, 1_000L, {}, {}, {}, { speechFed += it[0] })
        gate.accept(floatArrayOf(0.9f), true, 32L, 1_032L, {}, {}, {}, { speechFed += it[0] })
        gate.accept(floatArrayOf(0.0f), false, 500L, 1_532L, {}, {}, {}, { speechFed += it[0] })
        assertEquals(listOf(0.2f, 0.9f), speechFed)
    }

    @Test
    fun vendoredEres2NetAssetHasValidMamlHeader() {
        val modelFile = File("src/main/assets/rewind-models/${SpeakerEmbedderHandle.GRAPH}")
        assertTrue("vendored eres2net.maml missing at ${modelFile.absolutePath}", modelFile.isFile)
        val bytes = modelFile.readBytes()
        assertTrue("eres2net.maml unexpectedly small: ${bytes.size}", bytes.size > 13_000_000)
        assertEquals("MAML", String(bytes, 0, 4, Charsets.US_ASCII))
        val hdr = ByteBuffer.wrap(bytes, 0, 64).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, hdr.getInt(4))
        assertEquals(31, hdr.getInt(8))
        assertEquals(195, hdr.getInt(12))
    }
}
