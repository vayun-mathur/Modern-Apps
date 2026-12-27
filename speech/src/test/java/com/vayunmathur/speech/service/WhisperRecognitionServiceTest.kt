package com.vayunmathur.speech.service

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.speech.intents.RecognitionIntentContract
import com.vayunmathur.speech.platform.WhisperEngine
import com.vayunmathur.speech.testing.FakeAudioRecordShadow
import com.vayunmathur.speech.testing.ThrowingDetachFdShadow
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

class WhisperHarness : WhisperRecognitionService() {
    fun start(intent: Intent, cb: RecordingRecognitionCallback) = onStartListening(intent, cb.callback)
    fun stop(cb: RecordingRecognitionCallback) = onStopListening(cb.callback)
    fun cancel(cb: RecordingRecognitionCallback) = onCancel(cb.callback)
    override fun createEngine(): WhisperEngine =
        engineFactory?.invoke(applicationContext) ?: super.createEngine()
    companion object { var engineFactory: ((Context) -> WhisperEngine)? = null }
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ThrowingDetachFdShadow::class])
class WhisperRecognitionServiceTest {

    @Test
    fun startListeningErrorsWhenModelUnavailable() {
        val service = Robolectric.buildService(WhisperHarness::class.java).create().get()
        val cb = RecordingRecognitionCallback(service)
        service.start(Intent(), cb)
        assertEquals(listOf(SpeechRecognizer.ERROR_SERVER), cb.errors.toList())
        assertEquals(0, cb.readyCalls)
    }

    @Test
    fun stopCancelAndDestroyWithoutSessionAreSafe() {
        val controller = Robolectric.buildService(WhisperHarness::class.java).create()
        val service = controller.get()
        val cb = RecordingRecognitionCallback(service)
        service.stop(cb)
        service.cancel(cb)
        controller.destroy()
        assertTrue(cb.errors.isEmpty())
        assertTrue(cb.resultsTexts.isEmpty())
    }
}

