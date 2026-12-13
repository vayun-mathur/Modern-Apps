package com.vayunmathur.music.ui

import android.app.UiAutomation
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.platform.PlaybackManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for Music: search over a seeded library, the queue
 * after play, and the shuffle toggle.
 *
 * Note on Settings: the phone app has no settings page (see WearRoute —
 * "the phone has no settings page"), so there is no phone Settings toggle
 * to persist; the honest phone-side toggle is shuffle, asserted here via
 * [PlaybackManager.shuffleMode]. The watch Settings screen is watch-only
 * and out of scope for this phone test.
 */
@RunWith(AndroidJUnit4::class)
class MusicFeatureGapTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val suffix = System.currentTimeMillis() % 100000
    private val seededUris = mutableListOf<Uri>()

    @After
    fun cleanup() {
        for (uri in seededUris) {
            runCatching { targetContext.contentResolver.delete(uri, null, null) }
        }
        seededUris.clear()
    }

    @Test
    fun searchJourney_seededLibrary_findsTrack() {
        val title = "E2EGAP Tune $suffix"
        seedSong(title)
        awaitLibrary(title)
        launch()
        // Scaffold search: type the seeded title, the row must surface.
        val fields = device.wait(Until.findObjects(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS)
        assertNotNull("search field never appeared", fields)
        fields!![0].click()
        fields[0].setText(title)
        assertNotNull(
            "seeded track never appeared in search results",
            device.wait(Until.findObject(By.text(title)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun queue_playThenOpenQueue_showsNextTrack() {
        val first = "E2EGAP Queue A $suffix"
        val second = "E2EGAP Queue B $suffix"
        seedSong(first)
        seedSong(second)
        awaitLibrary(first, second)
        launch()
        val playback = PlaybackManager.getInstance(targetContext)
        val row = device.wait(Until.findObject(By.text(first)), CONTENT_TIMEOUT_MS)
        assertNotNull("first seeded track never appeared", row)
        row!!.click()
        assertNotNull(
            "now-playing never offered Pause after tapping a track",
            device.wait(Until.findObject(By.desc("Pause")), CONTENT_TIMEOUT_MS),
        )
        assertTrue("playback never reported playing", awaitTrue { playback.isPlaying.value })
        // Open the queue: the second seeded track must be listed as upcoming.
        val queue = device.wait(Until.findObject(By.text("Queue")), CONTENT_TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.desc("Queue")), CONTENT_TIMEOUT_MS)
        assertNotNull("queue affordance never appeared in the player", queue)
        queue!!.click()
        assertNotNull(
            "next track never appeared in the queue",
            device.wait(Until.findObject(By.text(second)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun shuffleToggle_stateFlips() {
        val title = "E2EGAP Shuffle $suffix"
        seedSong(title)
        awaitLibrary(title)
        launch()
        val row = device.wait(Until.findObject(By.text(title)), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded track never appeared for shuffle", row)
        row!!.click()
        val playback = PlaybackManager.getInstance(targetContext)
        val before = playback.shuffleMode.value
        // The player shuffle control carries the a11y state descriptions.
        val toggle = device.wait(Until.findObject(By.desc("Shuffle")), CONTENT_TIMEOUT_MS)
        assertNotNull("shuffle control never appeared in the player", toggle)
        toggle!!.click()
        assertTrue(
            "shuffle state never flipped (was $before)",
            awaitTrue { playback.shuffleMode.value != before },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun seedSong(title: String) {
        val resolver = targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "$title.mp3")
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, "E2EGAP Artist")
            put(MediaStore.Audio.Media.ALBUM, "E2EGAP Album")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/E2eGap")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("MediaStore audio insert must succeed", uri)
        seededUris += uri!!
        resolver.openOutputStream(uri)!!.use { it.write(mp3Bytes(title)) }
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
            null,
            null,
        )
    }

    private fun awaitLibrary(vararg titles: String) {
        val repo = MusicRepository.get(targetContext)
        assertTrue(
            "seeded songs never entered the library",
            pollUntil(CONTENT_TIMEOUT_MS) {
                val songs = sync { repo.refresh(); repo.getAllMusic() }
                titles.all { t -> songs.any { it.title == t } }
            },
        )
    }

    private fun launch() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "music library never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text("Songs")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun mp3Bytes(seed: String): ByteArray {
        // Minimal valid MP3 frame sequence (silence) sized by the seed text.
        val out = ByteArrayOutputStream()
        val frame = byteArrayOf(
            0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00,
        ) + ByteArray(413)
        repeat(40 + seed.length % 10) { out.write(frame) }
        return out.toByteArray()
    }

    private fun awaitTrue(condition: () -> Boolean): Boolean = pollUntil(CONTENT_TIMEOUT_MS, condition)

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun <T> sync(block: suspend () -> T): T {
        var result: T? = null
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        CoroutineScope(Dispatchers.Default).launch {
            try {
                result = block()
            } catch (e: Throwable) {
                failure = e
            } finally {
                latch.countDown()
            }
        }
        assertTrue("timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $p").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val POLL_MS = 250L
        private val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
