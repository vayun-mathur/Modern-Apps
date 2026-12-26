package com.vayunmathur.speech.ui

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognitionService
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.speech.domain.SupertonicVoices
import com.vayunmathur.speech.platform.SupertonicBundle
import com.vayunmathur.speech.platform.WhisperModel
import com.vayunmathur.speech.service.CheckVoiceDataActivity
import com.vayunmathur.speech.service.SupertonicTtsService
import com.vayunmathur.speech.service.WhisperRecognitionService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * System-integration and settings E2E tests for `:speech`:
 * - Voice input and TTS system settings launch + clean return (or honest snackbar fallback)
 * - Live `Settings.Secure` default recognizer / TTS engine reflection on `ON_RESUME`
 * - `CheckVoiceDataActivity` (`ACTION_CHECK_TTS_DATA`) exact 31-voice ISO-3 payload and
 *   rejection of unexpected actions
 * - Offline manifest contract (no `INTERNET` permission), exported system services, orphaned
 *   Piper directory cleanup, and live `TextToSpeech` binding to `SupertonicTtsService`
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun settingsButtons_openSystemSettingsOrReportHonestFallback_andReturn() {
        val device = SpeechE2eHarness.device()
        val packageName = SpeechE2eHarness.pkg()
        SpeechE2eHarness.launchFresh(device, grantPermissions = true)

        // Step 2: Open voice input settings.
        SpeechE2eHarness.clickEnabledTextImmediate(device, SpeechE2eHarness.OPEN_VOICE_INPUT_SETTINGS)
        val voiceSettingsHandled =
            SpeechE2eHarness.waitUntil(SpeechE2eHarness.SHORT_TIMEOUT_MS) {
                device.currentPackageName != packageName ||
                    device.hasObject(By.text(SpeechE2eHarness.SETTINGS_UNAVAILABLE_MESSAGE))
            }
        assertTrue(
            "voice input settings must open system settings or surface an honest unavailable message",
            voiceSettingsHandled,
        )
        SpeechE2eHarness.returnToApp(device)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.OPEN_VOICE_INPUT_SETTINGS)

        // Step 3: Open text-to-speech settings.
        SpeechE2eHarness.clickEnabledTextImmediate(device, SpeechE2eHarness.OPEN_TTS_SETTINGS)
        val ttsSettingsHandled =
            SpeechE2eHarness.waitUntil(SpeechE2eHarness.SHORT_TIMEOUT_MS) {
                device.currentPackageName != packageName ||
                    device.hasObject(By.text(SpeechE2eHarness.SETTINGS_UNAVAILABLE_MESSAGE))
            }
        assertTrue(
            "TTS settings must open system settings or surface an honest unavailable message",
            ttsSettingsHandled,
        )
        SpeechE2eHarness.returnToApp(device)
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.OPEN_TTS_SETTINGS)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settingsSecureDefaults_updateStepCheckmarksOnResume() {
        val device = SpeechE2eHarness.device()
        val context = SpeechE2eHarness.targetContext()
        val packageName = context.packageName
        val myRecognizer = ComponentName(context, WhisperRecognitionService::class.java).flattenToString()

        val origRecognizer = SpeechE2eHarness.getSecureSetting(SpeechE2eHarness.SECURE_VOICE_RECOGNITION_SERVICE)
        val origTts = SpeechE2eHarness.getSecureSetting(SpeechE2eHarness.SECURE_TTS_DEFAULT_SYNTH)

        try {
            // Clear defaults so both Step 2 and Step 3 render pending (no checkmark).
            SpeechE2eHarness.setSecureSetting(SpeechE2eHarness.SECURE_VOICE_RECOGNITION_SERVICE, null)
            SpeechE2eHarness.setSecureSetting(SpeechE2eHarness.SECURE_TTS_DEFAULT_SYNTH, null)

            SpeechE2eHarness.launchFresh(device, grantPermissions = true)
            SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.STEP_RECOGNIZER_PENDING)
            SpeechE2eHarness.assertNoText(device, SpeechE2eHarness.STEP_RECOGNIZER_DONE)
            SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.STEP_TTS_PENDING)
            SpeechE2eHarness.assertNoText(device, SpeechE2eHarness.STEP_TTS_DONE)

            // Configure this app as default recognizer and TTS engine, then trigger ON_RESUME.
            SpeechE2eHarness.setSecureSetting(SpeechE2eHarness.SECURE_VOICE_RECOGNITION_SERVICE, myRecognizer)
            SpeechE2eHarness.setSecureSetting(SpeechE2eHarness.SECURE_TTS_DEFAULT_SYNTH, packageName)
            assertEquals(
                myRecognizer,
                SpeechE2eHarness.getSecureSetting(SpeechE2eHarness.SECURE_VOICE_RECOGNITION_SERVICE),
            )
            assertEquals(
                packageName,
                SpeechE2eHarness.getSecureSetting(SpeechE2eHarness.SECURE_TTS_DEFAULT_SYNTH),
            )

            SpeechE2eHarness.backgroundAndResume(device)

            SpeechE2eHarness.assertTextVisible(
                device,
                SpeechE2eHarness.STEP_RECOGNIZER_DONE,
                message = "Step 2 must reflect default recognizer status with checkmark on resume",
            )
            SpeechE2eHarness.assertTextVisible(
                device,
                SpeechE2eHarness.STEP_TTS_DONE,
                message = "Step 3 must reflect default TTS engine status with checkmark on resume",
            )
            assertEquals(packageName, device.currentPackageName)
        } finally {
            SpeechE2eHarness.setSecureSetting(SpeechE2eHarness.SECURE_VOICE_RECOGNITION_SERVICE, origRecognizer)
            SpeechE2eHarness.setSecureSetting(SpeechE2eHarness.SECURE_TTS_DEFAULT_SYNTH, origTts)
        }
    }

    @Test
    fun checkVoiceDataActivity_returnsAll31BundledVoices_andRejectsUnknownAction() {
        val context = SpeechE2eHarness.targetContext()
        val packageName = context.packageName
        val component = ComponentName(packageName, CheckVoiceDataActivity::class.java.name)

        // Verify manifest resolution for ACTION_CHECK_TTS_DATA.
        val probeIntent = Intent(TextToSpeech.Engine.ACTION_CHECK_TTS_DATA).setPackage(packageName)
        val resolved = context.packageManager.queryIntentActivities(probeIntent, 0)
        assertTrue(
            "CheckVoiceDataActivity must resolve for ACTION_CHECK_TTS_DATA",
            resolved.any { it.activityInfo.name == CheckVoiceDataActivity::class.java.name },
        )

        // Valid ACTION_CHECK_TTS_DATA returns CHECK_VOICE_DATA_PASS with all 31 ISO-3 pairs.
        val validIntent = Intent(TextToSpeech.Engine.ACTION_CHECK_TTS_DATA).setComponent(component)
        val expectedVoices = SupertonicVoices.ALL.map { "${it.iso3}-${it.iso3Country}" }
        ActivityScenario.launchActivityForResult<CheckVoiceDataActivity>(validIntent).use { scenario ->
            val result = scenario.result
            assertEquals(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, result.resultCode)
            assertNotNull("result data intent must be present", result.resultData)
            val available =
                result.resultData.getStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES)
            val unavailable =
                result.resultData.getStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES)
            assertEquals(expectedVoices, available?.toList())
            assertEquals(emptyList<String>(), unavailable?.toList())
            assertEquals(31, available?.size)
        }

        // Unexpected action must be rejected cleanly with RESULT_CANCELED.
        val invalidIntent = Intent("com.vayunmathur.speech.test.UNEXPECTED_ACTION").setComponent(component)
        ActivityScenario.launchActivityForResult<CheckVoiceDataActivity>(invalidIntent).use { scenario ->
            assertEquals(Activity.RESULT_CANCELED, scenario.result.resultCode)
        }
    }

    @Test
    fun offlineManifest_systemServices_piperCleanup_andTtsEngineCatalog() {
        val context = SpeechE2eHarness.targetContext()
        val packageName = context.packageName
        val pm = context.packageManager

        // Offline invariant: no INTERNET permission; bundled Whisper + Supertonic models ready.
        val pkgInfo = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        val permissions = pkgInfo.requestedPermissions.orEmpty().toSet()
        assertFalse("speech app must stay strictly offline (no INTERNET)", Manifest.permission.INTERNET in permissions)
        assertTrue("speech app must declare RECORD_AUDIO", Manifest.permission.RECORD_AUDIO in permissions)
        assertTrue("WhisperModel must be ready", WhisperModel.isReady(context))
        assertTrue("SupertonicBundle must be present", SupertonicBundle.isPresent(context))

        // Exported RecognitionService & TextToSpeechService manifest resolution.
        val recognitionServices =
            pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE).setPackage(packageName), 0)
        val recognitionMatch =
            recognitionServices.firstOrNull { it.serviceInfo.name == WhisperRecognitionService::class.java.name }
        assertNotNull("WhisperRecognitionService must resolve for RecognitionService", recognitionMatch)
        assertEquals(
            BIND_RECOGNITION_SERVICE_PERMISSION,
            recognitionMatch!!.serviceInfo.permission,
        )

        val ttsServices =
            pm.queryIntentServices(
                Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).setPackage(packageName),
                0,
            )
        assertTrue(
            "SupertonicTtsService must resolve for TTS_SERVICE",
            ttsServices.any { it.serviceInfo.name == SupertonicTtsService::class.java.name },
        )

        // Orphaned Piper directory cleanup removes legacy files safely.
        val extDir = context.getExternalFilesDir(null)
        if (extDir != null) {
            val piperDir = File(extDir, "piper")
            val fixtureFile = File(piperDir, "legacy-voice.onnx")
            try {
                piperDir.mkdirs()
                fixtureFile.writeText("fixture")
                assertTrue("fixture file must exist before cleanup", fixtureFile.isFile)
                SupertonicBundle.deleteOrphanedPiperVoices(context)
                assertFalse("orphaned piper/ directory must be removed", piperDir.exists())
            } finally {
                piperDir.deleteRecursively()
            }
        }

        // Direct on-device binding to SupertonicTtsService verifies 31 languages x 10 voices
        // and honest LANG_NOT_SUPPORTED rejection for unsupported locales.
        val initLatch = CountDownLatch(1)
        val initStatus = AtomicInteger(TextToSpeech.ERROR)
        val tts =
            TextToSpeech(
                context,
                { status ->
                    initStatus.set(status)
                    initLatch.countDown()
                },
                packageName,
            )
        try {
            assertTrue(
                "SupertonicTtsService did not initialize within timeout",
                initLatch.await(TTS_INIT_TIMEOUT_SECONDS, TimeUnit.SECONDS),
            )
            assertEquals("SupertonicTtsService init must succeed", TextToSpeech.SUCCESS, initStatus.get())
            assertTrue(
                "English must be available",
                tts.isLanguageAvailable(Locale.forLanguageTag("en-US")) >= TextToSpeech.LANG_AVAILABLE,
            )
            assertTrue(
                "German must be available",
                tts.isLanguageAvailable(Locale.forLanguageTag("de-DE")) >= TextToSpeech.LANG_AVAILABLE,
            )
            assertTrue(
                "Japanese must be available",
                tts.isLanguageAvailable(Locale.forLanguageTag("ja-JP")) >= TextToSpeech.LANG_AVAILABLE,
            )
            assertEquals(
                "unsupported locale (Thai) must honestly return LANG_NOT_SUPPORTED",
                TextToSpeech.LANG_NOT_SUPPORTED,
                tts.isLanguageAvailable(Locale.forLanguageTag("th-TH")),
            )

            val voiceNames =
                tts.voices
                    .orEmpty()
                    .map { it.name }
                    .toSet()
            val expectedMinimum = SupertonicVoices.ALL.size * SupertonicVoices.VOICES.size
            assertTrue(
                "expected at least $expectedMinimum advertised voices, got ${voiceNames.size}",
                voiceNames.size >= expectedMinimum,
            )
            assertTrue("expected en-US-x-F1 in advertised voices", "en-US-x-F1" in voiceNames)
            assertTrue("expected en-US-x-M5 in advertised voices", "en-US-x-M5" in voiceNames)
            assertTrue("expected de-DE-x-F3 in advertised voices", "de-DE-x-F3" in voiceNames)
            assertTrue("expected vi-VN-x-M1 in advertised voices", "vi-VN-x-M1" in voiceNames)
        } finally {
            tts.shutdown()
        }
    }

    private companion object {
        const val TTS_INIT_TIMEOUT_SECONDS = 10L
        const val BIND_RECOGNITION_SERVICE_PERMISSION = "android.permission.BIND_RECOGNITION_SERVICE"
    }
}