/** Sessions driven by a scripted microphone and a fake Whisper engine. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ThrowingDetachFdShadow::class, FakeAudioRecordShadow::class])
class WhisperRecognitionSessionTest {

    class FakeWhisperEngine(context: Context) : WhisperEngine(context) {
        var modelPresent = true
        var transcript: String? = " hello world "
        var chunkTranscripts: ArrayDeque<String?> = ArrayDeque()
        val languages = mutableListOf<String?>()
        val receivedSampleCounts = mutableListOf<Int>()
        var transcribeCalls = 0
        var closed = false
        override fun isModelPresent(): Boolean = modelPresent
        override fun preload(): Boolean = modelPresent
        override fun transcribe(pcm16k: ShortArray, language: String?): String? {
            transcribeCalls++
            languages += language
            receivedSampleCounts += pcm16k.size
            return if (chunkTranscripts.isNotEmpty()) chunkTranscripts.removeFirst() else transcript
        }
        override fun close() { closed = true }
    }

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun grantMic() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    private fun fakeService(configure: FakeWhisperEngine.() -> Unit = {}): Pair<WhisperHarness, FakeWhisperEngine> {
        val created = java.util.concurrent.CountDownLatch(1)
        var fake: FakeWhisperEngine? = null
        WhisperHarness.engineFactory = { ctx ->
            FakeWhisperEngine(ctx).apply(configure).also { fake = it; created.countDown() }
        }
        try {
            val harness = Robolectric.buildService(WhisperHarness::class.java).create().get()
            // onCreate warms the engine on a thread; wait for the factory to run.
            assertTrue(created.await(10, TimeUnit.SECONDS), "fake engine was never created")
            return harness to fake!!
        } finally {
            WhisperHarness.engineFactory = null
        }
    }

    private fun intentWithLang(lang: String?): Intent = Intent().apply {
        if (lang != null) putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
    }

    @Test
    fun missingMicPermissionErrorsWithInsufficientPermissions() {
        val (service, _) = fakeService()
        FakeAudioRecordShadow.reset(listOf(10000))
        val cb = RecordingRecognitionCallback(service)
        service.start(intentWithLang("en-US"), cb)
        assertTrue(cb.awaitTerminal())
        assertEquals(listOf(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS), cb.errors.toList())
        assertEquals(0, cb.readyCalls)
    }

    @Test
    fun speechThenSilenceDeliversPartialAndFinalResult() {
        grantMic()
        val (service, fake) = fakeService()
        FakeAudioRecordShadow.reset(listOf(10000, 10000, 10000) + List(15) { 0 })
        val cb = RecordingRecognitionCallback(service)
        service.start(intentWithLang("en-US"), cb)
        assertTrue(cb.awaitTerminal(), "no terminal callback; errors=${cb.errors} results=${cb.resultsTexts}")
        assertEquals(listOf("hello world"), cb.resultsTexts.toList())
        assertTrue(cb.partialTexts.contains("hello world"), "partials=${cb.partialTexts}")
        assertEquals(1, cb.readyCalls)
        assertEquals(1, cb.beginningCalls)
        assertEquals(1, cb.endOfSpeechCalls)
        assertTrue(cb.errors.isEmpty(), "errors=${cb.errors}")
        assertTrue(fake.languages.isNotEmpty() && fake.languages.all { it == "en" }, "langs=${fake.languages}")
        assertTrue(cb.rmsValues.isNotEmpty())
        assertEquals(10f, cb.rmsValues.max())
        assertEquals(0f, cb.rmsValues.min())
    }

    @Test
    fun noSpeechTimesOutWithNoMatch() {
        grantMic()
        val (service, _) = fakeService()
        FakeAudioRecordShadow.reset(emptyList())
        val cb = RecordingRecognitionCallback(service)
        service.start(intentWithLang(null), cb)
        assertTrue(cb.awaitTerminal())
        assertEquals(listOf(SpeechRecognizer.ERROR_NO_MATCH), cb.errors.toList())
        assertTrue(cb.resultsTexts.isEmpty())
        assertEquals(0, cb.beginningCalls)
        assertTrue(FakeAudioRecordShadow.reads >= 80, "reads=${FakeAudioRecordShadow.reads}")
    }

    @Test
    fun blankTranscriptAfterSpeechIsNoMatch() {
        grantMic()
        val (service, _) = fakeService { transcript = "   " }
        FakeAudioRecordShadow.reset(listOf(10000, 10000) + List(15) { 0 })
        val cb = RecordingRecognitionCallback(service)
        service.start(intentWithLang("fr-FR"), cb)
        assertTrue(cb.awaitTerminal())
        assertEquals(listOf(SpeechRecognizer.ERROR_NO_MATCH), cb.errors.toList())
        assertTrue(cb.resultsTexts.isEmpty())
        assertTrue(cb.partialTexts.isEmpty())
    }

    @Test
    fun nullTranscriptAfterSpeechIsNoMatch() {
        grantMic()
        val (service, _) = fakeService { transcript = null }
        FakeAudioRecordShadow.reset(listOf(10000) + List(15) { 0 })
        val cb = RecordingRecognitionCallback(service)
        service.start(intentWithLang(""), cb)
        assertTrue(cb.awaitTerminal())
        assertEquals(listOf(SpeechRecognizer.ERROR_NO_MATCH), cb.errors.toList())
    }

    @Test
    fun secondStartWhileBusyIsRejected() {
        grantMic()
        val (service, _) = fakeService()
        FakeAudioRecordShadow.reset(listOf(10000, FakeAudioRecordShadow.BLOCK))
        val first = RecordingRecognitionCallback(service)
        service.start(intentWithLang("en"), first)
        assertTrue(FakeAudioRecordShadow.blockEntered!!.await(10, TimeUnit.SECONDS))
        val second = RecordingRecognitionCallback(service)
        service.start(intentWithLang("de"), second)
        assertEquals(listOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY), second.errors.toList())
        service.cancel(first)
        FakeAudioRecordShadow.releaseBlock()
    }

    @Test
    fun userStopEndsSessionWithFinalResult() {
        grantMic()
        val (service, _) = fakeService()
        FakeAudioRecordShadow.reset(listOf(10000, 10000, FakeAudioRecordShadow.BLOCK))
        val cb = RecordingRecognitionCallback(service)
        service.start(intentWithLang("de-DE"), cb)
        assertTrue(FakeAudioRecordShadow.blockEntered!!.await(10, TimeUnit.SECONDS))
        service.stop(cb)
        FakeAudioRecordShadow.releaseBlock()
        assertTrue(cb.awaitTerminal(), "errors=${cb.errors} results=${cb.resultsTexts}")
        assertEquals(listOf("hello world"), cb.resultsTexts.toList())
        // German BCP-47 reduces to Whisper's ISO code.
        assertTrue(cb.errors.isEmpty())
    }

    @Test
    fun cancelClearsSessionSoNextStartWorks() {
        grantMic()
        val (service, _) = fakeService()
        FakeAudioRecordShadow.reset(listOf(10000, FakeAudioRecordShadow.BLOCK))
        val first = RecordingRecognitionCallback(service)
        service.start(intentWithLang("en"), first)
        assertTrue(FakeAudioRecordShadow.blockEntered!!.await(10, TimeUnit.SECONDS))
        service.cancel(first)
        FakeAudioRecordShadow.releaseBlock()
        assertTrue(first.errors.isEmpty())
        assertTrue(first.resultsTexts.isEmpty())

        FakeAudioRecordShadow.reset(emptyList())
        val second = RecordingRecognitionCallback(service)
        service.start(intentWithLang(null), second)
        assertTrue(second.awaitTerminal())
        assertEquals(listOf(SpeechRecognizer.ERROR_NO_MATCH), second.errors.toList())
    }

    @Test
    fun longSpeechHitsDurationCapAndTranscribes() {
        grantMic()
        val (service, _) = fakeService()
        // 29 s cap: 290 chunks of 100 ms of continuous speech.
        FakeAudioRecordShadow.reset(List(400) { 10000 })
        val cb = RecordingRecognitionCallback(service)
        service.start(intentWithLang("ja"), cb)
        assertTrue(cb.awaitTerminal())
        assertEquals(listOf("hello world"), cb.resultsTexts.toList())
    }

    @Test
    fun persistentReadErrorsReportAudioErrorInsteadOfSpinning() {
        grantMic()
        val (service, _) = fakeService()
        // A dead microphone: every read fails. Failed reads advance no audio
        // clock, so without an error bound the loop would never terminate.
        FakeAudioRecordShadow.reset(List(200) { AudioRecord.ERROR_INVALID_OPERATION })
        val cb = RecordingRecognitionCallback(service)
        service.start(intentWithLang("en"), cb)
        assertTrue(cb.awaitTerminal(), "no terminal callback; errors=${cb.errors}")
        assertEquals(listOf(SpeechRecognizer.ERROR_AUDIO), cb.errors.toList())
        assertTrue(cb.resultsTexts.isEmpty())
    }

    @Test
    fun transientReadErrorsDoNotAbortTheSession() {
        grantMic()
        val (service, _) = fakeService()
        FakeAudioRecordShadow.reset(
            listOf(AudioRecord.ERROR_INVALID_OPERATION, AudioRecord.ERROR_INVALID_OPERATION) +
                listOf(10000, 10000, 10000) + List(15) { 0 },
        )
        val cb = RecordingRecognitionCallback(service)
        service.start(intentWithLang("en"), cb)
        assertTrue(cb.awaitTerminal(), "no terminal callback; errors=${cb.errors} results=${cb.resultsTexts}")
        assertEquals(listOf("hello world"), cb.resultsTexts.toList())
        assertTrue(cb.errors.isEmpty(), "errors=${cb.errors}")
    }

    private fun writePcmFile(samples: ShortArray): File {
        val file = File.createTempFile("whisper-audio-source-", ".pcm")
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buf.putShort(s)
        file.writeBytes(buf.array())
        return file
    }

    @Test
    fun audioSourceTranscribesPcmWithoutMicPermission() {
        // Deliberately do NOT grant RECORD_AUDIO: EXTRA_AUDIO_SOURCE must not open the mic.
        val (service, fake) = fakeService { transcript = "file transcript" }
        FakeAudioRecordShadow.reset(emptyList())
        val pcmFile = writePcmFile(ShortArray(16_000) { 2_000 })
        try {
            val pfd = ParcelFileDescriptor.open(pcmFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val intent =
                Intent().apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE, pfd)
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(
                        RecognitionIntentContract.EXTRA_AUDIO_SOURCE_ENCODING,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )
                }
            val cb = RecordingRecognitionCallback(service)
            service.start(intent, cb)
            assertTrue(cb.awaitTerminal(), "no terminal callback; errors=${cb.errors}")
            assertEquals(listOf("file transcript"), cb.resultsTexts.toList())
            assertTrue(cb.errors.isEmpty(), "errors=${cb.errors}")
            assertEquals(1, cb.readyCalls)
            assertEquals(1, cb.beginningCalls)
            assertEquals(1, cb.endOfSpeechCalls)
            assertEquals(0, FakeAudioRecordShadow.reads, "EXTRA_AUDIO_SOURCE must never read AudioRecord")
            assertEquals(listOf(16_000), fake.receivedSampleCounts)
            assertEquals(listOf<String?>("en"), fake.languages)
        } finally {
            pcmFile.delete()
        }
    }

    @Test
    fun audioSourceSegmentedSessionSplitsLongAudioIntoChunks() {
        val (service, fake) =
            fakeService {
                chunkTranscripts.addLast("first part")
                chunkTranscripts.addLast("second part")
            }
        // 35 seconds of audio at 16 kHz -> must split into two chunks <= 29 s each.
        val samples = ShortArray(16_000 * 35) { 3_000 }
        // Quiet pause around 24 s so the splitter cuts cleanly there.
        for (i in (16_000 * 24) until (16_000 * 24 + 3_200)) {
            samples[i] = 0
        }
        val pcmFile = writePcmFile(samples)
        try {
            val pfd = ParcelFileDescriptor.open(pcmFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val intent =
                Intent().apply {
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE, pfd)
                    putExtra(
                        RecognitionIntentContract.EXTRA_SEGMENTED_SESSION,
                        RecognitionIntentContract.EXTRA_AUDIO_SOURCE,
                    )
                }
            val cb = RecordingRecognitionCallback(service)
            service.start(intent, cb)
            assertTrue(cb.awaitTerminal(), "no terminal callback; errors=${cb.errors}")
            assertTrue(cb.errors.isEmpty(), "errors=${cb.errors}")
            assertEquals(2, fake.transcribeCalls)
            assertTrue(fake.receivedSampleCounts.all { it <= 16_000 * 29 })
            assertEquals(listOf("first part", "second part"), cb.segmentTexts.toList())
            assertEquals(1, cb.endOfSegmentedSessionCalls)
        } finally {
            pcmFile.delete()
        }
    }

    @Test
    fun audioSourceNonSegmentedJoinsLongAudioAndEmitsPartials() {
        val (service, fake) =
            fakeService {
                chunkTranscripts.addLast("part one")
                chunkTranscripts.addLast("part two")
            }
        val pcmFile = writePcmFile(ShortArray(16_000 * 35) { 2_500 })
        try {
            val pfd = ParcelFileDescriptor.open(pcmFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val intent =
                Intent().apply {
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE, pfd)
                }
            val cb = RecordingRecognitionCallback(service)
            service.start(intent, cb)
            assertTrue(cb.awaitTerminal(), "no terminal callback; errors=${cb.errors}")
            assertTrue(cb.errors.isEmpty(), "errors=${cb.errors}")
            assertEquals(2, fake.transcribeCalls)
            assertEquals(listOf("part one part two"), cb.resultsTexts.toList())
            assertTrue(cb.partialTexts.contains("part one"), "partials=${cb.partialTexts}")
        } finally {
            pcmFile.delete()
        }
    }

    @Test
    fun audioSourcePureSilenceReturnsNoMatchWithoutCallingEngine() {
        val (service, fake) = fakeService()
        val pcmFile = writePcmFile(ShortArray(16_000 * 2) { 0 })
        try {
            val pfd = ParcelFileDescriptor.open(pcmFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val intent = Intent().putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE, pfd)
            val cb = RecordingRecognitionCallback(service)
            service.start(intent, cb)
            assertTrue(cb.awaitTerminal(), "no terminal callback; errors=${cb.errors}")
            assertEquals(listOf(SpeechRecognizer.ERROR_NO_MATCH), cb.errors.toList())
            assertEquals(0, fake.transcribeCalls)
        } finally {
            pcmFile.delete()
        }
    }

    @Test
    fun audioSourceInvalidExtrasReportAudioError() {
        val (service, _) = fakeService()
        val pcmFile = writePcmFile(ShortArray(160) { 1_000 })
        try {
            val pfd = ParcelFileDescriptor.open(pcmFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val intent =
                Intent().apply {
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE, pfd)
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 99)
                }
            val cb = RecordingRecognitionCallback(service)
            service.start(intent, cb)
            assertTrue(cb.awaitTerminal())
            assertEquals(listOf(SpeechRecognizer.ERROR_AUDIO), cb.errors.toList())
        } finally {
            pcmFile.delete()
        }
    }
}
