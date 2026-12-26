package com.vayunmathur.camera.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Effect tests for Camera: a shutter tap must create a real MediaStore row,
 * a recording must create a real video row with a positive duration, and a
 * mode switch must move the selected state to the tapped mode. Unlike the
 * launch/mode journeys, these assert the effect, not just the screen.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class CameraCaptureEffectTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val createdUris = mutableListOf<Uri>()

    @After
    fun cleanup() {
        for (uri in createdUris) {
            try {
                targetContext.contentResolver.delete(uri, null, null)
            } catch (ignored: SecurityException) {
                // Row already gone (app or a later test removed it).
            }
        }
        createdUris.clear()
    }

    @Test
    fun photoCapture_createsNewMediaStoreImage() {
        launch()
        val before = imageUris()
        val shutter = device.wait(Until.findObject(By.desc(TAKE_PHOTO_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("take-photo shutter never appeared", shutter)
        shutter!!.click()

        val created = awaitNewRow(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, before)
        assertNotNull("photo capture created no new MediaStore Images entry", created)
        createdUris += created!!
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun videoRecord_createsNewMediaStoreVideoWithDuration() {
        launch()
        // Switch to the video family, then to the plain Video mode.
        val picker =
            device.wait(Until.findObject(By.desc(VIDEO_MODES_DESC)), CONTENT_TIMEOUT_MS)
                ?: device.wait(Until.findObject(By.desc(VIDEO_PICKER_FALLBACK)), CONTENT_TIMEOUT_MS)
        assertNotNull("video modes picker never appeared", picker)
        picker!!.click()
        assertNotNull(
            "video mode label never appeared",
            device.wait(Until.findObject(By.text(MODE_VIDEO_LABEL)), CONTENT_TIMEOUT_MS),
        )

        val before = videoUris()
        val start = waitFor(By.desc(START_RECORDING_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("start-recording shutter never appeared", start)
        start!!.click()
        val stop = waitFor(By.desc(STOP_RECORDING_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("stop-recording shutter never appeared while recording", stop)
        SystemClock.sleep(RECORD_MS)
        waitFor(By.desc(STOP_RECORDING_DESC), CONTENT_TIMEOUT_MS)!!.click()

        val created = awaitNewRow(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, before)
        assertNotNull("video record created no new MediaStore Video entry", created)
        createdUris += created!!
        val duration = queryLong(created, MediaStore.Video.Media.DURATION)
        assertTrue("recorded video must have duration > 0, was $duration", duration > 0)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun modeSwitch_movesSelectedStateToTappedMode() {
        launch()
        val portrait = waitFor(By.text(MODE_PORTRAIT_LABEL), CONTENT_TIMEOUT_MS)
        assertNotNull("portrait mode chip never appeared", portrait)
        portrait!!.click()
        assertTrue(
            "tapped mode chip must report selected state",
            waitCondition(CONTENT_TIMEOUT_MS) {
                waitFor(By.text(MODE_PORTRAIT_LABEL), 300L)?.let { isSelectedOrAncestor(it) } == true
            },
        )
        // Switching back must land selection on Photo again.
        val photo = waitFor(By.text(MODE_PHOTO_LABEL), CONTENT_TIMEOUT_MS)
        assertNotNull("photo mode chip never appeared", photo)
        photo!!.click()
        assertTrue(
            "photo mode chip must report selected state after switching back",
            waitCondition(CONTENT_TIMEOUT_MS) {
                waitFor(By.text(MODE_PHOTO_LABEL), 300L)?.let { isSelectedOrAncestor(it) } == true
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    private fun waitFor(
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    private fun waitCondition(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (predicate()) return true
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return predicate()
    }

    private fun isSelectedOrAncestor(node: UiObject2): Boolean {
        var cur: UiObject2? = node
        repeat(4) {
            if (cur == null) return false
            if (cur.isSelected || cur.isChecked) return true
            cur = cur.parent
        }
        return false
    }

    private fun launch() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "photo mode never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(MODE_PHOTO_LABEL)), CONTENT_TIMEOUT_MS),
        )
    }

    private fun imageUris(): Set<Uri> = queryUris(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)

    private fun videoUris(): Set<Uri> = queryUris(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)

    private fun queryUris(collection: Uri): Set<Uri> {
        val ids = mutableSetOf<Uri>()
        targetContext.contentResolver
            .query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null,
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext()) {
                    ids += Uri.withAppendedPath(collection, cursor.getLong(idColumn).toString())
                }
            }
        return ids
    }

    /** Polls until a row appears that was not in [before], or the deadline passes. */
    private fun awaitNewRow(
        collection: Uri,
        before: Set<Uri>,
    ): Uri? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val fresh = queryUris(collection) - before
            if (fresh.isNotEmpty()) return fresh.first()
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun queryLong(
        uri: Uri,
        column: String,
    ): Long {
        targetContext.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(cursor.getColumnIndexOrThrow(column))
        }
        return 0L
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 500L
        private const val RECORD_MS = 3_000L
        private const val MODE_PHOTO_LABEL = "Photo"
        private const val MODE_PORTRAIT_LABEL = "Portrait"
        private const val MODE_VIDEO_LABEL = "Video"
        private const val TAKE_PHOTO_DESC = "Take photo"
        private const val START_RECORDING_DESC = "Start recording"
        private const val STOP_RECORDING_DESC = "Stop recording"
        private const val VIDEO_MODES_DESC = "Video modes"
        private const val VIDEO_PICKER_FALLBACK = "Video"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
