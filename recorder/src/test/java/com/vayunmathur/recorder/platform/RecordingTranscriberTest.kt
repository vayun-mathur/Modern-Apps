package com.vayunmathur.recorder.platform

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Recognizer discovery, `EXTRA_AUDIO_SOURCE` delivery, and lifecycle tests for [RecordingTranscriber]. */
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
    ): ComponentName {
        val pm = shadowOf(app.packageManager)
        val pkgInfo =
            PackageInfo().apply {
                this.packageName = packageName
                this.requestedPermissions = requestedPermissions
            }
        pm.installPackage(pkgInfo)
        val component = ComponentName(packageName, className)
        pm.addOrUpdateService(
            ServiceInfo().apply {
                this.packageName = packageName
                this.name = className
            },
        )
        pm.addIntentFilterForService(component, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        return component
    }

    private fun createTempRecordingFile(name: String): File =
        File(app.cacheDir, name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

    private fun syncTranscriber(
        callbacks: RecordingCallbacks,
        pcmOut: File,
        sampleCount: Long = 16_000L,
        failDecode: Boolean = false,
    ): RecordingTranscriber =
        RecordingTranscriber(
            context = app,
            callbacks = callbacks,
            decodeFile = { _, _ ->
                if (failDecode) {
                    null
                } else {
                    pcmOut.writeBytes(ByteArray(32) { 1 })
                    DecodedPcmFile(pcmOut, sampleCount)
                }
            },
            runAsync = { task -> task() },
        )

    @Test
    fun selectRecognizerTargetPrefersSelectedOfflineAndAutoDiscoversMaSpeech() {
        val maSpeech =
            InstalledRecognitionService(
                ComponentName("com.vayunmathur.speech", "com.vayunmathur.speech.service.WhisperRecognitionService"),
                isOffline = true,
            )
        val localOther =
            InstalledRecognitionService(
                ComponentName("org.example.localstt", "org.example.localstt.LocalService"),
                isOffline = true,
            )
        val cloud =
            InstalledRecognitionService(
                ComponentName("com.example.cloudstt", "com.example.cloudstt.CloudService"),
                isOffline = false,
            )

        // User-selected offline service wins even if MA Speech is also installed.
        val selectedOffline =
            selectRecognizerTarget(
                onDeviceAvailable = true,
                installedServices = listOf(maSpeech, localOther),
                selectedSystemComponent = localOther.component,
            )
        val explicitLocal = assertIs<RecognizerTarget.ExplicitService>(selectedOffline)
        assertEquals(localOther.component, explicitLocal.component)
        assertFalse(explicitLocal.isMaSpeech)

        // MA Speech is automatically discovered even when voice_recognition_service is unset.
        val autoMaSpeech =
            selectRecognizerTarget(
                onDeviceAvailable = false,
                installedServices = listOf(cloud, maSpeech),
                selectedSystemComponent = null,
            )
        val explicitMa = assertIs<RecognizerTarget.ExplicitService>(autoMaSpeech)
        assertEquals(maSpeech.component, explicitMa.component)
        assertTrue(explicitMa.isMaSpeech)
        assertTrue(explicitMa.isOffline)
    }

    @Test
    fun selectRecognizerTargetFallsBackToOnDeviceOfflineSystemDefaultOrUnavailable() {
        val localOther =
            InstalledRecognitionService(
                ComponentName("org.example.localstt", "org.example.localstt.LocalService"),
                isOffline = true,
            )
        val cloud =
            InstalledRecognitionService(
                ComponentName("com.example.cloudstt", "com.example.cloudstt.CloudService"),
                isOffline = false,
            )

        // Without MA Speech or selected offline, ROM on-device recognizer wins over cloud service.
        assertEquals(
            RecognizerTarget.OnDevice,
            selectRecognizerTarget(
                onDeviceAvailable = true,
                installedServices = listOf(cloud),
                selectedSystemComponent = cloud.component,
            ),
        )

        // Another installed offline service is bound explicitly when ROM on-device is absent.
        val fallbackOffline =
            selectRecognizerTarget(
                onDeviceAvailable = false,
                installedServices = listOf(cloud, localOther),
                selectedSystemComponent = null,
            )
        assertEquals(localOther.component, assertIs<RecognizerTarget.ExplicitService>(fallbackOffline).component)

        // Configured system default is used when only a cloud service is configured.
        assertEquals(
            RecognizerTarget.SystemDefault,
            selectRecognizerTarget(
                onDeviceAvailable = false,
                installedServices = listOf(cloud),
                selectedSystemComponent = cloud.component,
            ),
        )

        // Unconfigured single installed service is still bound explicitly instead of failing ERROR_CLIENT.
        val unconfigured =
            selectRecognizerTarget(
                onDeviceAvailable = false,
                installedServices = listOf(cloud),
                selectedSystemComponent = null,
            )
        assertEquals(cloud.component, assertIs<RecognizerTarget.ExplicitService>(unconfigured).component)

        // Nothing installed and no ROM on-device -> Unavailable.
        assertEquals(
            RecognizerTarget.Unavailable,
            selectRecognizerTarget(
                onDeviceAvailable = false,
                installedServices = emptyList(),
                selectedSystemComponent = null,
            ),
        )
    }

    @Test
    fun isRecognitionPackageOfflineClassifiesMaSpeechAndPermissions() {
        assertTrue(isRecognitionPackageOffline(app, "com.vayunmathur.speech"))

        installRecognitionService(
            packageName = "org.example.localstt",
            className = "org.example.localstt.LocalRecognitionService",
            requestedPermissions = arrayOf(Manifest.permission.RECORD_AUDIO),
        )
        assertTrue(isRecognitionPackageOffline(app, "org.example.localstt"))

        installRecognitionService(
            packageName = "com.example.cloudstt",
            className = "com.example.cloudstt.CloudRecognitionService",
            requestedPermissions = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.INTERNET),
        )
        assertFalse(isRecognitionPackageOffline(app, "com.example.cloudstt"))
    }

    @Test
    fun transcriberDiscoversMaSpeechWithoutVoiceRecognitionSettingAndPassesAudioSource() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        Settings.Secure.putString(app.contentResolver, "voice_recognition_service", null)

        val recording = createTempRecordingFile("rec-source.m4a")
        val decodedPcm = File(app.cacheDir, "decoded-source.pcm")
        try {
            val callbacksUnavailable = RecordingCallbacks()
            val unavailableTranscriber = syncTranscriber(callbacksUnavailable, decodedPcm)
            assertFalse(unavailableTranscriber.isAvailable())
            unavailableTranscriber.start(recording)
            assertEquals(1, callbacksUnavailable.unavailableCount)

            // Install MA Speech without configuring Settings.Secure.VOICE_RECOGNITION_SERVICE.
            installRecognitionService()
            val callbacks = RecordingCallbacks()
            val transcriber = syncTranscriber(callbacks, decodedPcm)
            assertTrue(transcriber.isAvailable())

            transcriber.start(recording)
            shadowOf(Looper.getMainLooper()).idle()

            val sr = assertNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            val shadowSr = shadowOf(sr)
            val intent = assertNotNull(shadowSr.lastRecognizerIntent)
            assertEquals(1, intent.getIntExtra(EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, -1))
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, intent.getIntExtra(EXTRA_AUDIO_SOURCE_ENCODING, -1))
            assertEquals(16_000, intent.getIntExtra(EXTRA_AUDIO_SOURCE_SAMPLING_RATE, -1))
            val pfd = intent.getParcelableExtra(EXTRA_AUDIO_SOURCE, ParcelFileDescriptor::class.java)
            assertNotNull(pfd, "EXTRA_AUDIO_SOURCE ParcelFileDescriptor must be attached")

            // Deliver partial + final results and verify transcript saved and temp PCM deleted.
            val partial =
                Bundle().apply {
                    putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("hello"))
                }
            shadowSr.triggerOnPartialResults(partial)
            assertEquals(listOf("hello"), callbacks.previews)

            val finalBundle =
                Bundle().apply {
                    putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("hello world"))
                }
            shadowSr.triggerOnResults(finalBundle)
            assertEquals("hello world", callbacks.finishedText)
            assertFalse(decodedPcm.exists(), "temp PCM file must be deleted after finish")
        } finally {
            recording.delete()
            decodedPcm.delete()
        }
    }

    @Test
    fun transcriberAssemblesSegmentedAudioSourceResultsAndCleansUp() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        installRecognitionService()
        val recording = createTempRecordingFile("rec-segmented.m4a")
        val decodedPcm = File(app.cacheDir, "decoded-segmented.pcm")
        try {
            val callbacks = RecordingCallbacks()
            val transcriber = syncTranscriber(callbacks, decodedPcm)
            transcriber.start(recording)
            shadowOf(Looper.getMainLooper()).idle()

            val sr = assertNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            val shadowSr = shadowOf(sr)
            shadowSr.triggerOnReadyForSpeech(Bundle())
            shadowSr.triggerOnSegmentResults(
                Bundle().apply {
                    putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("first sentence"))
                },
            )
            shadowSr.triggerOnSegmentResults(
                Bundle().apply {
                    putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("second sentence"))
                },
            )
            shadowSr.triggerOnEndOfSegmentedSession()

            assertEquals(listOf("first sentence", "first sentence second sentence"), callbacks.previews)
            assertEquals("first sentence second sentence", callbacks.finishedText)
            assertEquals(null, callbacks.lastError)
            assertFalse(decodedPcm.exists(), "temp PCM file must be deleted after segmented session ends")
        } finally {
            recording.delete()
            decodedPcm.delete()
        }
    }

    @Test
    fun transcriberRetriesWithoutSegmentedSessionOnEarlyClientError() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        installRecognitionService()
        val recording = createTempRecordingFile("rec-retry.m4a")
        val decodedPcm = File(app.cacheDir, "decoded-retry.pcm")
        try {
            val callbacks = RecordingCallbacks()
            val transcriber = syncTranscriber(callbacks, decodedPcm)
            transcriber.start(recording)
            shadowOf(Looper.getMainLooper()).idle()

            val firstSr = assertNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            val firstIntent = assertNotNull(shadowOf(firstSr).lastRecognizerIntent)
            assertEquals(EXTRA_AUDIO_SOURCE, firstIntent.getStringExtra(EXTRA_SEGMENTED_SESSION))

            // Simulate a recognizer rejecting EXTRA_SEGMENTED_SESSION with ERROR_CLIENT.
            shadowOf(firstSr).triggerOnError(SpeechRecognizer.ERROR_CLIENT)
            shadowOf(Looper.getMainLooper()).idle()

            val secondSr = assertNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            val retryIntent = assertNotNull(shadowOf(secondSr).lastRecognizerIntent)
            assertEquals(null, retryIntent.getStringExtra(EXTRA_SEGMENTED_SESSION))
            assertNotNull(retryIntent.getParcelableExtra(EXTRA_AUDIO_SOURCE, ParcelFileDescriptor::class.java))

            val finalBundle =
                Bundle().apply {
                    putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("recovered"))
                }
            shadowOf(secondSr).triggerOnResults(finalBundle)
            assertEquals("recovered", callbacks.finishedText)
            assertEquals(null, callbacks.lastError)
            assertFalse(decodedPcm.exists())
        } finally {
            recording.delete()
            decodedPcm.delete()
        }
    }

    @Test
    fun transcriberReportsDecodeFailureAndCleansUpOnDestroy() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val recording = createTempRecordingFile("rec-fail.m4a")
        val decodedPcm = File(app.cacheDir, "decoded-fail.pcm")
        try {
            val callbacksFail = RecordingCallbacks()
            val failing = syncTranscriber(callbacksFail, decodedPcm, failDecode = true)
            failing.start(recording)
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(callbacksFail.lastError)

            val callbacksCancel = RecordingCallbacks()
            val active = syncTranscriber(callbacksCancel, decodedPcm, failDecode = false)
            active.start(recording)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(decodedPcm.exists())
            active.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(decodedPcm.exists(), "destroy() must delete temp PCM file")
        } finally {
            recording.delete()
            decodedPcm.delete()
        }
    }
}
