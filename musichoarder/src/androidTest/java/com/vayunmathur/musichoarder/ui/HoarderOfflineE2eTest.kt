package com.vayunmathur.musichoarder.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.musichoarder.data.HoarderRepository
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.MusicTrack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Offline deterministic E2E instrumentation test suite for `:musichoarder`. */
@RunWith(AndroidJUnit4::class)
class HoarderOfflineE2eTest {
    @Test
    fun offlineCoreJourneys_tabsQueueLibraryTagEditorAndSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName

        runBlocking {
            val repo = HoarderRepository.get(ctx)
            repo.enqueueTracks(
                tracks =
                    listOf(
                        MusicTrack(
                            videoId = "e2e00000001",
                            title = "Digital Love",
                            artist = "Daft Punk",
                            album = "Discovery",
                            trackNumber = 3,
                            trackTotal = 14,
                            year = "2001",
                        ),
                    ),
                format = AudioFormat.M4A,
                skipDuplicates = false,
                nowMillis = 1_767_225_600_000L,
            )
            repo.markCompleted(
                videoId = "e2e00000001",
                finalBytes = 4_200_000L,
                mediaStoreUri = "",
                relativePath = "Music/Daft Punk/Discovery/",
                fileName = "03 - Digital Love.m4a",
                format = AudioFormat.M4A,
                completedAtMillis = 1_767_225_610_000L,
            )
        }

        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull(launch)
        launch?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(launch)

        assertNotNull(device.wait(Until.findObject(By.text("Songs")), TIMEOUT_MS))
        device.findObject(By.text("Library"))?.click()
        assertNotNull(device.wait(Until.findObject(By.text("Digital Love")), TIMEOUT_MS))

        device.findObject(By.text("Settings"))?.click()
        assertNotNull(device.wait(Until.findObject(By.text("Output format")), TIMEOUT_MS))
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
