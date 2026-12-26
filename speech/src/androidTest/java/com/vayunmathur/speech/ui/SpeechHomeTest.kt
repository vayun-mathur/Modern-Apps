package com.vayunmathur.speech.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.speech.platform.SupertonicBundle
import com.vayunmathur.speech.platform.WhisperModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Home journey: launches `:speech` past the `RECORD_AUDIO` gate and verifies that both bundled
 * offline models are ready (no download gate and no broken-install warning) and that every setup
 * card and test-bench section composes cleanly on the home screen.
 */
@RunWith(AndroidJUnit4::class)
class SpeechHomeTest {

    @Test
    fun launch_showsFullSpeechHomeAndBundledModelsReady() {
        val context = SpeechE2eHarness.targetContext()
        assertTrue("bundled Whisper STT model must be present in APK assets", WhisperModel.isReady(context))
        assertTrue("bundled Supertonic TTS bundle must be present in APK assets", SupertonicBundle.isPresent(context))

        val device = SpeechE2eHarness.device()
        SpeechE2eHarness.launchFresh(device, grantPermissions = true)

        SpeechE2eHarness.assertNoText(
            device,
            SpeechE2eHarness.PERMISSION_GATE_TITLE,
            timeoutMs = SpeechE2eHarness.GATE_TIMEOUT_MS,
            message = "permission gate is showing; grants did not clear it",
        )
        SpeechE2eHarness.assertNoText(
            device,
            SpeechE2eHarness.BROKEN_INSTALL_TITLE,
            message = "broken-install title must not show when bundled models are present",
        )
        SpeechE2eHarness.assertNoText(
            device,
            SpeechE2eHarness.BROKEN_INSTALL_BODY,
            message = "broken-install body must not show when bundled models are present",
        )

        // Step 1: microphone granted and completed; inline Grant button hidden.
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.STEP_MIC_DONE)
        SpeechE2eHarness.assertNoText(device, SpeechE2eHarness.GRANT_MICROPHONE_BUTTON)

        // Step 2: recognizer setup card and voice-input settings button.
        assertNotNull(
            "recognizer step heading never appeared",
            SpeechE2eHarness.findOrScrollTextContains(device, SpeechE2eHarness.STEP_RECOGNIZER_PENDING),
        )
        val voiceInputButton = SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.OPEN_VOICE_INPUT_SETTINGS)
        assertTrue("Open voice input settings must be enabled", voiceInputButton.isEnabled)

        // STT test bench card.
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.TRY_IT_HEADING)
        val testMicButton = SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.TEST_MICROPHONE_BUTTON)
        assertTrue("Test microphone must be enabled", testMicButton.isEnabled)

        // Step 3: TTS setup card and text-to-speech settings button.
        assertNotNull(
            "TTS step heading never appeared",
            SpeechE2eHarness.findOrScrollTextContains(device, SpeechE2eHarness.STEP_TTS_PENDING),
        )
        val ttsSettingsButton = SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.OPEN_TTS_SETTINGS)
        assertTrue("Open text-to-speech settings must be enabled", ttsSettingsButton.isEnabled)

        // TTS test bench card: heading, default language selector, and Speak sample button.
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.TRY_THE_VOICE_HEADING)
        val langSelector = SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.DEFAULT_TTS_DISPLAY)
        assertTrue("Voice language selector must be enabled when TTS bundle is ready", langSelector.isEnabled)
        val speakSampleButton = SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.SPEAK_SAMPLE_BUTTON)
        assertTrue("Speak sample must be enabled when TTS bundle is ready", speakSampleButton.isEnabled)

        assertEquals(SpeechE2eHarness.pkg(), device.currentPackageName)
    }
}
