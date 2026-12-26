package com.vayunmathur.speech.service

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import com.vayunmathur.library.log.Log
import com.vayunmathur.speech.domain.SupertonicLanguage
import com.vayunmathur.speech.domain.SupertonicVoices
import com.vayunmathur.speech.intents.TtsIntentContract
import com.vayunmathur.speech.intents.TtsSynthesisInput
import com.vayunmathur.speech.platform.SupertonicBundle
import com.vayunmathur.speech.platform.SupertonicEngine
import java.util.Locale
import kotlin.math.roundToInt

/**
 * System text-to-speech engine backed by offline **Supertonic 3** running on the Vulkan compute
 * runtime in `:library:ml`. Once selected as the device's TTS engine, any app that uses
 * [android.speech.tts.TextToSpeech] — Translate's read-aloud, TalkBack, ebook readers — synthesises
 * fully on-device.
 *
 * One bundle in the APK serves all 31 languages, so availability has one answer for the whole
 * install — [SupertonicBundle.isPresent]. Output is fixed at 44,100 Hz mono PCM16, chunked against
 * [SynthesisCallback.maxBufferSize]. Speech rate is ignored by the model.
 */
open class SupertonicTtsService : TextToSpeechService() {
    private val engineLazy = lazy { createEngine() }
    private val engine: SupertonicEngine
        get() = engineLazy.value

    /** Factory so tests can substitute a fake engine; production uses the real one. */
    protected open fun createEngine(): SupertonicEngine = SupertonicEngine(applicationContext)

    @Volatile
    private var stopped = false

    @Volatile
    private var destroyed = false

    @Volatile
    private var language: SupertonicLanguage = SupertonicVoices.DEFAULT

    @Volatile
    private var voice: String = SupertonicVoices.DEFAULT_VOICE

    override fun onCreate() {
        super.onCreate()
        // Warm weights into GPU memory off the main thread and reclaim any orphaned Piper tree.
        Thread(
            {
                if (destroyed) return@Thread
                @Suppress("TooGenericExceptionCaught")
                try {
                    SupertonicBundle.deleteOrphanedPiperVoices(applicationContext)
                    if (!destroyed) {
                        engine.preload()
                        if (destroyed) engine.close()
                    }
                } catch (e: Exception) {
                    Log.error(TAG, "Supertonic preload thread failed", e)
                }
            },
            "supertonic-preload",
        ).start()
    }

    override fun onDestroy() {
        destroyed = true
        stopped = true
        if (engineLazy.isInitialized()) {
            val engineToClose = engine
            engineToClose.markClosed()
            // Never block the main thread on an in-flight preload or synthesis holding engine lock.
            Thread(
                {
                    @Suppress("TooGenericExceptionCaught")
                    try {
                        engineToClose.close()
                    } catch (e: Exception) {
                        Log.error(TAG, "Supertonic close thread failed", e)
                    }
                },
                "supertonic-close",
            ).start()
        }
        super.onDestroy()
    }

    /** Whether this install can speak at all. Constant for the life of the process. */
    private fun usable(): Boolean = SupertonicBundle.isPresent(applicationContext)

    override fun onIsLanguageAvailable(
        lang: String?,
        country: String?,
        variant: String?,
    ): Int {
        if (!usable()) return TextToSpeech.LANG_NOT_SUPPORTED
        val maxLen = TtsIntentContract.MAX_LOCALE_FIELD_LENGTH
        val tooLong =
            (lang != null && lang.length > maxLen) ||
                (country != null && country.length > maxLen) ||
                (variant != null && variant.length > maxLen)
        if (tooLong) return TextToSpeech.LANG_NOT_SUPPORTED
        SupertonicVoices.resolve(lang, country, variant) ?: return TextToSpeech.LANG_NOT_SUPPORTED
        return when {
            !country.isNullOrEmpty() && !variant.isNullOrEmpty() ->
                TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
            !country.isNullOrEmpty() -> TextToSpeech.LANG_COUNTRY_AVAILABLE
            else -> TextToSpeech.LANG_AVAILABLE
        }
    }

    override fun onLoadLanguage(
        lang: String?,
        country: String?,
        variant: String?,
    ): Int {
        val availability = onIsLanguageAvailable(lang, country, variant)
        if (availability != TextToSpeech.LANG_NOT_SUPPORTED) {
            SupertonicVoices.resolve(lang, country, variant)?.let { language = it }
        }
        return availability
    }

    override fun onGetLanguage(): Array<String> = arrayOf(language.iso3, language.iso3Country, "")

    override fun onGetDefaultVoiceNameFor(
        lang: String?,
        country: String?,
        variant: String?,
    ): String? {
        if (!usable()) return null
        if (lang == null && country == null && variant == null) {
            return SupertonicVoices.voiceName(
                SupertonicVoices.DEFAULT,
                SupertonicVoices.DEFAULT_VOICE,
            )
        }
        val found = SupertonicVoices.resolve(lang, country, variant) ?: return null
        return SupertonicVoices.voiceName(found, SupertonicVoices.DEFAULT_VOICE)
    }

