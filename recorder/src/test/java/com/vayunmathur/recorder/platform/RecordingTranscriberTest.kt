package com.vayunmathur.recorder.platform

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.ServiceInfo
import android.provider.Settings
import android.speech.RecognitionService
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Recognizer selection and availability regression tests for [RecordingTranscriber]. */
@RunWith(RobolectricTestRunner::class)
class RecordingTranscriberTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private class RecordingCallbacks : RecordingTranscriber.Callbacks {
        val previews = mutableListOf<String>()
        var finishedText: String? = null
        var unavailableCount = 0
        var lastError: String? = null

        override fun onPreview(text: String) {
            previews += text
        }

        override fun onFinished(text: String) {
            finishedText = text
        }

        override fun onUnavailable() {
            unavailableCount += 1
        }

        override fun onError(message: String) {
            lastError = message
        }
    }

    private fun installRecognitionService(
        packageName: String = "com.vayunmathur.speech",
        className: String = "com.vayunmathur.speech.service.WhisperRecognitionService",
        requestedPermissions: Array<String> = arrayOf(Manifest.permission.RECORD_AUDIO),
    ) {
        val pm = shadowOf(app.packageManager)
        val pkgInfo =
            PackageInfo().apply {
                this.packageName = packageName
                this.requestedPermissions = requestedPermissions
            }
        pm.installPackage(pkgInfo)
        val component = android.content.ComponentName(packageName, className)
        pm.addOrUpdateService(
            ServiceInfo().apply {
                this.packageName = packageName
                this.name = className
            },
        )
        pm.addIntentFilterForService(component, IntentFilter(RecognitionService.SERVICE_INTERFACE))
    }

    @Test
    fun selectRecognizerModePrefersOfflineSystemThenOnDeviceThenSystemDefault() {
        // GrapheneOS / AOSP + MA Speech: ROM on-device is false, system service is offline.
        assertEquals(
            RecognizerSelection.SYSTEM_OFFLINE,
            selectRecognizerMode(onDeviceAvailable = false, systemAvailable = true, selectedSystemIsOffline = true),
        )
        // Stock Android where user explicitly chose MA Speech over the ROM recognizer.
        assertEquals(
            RecognizerSelection.SYSTEM_OFFLINE,
            selectRecognizerMode(onDeviceAvailable = true, systemAvailable = true, selectedSystemIsOffline = true),
        )
        // Stock Android with default networked system service: prefer strictly on-device ROM service.
        assertEquals(
            RecognizerSelection.ON_DEVICE,
            selectRecognizerMode(onDeviceAvailable = true, systemAvailable = true, selectedSystemIsOffline = false),
        )
        // ROM on-device service only (no public RecognitionService intent filter).
        assertEquals(
            RecognizerSelection.ON_DEVICE,
            selectRecognizerMode(onDeviceAvailable = true, systemAvailable = false, selectedSystemIsOffline = false),
        )
        // GrapheneOS / AOSP with third-party system RecognitionService (no ROM on-device service).
        assertEquals(
            RecognizerSelection.SYSTEM_DEFAULT,
            selectRecognizerMode(onDeviceAvailable = false, systemAvailable = true, selectedSystemIsOffline = false),
        )
        // No recognizer at all.
        assertEquals(
            RecognizerSelection.UNAVAILABLE,
            selectRecognizerMode(onDeviceAvailable = false, systemAvailable = false, selectedSystemIsOffline = false),
        )
        assertEquals(
            RecognizerSelection.UNAVAILABLE,
            selectRecognizerMode(onDeviceAvailable = false, systemAvailable = false, selectedSystemIsOffline = true),
        )
    }

    @Test
    fun isSelectedSystemRecognizerOfflineDetectsMaSpeechAndNonNetworkedServices() {
        Settings.Secure.putString(app.contentResolver, "voice_recognition_service", null)
        assertFalse(isSelectedSystemRecognizerOffline(app))

        // MA Speech is always recognized as offline.
        Settings.Secure.putString(
            app.contentResolver,
            "voice_recognition_service",
            "com.vayunmathur.speech/com.vayunmathur.speech.service.WhisperRecognitionService",
        )
        assertTrue(isSelectedSystemRecognizerOffline(app))

        // Another service package without INTERNET permission is also offline.
        installRecognitionService(
            packageName = "org.example.localstt",
            className = "org.example.localstt.LocalRecognitionService",
            requestedPermissions = arrayOf(Manifest.permission.RECORD_AUDIO),
        )
        Settings.Secure.putString(
            app.contentResolver,
            "voice_recognition_service",
            "org.example.localstt/org.example.localstt.LocalRecognitionService",
        )
        assertTrue(isSelectedSystemRecognizerOffline(app))

        // A service package requesting INTERNET is not treated as strictly offline.
        installRecognitionService(
            packageName = "com.example.cloudstt",
            className = "com.example.cloudstt.CloudRecognitionService",
            requestedPermissions = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.INTERNET),
        )
        Settings.Secure.putString(
            app.contentResolver,
            "voice_recognition_service",
            "com.example.cloudstt/com.example.cloudstt.CloudRecognitionService",
        )
        assertFalse(isSelectedSystemRecognizerOffline(app))
    }

    @Test
    fun transcriberIsAvailableWhenSystemRecognitionServiceExistsWithoutRomOnDevice() {
        // Simulate GrapheneOS / AOSP where the ROM provides no on-device recognition service.
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)

        val callbacks = RecordingCallbacks()
        val transcriber = RecordingTranscriber(app, callbacks)

        // Without any installed RecognitionService, transcription reports unavailable.
        assertFalse(transcriber.isAvailable())
        val dummyFile = File(app.filesDir, "recording-1792782600000.m4a")
        transcriber.start(dummyFile)
        assertEquals(1, callbacks.unavailableCount)

        // Installing MA Speech's RecognitionService makes transcription available and creates
        // a SpeechRecognizer instead of reporting unavailable.
        installRecognitionService()
        Settings.Secure.putString(
            app.contentResolver,
            "voice_recognition_service",
            "com.vayunmathur.speech/com.vayunmathur.speech.service.WhisperRecognitionService",
        )
        assertTrue(
            app.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).isNotEmpty(),
        )
        assertTrue(transcriber.isAvailable())

        val callbacks2 = RecordingCallbacks()
        val transcriber2 = RecordingTranscriber(app, callbacks2)
        transcriber2.start(dummyFile)
        assertEquals(0, callbacks2.unavailableCount)
        assertNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        transcriber2.destroy()
    }

    @Test
    fun transcriberUsesOnDeviceRecognizerWhenRomProvidesOneWithoutSystemService() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val callbacks = RecordingCallbacks()
        val transcriber = RecordingTranscriber(app, callbacks)

        assertTrue(transcriber.isAvailable())
        val dummyFile = File(app.filesDir, "recording-1792782600000.m4a")
        transcriber.start(dummyFile)
        assertEquals(0, callbacks.unavailableCount)
        assertNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        transcriber.destroy()
    }
}
