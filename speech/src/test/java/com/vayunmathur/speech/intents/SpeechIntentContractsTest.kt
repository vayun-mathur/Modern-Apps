package com.vayunmathur.speech.intents

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.speech.domain.SupertonicVoices
import com.vayunmathur.speech.platform.SupertonicEngine
import com.vayunmathur.speech.service.CheckVoiceDataActivity
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class SpeechIntentContractsTest {
    @Test
    fun recognitionContractNormalizesValidLanguageTags() {
        assertEquals("en", RecognitionIntentContract.normalizeLanguage("en-US"))
        assertEquals("pt", RecognitionIntentContract.normalizeLanguage("pt_BR"))
        assertEquals("fr", RecognitionIntentContract.normalizeLanguage("  FR-fr  "))
        assertEquals("deu", RecognitionIntentContract.normalizeLanguage("deu-DEU"))
    }

    @Test
    fun recognitionContractRejectsMalformedOversizedAndAutoTags() {
        assertNull(RecognitionIntentContract.normalizeLanguage(null))
        assertNull(RecognitionIntentContract.normalizeLanguage("   "))
        assertNull(RecognitionIntentContract.normalizeLanguage("auto"))
        assertNull(RecognitionIntentContract.normalizeLanguage("a"))
        assertNull(RecognitionIntentContract.normalizeLanguage("abcd"))
        assertNull(RecognitionIntentContract.normalizeLanguage("en;drop"))
        assertNull(RecognitionIntentContract.normalizeLanguage("12-US"))
        assertNull(RecognitionIntentContract.normalizeLanguage("en-" + "a".repeat(40)))
    }

    @Test
    fun recognitionContractParsesIntentSafely() {
        val intent = Intent().putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja_JP")
        val parsed = RecognitionIntentContract.parse(intent)
        assertEquals("ja", parsed.language)
        assertNull(parsed.audioSource)
        assertFalse(parsed.invalidAudioSource)
        assertFalse(parsed.segmentedSession)
        assertNull(RecognitionIntentContract.parse(null).language)
        assertNull(RecognitionIntentContract.parse(Intent()).language)
    }

    @Test
    fun recognitionContractParsesAndValidatesAudioSourceExtras() {
        val temp = java.io.File.createTempFile("contract-audio-", ".pcm")
        temp.writeBytes(byteArrayOf(0, 0, 1, 0))
        try {
            val pfd = android.os.ParcelFileDescriptor.open(temp, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            val intent =
                Intent().apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE, pfd)
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 44_100)
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 2)
                    putExtra(
                        RecognitionIntentContract.EXTRA_AUDIO_SOURCE_ENCODING,
                        android.media.AudioFormat.ENCODING_PCM_16BIT,
                    )
                    putExtra(
                        RecognitionIntentContract.EXTRA_SEGMENTED_SESSION,
                        RecognitionIntentContract.EXTRA_AUDIO_SOURCE,
                    )
                }
            val parsed = RecognitionIntentContract.parse(intent)
            assertEquals("en", parsed.language)
            assertFalse(parsed.invalidAudioSource)
            assertTrue(parsed.segmentedSession)
            val audio = parsed.audioSource!!
            assertEquals(44_100, audio.sampleRate)
            assertEquals(2, audio.channelCount)
            assertEquals(android.media.AudioFormat.ENCODING_PCM_16BIT, audio.encoding)
            audio.descriptor.close()

            // Unsupported sample rate marks audio source invalid and closes descriptor.
            val badPfd = android.os.ParcelFileDescriptor.open(temp, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            val badIntent =
                Intent().apply {
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE, badPfd)
                    putExtra(RecognitionIntentContract.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 123)
                }
            val invalid = RecognitionIntentContract.parse(badIntent)
            assertTrue(invalid.invalidAudioSource)
            assertNull(invalid.audioSource)
        } finally {
            temp.delete()
        }
    }

    @Test
    fun ttsContractEnforcesTextAndLocaleLengthBounds() {
        val okText = "a".repeat(TtsIntentContract.MAX_TEXT_LENGTH)
        val okResult =
            TtsIntentContract.parse(
                request = SynthesisRequest(okText, Bundle()),
                fallbackLanguage = SupertonicVoices.DEFAULT,
                fallbackVoice = SupertonicVoices.DEFAULT_VOICE,
            )
        assertIs<TtsSynthesisInput.Valid>(okResult)
        assertEquals(okText, okResult.text)

        val tooLongText = "a".repeat(TtsIntentContract.MAX_TEXT_LENGTH + 1)
        val rejected =
            TtsIntentContract.parse(
                request = SynthesisRequest(tooLongText, Bundle()),
                fallbackLanguage = SupertonicVoices.DEFAULT,
                fallbackVoice = SupertonicVoices.DEFAULT_VOICE,
            )
        assertIs<TtsSynthesisInput.Invalid>(rejected)

        val oversizedVoice = "en-US-x-" + "F".repeat(TtsIntentContract.MAX_LOCALE_FIELD_LENGTH)
        assertFalse(TtsIntentContract.isValidVoiceName(oversizedVoice))
    }

    @Test
    fun checkVoiceDataContractValidatesActionAndBuildsResult() {
        assertTrue(CheckVoiceDataIntentContract.isAccepted(null))
        assertTrue(CheckVoiceDataIntentContract.isAccepted(Intent()))
        assertTrue(
            CheckVoiceDataIntentContract.isAccepted(
                Intent(TextToSpeech.Engine.ACTION_CHECK_TTS_DATA),
            ),
        )
        assertFalse(CheckVoiceDataIntentContract.isAccepted(Intent("com.example.UNRELATED")))

        val (passCode, passIntent) = CheckVoiceDataIntentContract.buildResult(true)
        assertEquals(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, passCode)
        assertEquals(
            31,
            passIntent.getStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES)?.size,
        )
        assertEquals(
            0,
            passIntent.getStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES)?.size,
        )

        val (failCode, failIntent) = CheckVoiceDataIntentContract.buildResult(false)
        assertEquals(TextToSpeech.Engine.CHECK_VOICE_DATA_FAIL, failCode)
        assertEquals(
            0,
            failIntent.getStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES)?.size,
        )
        assertEquals(
            31,
            failIntent.getStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES)?.size,
        )
    }

    @Test
    fun checkVoiceDataActivityRejectsUnexpectedAction() {
        val controller =
            Robolectric
                .buildActivity(CheckVoiceDataActivity::class.java, Intent("com.example.BOGUS"))
                .setup()
        val activity = controller.get()
        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
    }

    @Test
    fun supertonicEngineSplitsOversizedPunctuationFreeSentence() {
        val engine = SupertonicEngine(ApplicationProvider.getApplicationContext())
        val longRun = (1..120).joinToString(" ") { "word$it" }
        val chunks = engine.sentences(longRun, "en")
        assertTrue(chunks.size >= 2, "expected multiple bounded chunks, got ${chunks.size}")
        assertTrue(chunks.all { it.length <= 400 }, "every chunk must be <= 400 chars")
        assertEquals(longRun, chunks.joinToString(" "))

        val solidToken = "a".repeat(850)
        val hardChunks = engine.sentences(solidToken, "en")
        assertEquals(listOf(400, 400, 50), hardChunks.map { it.length })
        engine.close()
    }
}
