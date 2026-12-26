package com.vayunmathur.speech.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect-based E2E tests for `:speech` user actions and UI state transitions:
 * - STT test-microphone invocation, honest headless status reporting, and repeat invocation
 * - AppOps microphone-ignored runtime restriction (honest error/silence, never a fake transcript)
 * - TTS voice-language dropdown selection, dismiss-without-change, and Speak sample invocation
 * - `rememberSaveable` language-selection survival across orientation/width-class change and
 *   background/resume, plus clean reset to default on cold task restart (no DataStore)
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {

    @Test
    fun sttTestMicrophone_reachesRealOrHonestState_andCanRetrigger() {
        val device = SpeechE2eHarness.device()
        SpeechE2eHarness.launchFresh(device, grantPermissions = true)

        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.STEP_MIC_DONE)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.OPEN_VOICE_INPUT_SETTINGS)

        // Click the actual button ("Test microphone"), never the non-clickable "Try it" heading.
        SpeechE2eHarness.clickEnabledTextImmediate(device, SpeechE2eHarness.TEST_MICROPHONE_BUTTON)
        val firstOutcome = SpeechE2eHarness.anyOfTexts(device, SpeechE2eHarness.STT_ALL_VALID_STATUSES)
        assertNotNull(
            "Test microphone must transition to a real or honest status",
            firstOutcome,
        )

        // Trigger a second recognition attempt to verify clean recognizer teardown/restart.
        SpeechE2eHarness.clickEnabledTextImmediate(device, SpeechE2eHarness.TEST_MICROPHONE_BUTTON)
        val secondOutcome = SpeechE2eHarness.anyOfTexts(device, SpeechE2eHarness.STT_ALL_VALID_STATUSES)
        assertNotNull(
            "re-triggering Test microphone must keep reporting a valid status",
            secondOutcome,
        )
        assertEquals(SpeechE2eHarness.pkg(), device.currentPackageName)
    }

    @Test
    fun sttTestMicrophone_whenMicAppOpIgnored_reportsHonestStateWithoutFakeTranscript() {
        val device = SpeechE2eHarness.device()
        val packageName = SpeechE2eHarness.pkg()
        SpeechE2eHarness.launchFresh(device, grantPermissions = true)

        try {
            // Restrict audio capture via appops without revoking the runtime permission
            // (revoking RECORD_AUDIO kills the instrumented UID).
            SpeechE2eHarness.shell("appops set $packageName RECORD_AUDIO ignore")
            SpeechE2eHarness.clickEnabledTextImmediate(device, SpeechE2eHarness.TEST_MICROPHONE_BUTTON)

            val outcome =
                SpeechE2eHarness.anyOfTexts(
                    device,
                    SpeechE2eHarness.STT_HONEST_UNAVAILABLE_OR_ACTIVE_STATUSES,
                )
            assertNotNull(
                "restricted mic capture must surface an honest listening/unavailable/error status",
                outcome,
            )
            SpeechE2eHarness.assertNoText(
                device,
                SpeechE2eHarness.HEARD_PREFIX,
                message = "restricted mic capture must not fabricate a transcript",
            )
            assertEquals(packageName, device.currentPackageName)
        } finally {
            SpeechE2eHarness.shell("appops set $packageName RECORD_AUDIO allow")
        }
    }

    @Test
    fun ttsLanguageSelector_selectDismissAndSpeakSample() {
        val device = SpeechE2eHarness.device()
        SpeechE2eHarness.launchFresh(device, grantPermissions = true)

        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.TRY_THE_VOICE_HEADING)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.DEFAULT_TTS_DISPLAY)

        // Open the language picker and verify bundled catalog menu items appear.
        SpeechE2eHarness.clickText(device, SpeechE2eHarness.DEFAULT_TTS_DISPLAY)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.DEFAULT_TTS_MENU)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.GERMAN_TTS_MENU)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.SPANISH_TTS_MENU)

        // Select German and assert dropdown closes and selector reflects the new language.
        SpeechE2eHarness.clickText(device, SpeechE2eHarness.GERMAN_TTS_MENU)
        SpeechE2eHarness.assertNoText(
            device,
            SpeechE2eHarness.DEFAULT_TTS_MENU,
            message = "dropdown menu must close after choosing a language",
        )
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.GERMAN_TTS_DISPLAY)

        // Open again and dismiss via Back: selection must remain German and app stays in front.
        SpeechE2eHarness.clickText(device, SpeechE2eHarness.GERMAN_TTS_DISPLAY)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.DEFAULT_TTS_MENU)
        device.pressBack()
        device.waitForIdle()
        SpeechE2eHarness.assertNoText(
            device,
            SpeechE2eHarness.DEFAULT_TTS_MENU,
            message = "Back must dismiss the language dropdown",
        )
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.GERMAN_TTS_DISPLAY)
        assertEquals(SpeechE2eHarness.pkg(), device.currentPackageName)

        // Switch to Spanish and trigger Speak sample (the real button, not "Try the voice").
        SpeechE2eHarness.clickText(device, SpeechE2eHarness.GERMAN_TTS_DISPLAY)
        SpeechE2eHarness.clickText(device, SpeechE2eHarness.SPANISH_TTS_MENU)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.SPANISH_TTS_DISPLAY)

        SpeechE2eHarness.clickEnabledTextImmediate(device, SpeechE2eHarness.SPEAK_SAMPLE_BUTTON)
        // Poll briefly for either transient "Loading…" or an honest engine error.
        // When SupertonicTtsService binds and queues speech quickly, TtsTestSection clears
        // status back to "" — so a quick clean completion is also valid as long as the UI
        // stays healthy, Spanish stays selected, and Speak sample stays enabled.
        SpeechE2eHarness.anyOfTexts(
            device,
            SpeechE2eHarness.TTS_ALL_VALID_STATUSES,
            timeoutMs = SpeechE2eHarness.SHORT_TIMEOUT_MS,
        )

        SpeechE2eHarness.assertNoText(device, SpeechE2eHarness.BROKEN_INSTALL_TITLE)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.SPANISH_TTS_DISPLAY)
        val speakButton = SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.SPEAK_SAMPLE_BUTTON)
        assertTrue("Speak sample must stay enabled after sample attempt", speakButton.isEnabled)
        assertEquals(SpeechE2eHarness.pkg(), device.currentPackageName)
    }

    @Test
    fun selectedTtsLanguage_survivesRotationAndResume_resetsOnColdRelaunch() {
        val device = SpeechE2eHarness.device()
        SpeechE2eHarness.withNaturalOrientationRestored(device) {
            SpeechE2eHarness.launchFresh(device, grantPermissions = true)

            // Choose a non-default language.
            SpeechE2eHarness.clickText(device, SpeechE2eHarness.DEFAULT_TTS_DISPLAY)
            SpeechE2eHarness.clickText(device, SpeechE2eHarness.GERMAN_TTS_MENU)
            SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.GERMAN_TTS_DISPLAY)

            // Rotate to landscape (crosses Compact <-> Expanded two-column layout on Medium_Phone).
            device.setOrientationLeft()
            device.waitForIdle()
            SpeechE2eHarness.assertTextVisible(
                device,
                SpeechE2eHarness.GERMAN_TTS_DISPLAY,
                message = "selected TTS language must survive rotation / width-class change",
            )
            SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.OPEN_VOICE_INPUT_SETTINGS)
            SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.TRY_THE_VOICE_HEADING)

            // Rotate back to portrait and verify selection remains preserved.
            device.setOrientationNatural()
            device.waitForIdle()
            SpeechE2eHarness.assertTextVisible(
                device,
                SpeechE2eHarness.GERMAN_TTS_DISPLAY,
                message = "selected TTS language must survive returning to portrait",
            )

            // Background and resume existing task: rememberSaveable preserves selection.
            SpeechE2eHarness.backgroundAndResume(device)
            SpeechE2eHarness.assertTextVisible(
                device,
                SpeechE2eHarness.GERMAN_TTS_DISPLAY,
                message = "selected TTS language must survive background/resume",
            )

            // Cold task restart resets to default English (speech intentionally has no DataStore).
            SpeechE2eHarness.launchFresh(device, grantPermissions = true)
            SpeechE2eHarness.assertTextVisible(
                device,
                SpeechE2eHarness.DEFAULT_TTS_DISPLAY,
                message = "fresh task launch must initialize default English language",
            )
            assertEquals(SpeechE2eHarness.pkg(), device.currentPackageName)
        }
    }
}