    /** Whether `voiceName` is one this engine published (both language and optional `-x-` style). */
    override fun onIsValidVoiceName(voiceName: String?): Int =
        if (usable() && TtsIntentContract.isValidVoiceName(voiceName)) {
            TextToSpeech.SUCCESS
        } else {
            TextToSpeech.ERROR
        }

    override fun onLoadVoice(voiceName: String?): Int {
        if (onIsValidVoiceName(voiceName) != TextToSpeech.SUCCESS) return TextToSpeech.ERROR
        val found = SupertonicVoices.resolve(voiceName = voiceName) ?: return TextToSpeech.ERROR
        language = found
        SupertonicVoices.styleIn(voiceName)?.let { voice = it }
        return TextToSpeech.SUCCESS
    }

    /** Every language in BCP-47, ISO-3 pair, and `-x-<style>` voice forms. */
    override fun onGetVoices(): MutableList<Voice> {
        if (!usable()) return mutableListOf()
        val voices = mutableListOf<Voice>()
        for (found in SupertonicVoices.ALL) {
            val locale = localeFor(found)
            voices += voiceEntry(found.bcp47, locale)
            voices += voiceEntry("${found.iso3}-${found.iso3Country}", locale)
            for (style in SupertonicVoices.VOICES) {
                voices += voiceEntry(SupertonicVoices.voiceName(found, style), locale)
            }
        }
        return voices
    }

    override fun onStop() {
        stopped = true
    }

    override fun onSynthesizeText(
        request: SynthesisRequest,
        callback: SynthesisCallback,
    ) {
        stopped = false
        if (!usable()) {
            callback.error()
            return
        }
        val input = TtsIntentContract.parse(request, language, voice)
        if (input !is TtsSynthesisInput.Valid) {
            callback.error()
            return
        }
        val rate = engine.sampleRate
        if (input.text.isBlank()) {
            // Still start and finish so a caller queueing an empty utterance receives completion.
            callback.start(rate, AudioFormat.ENCODING_PCM_16BIT, 1)
            commitSelection(input)
            callback.done()
            return
        }
        if (!engine.preload() || !engine.voice(input.voice)) {
            callback.error()
            return
        }
        if (callback.start(rate, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) {
            return
        }
        commitSelection(input)
        streamSynthesis(input, callback)
    }

    private fun commitSelection(input: TtsSynthesisInput.Valid) {
        language = input.language
        voice = input.voice
    }

    private fun streamSynthesis(
        input: TtsSynthesisInput.Valid,
        callback: SynthesisCallback,
    ) {
        val maxBytes = callback.maxBufferSize and 1.inv()
        if (maxBytes <= 0) {
            callback.error()
            return
        }
        val ok =
            engine.synthesize(input.text, input.language.code) { samples ->
                deliverChunk(samples, maxBytes, callback)
            }
        if (ok || stopped) callback.done() else callback.error()
    }

    private fun deliverChunk(
        samples: FloatArray,
        maxBytes: Int,
        callback: SynthesisCallback,
    ): Boolean {
        if (stopped) return false
        val pcm = floatsToPcm16(samples)
        var offset = 0
        while (offset < pcm.size) {
            if (stopped) return false
            val n = minOf(maxBytes, pcm.size - offset)
            if (callback.audioAvailable(pcm, offset, n) != TextToSpeech.SUCCESS) {
                return false
            }
            offset += n
        }
        return true
    }

    private fun voiceEntry(
        name: String,
        locale: Locale,
    ): Voice =
        Voice(
            name,
            locale,
            Voice.QUALITY_VERY_HIGH,
            Voice.LATENCY_NORMAL,
            false,
            emptySet(),
        )

    private fun localeFor(found: SupertonicLanguage): Locale = Locale.forLanguageTag(found.bcp47)

    /** Supertonic's float samples in `-1..1` as little-endian 16-bit PCM. */
    private fun floatsToPcm16(samples: FloatArray): ByteArray {
        val out = ByteArray(samples.size * BYTES_PER_SAMPLE)
        var i = 0
        for (sample in samples) {
            // coerceIn preserves NaN and roundToInt throws on it; a NaN sample from
            // the native vocoder is silence, not a reason to kill the TTS service.
            val clamped = if (sample.isNaN()) 0f else sample.coerceIn(-1f, 1f)
            val value = (clamped * PCM_PEAK).roundToInt()
            out[i++] = (value and BYTE_MASK).toByte()
            out[i++] = ((value shr BYTE_BITS) and BYTE_MASK).toByte()
        }
        return out
    }

    private companion object {
        const val TAG = "SupertonicTts"

        /** Bytes per 16-bit PCM sample. */
        const val BYTES_PER_SAMPLE = 2

        /** Full-scale peak for float-to-int16 conversion. */
        const val PCM_PEAK = 32767f

        /** Low byte mask for little-endian packing. */
        const val BYTE_MASK = 0xFF

        /** Bits per byte, for the high-byte shift. */
        const val BYTE_BITS = 8
    }
}
