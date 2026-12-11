package com.vayunmathur.music.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * AudioPreviewActivity lifecycle and URI security validation under Robolectric:
 * rejects missing URIs, app-private `file://` URIs, unsupported schemes, and
 * non-VIEW actions while opening valid external `file://` and `content://` URIs.
 */
@RunWith(RobolectricTestRunner::class)
class AudioPreviewActivityTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `activity without a data uri finishes immediately`() {
        ActivityScenario.launch(AudioPreviewActivity::class.java).use { scenario ->
            // Finishing in onCreate destroys the activity before it resumes.
            assertEquals(Lifecycle.State.DESTROYED, scenario.state)
        }
    }

    @Test
    fun `preview with an external file uri opens and destroys cleanly`() {
        val externalDir = Files.createTempDirectory("music-preview-external").toFile()
        val file = File(externalDir, "preview-song.mp3")
        file.writeBytes(ByteArray(128))
        val intent =
            Intent(
                Intent.ACTION_VIEW,
                Uri.fromFile(file),
                context,
                AudioPreviewActivity::class.java,
            )
        try {
            ActivityScenario.launch<AudioPreviewActivity>(intent).use { scenario ->
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                scenario.onActivity { activity ->
                    assertTrue(!activity.isFinishing, "preview with an external file uri must stay open")
                }
                scenario.moveToState(Lifecycle.State.DESTROYED)
            }
        } finally {
            externalDir.deleteRecursively()
        }
    }

    @Test
    fun `preview rejects app-private file uri in cacheDir`() {
        val privateFile = File(context.cacheDir, "secret.mp3")
        privateFile.writeBytes(ByteArray(64))
        val intent =
            Intent(
                Intent.ACTION_VIEW,
                Uri.fromFile(privateFile),
                context,
                AudioPreviewActivity::class.java,
            )
        try {
            ActivityScenario.launch<AudioPreviewActivity>(intent).use { scenario ->
                assertEquals(Lifecycle.State.DESTROYED, scenario.state)
            }
        } finally {
            privateFile.delete()
        }
    }

    @Test
    fun `preview rejects unsupported scheme and wrong action`() {
        val httpIntent =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://example.com/song.mp3"),
                context,
                AudioPreviewActivity::class.java,
            )
        ActivityScenario.launch<AudioPreviewActivity>(httpIntent).use { scenario ->
            assertEquals(Lifecycle.State.DESTROYED, scenario.state)
        }

        val wrongActionIntent =
            Intent(
                Intent.ACTION_SEND,
                Uri.parse("content://media/external/audio/media/42"),
                context,
                AudioPreviewActivity::class.java,
            )
        ActivityScenario.launch<AudioPreviewActivity>(wrongActionIntent).use { scenario ->
            assertEquals(Lifecycle.State.DESTROYED, scenario.state)
        }
    }

    @Test
    fun `preview with a content uri opens`() {
        val intent =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("content://media/external/audio/media/42"),
                context,
                AudioPreviewActivity::class.java,
            )
        ActivityScenario.launch<AudioPreviewActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                assertTrue(!activity.isFinishing)
            }
        }
    }

    @Test
    fun `validator rejects app-private and pseudo-filesystem paths`() {
        val pkg = "com.vayunmathur.music"
        val roots = listOf("/data/user/0/$pkg", "/data/data/$pkg")
        assertFalse(AudioPreviewUriValidator.isAllowedFilePath("/data/data/$pkg/databases/music.db", pkg, roots))
        assertFalse(
            AudioPreviewUriValidator.isAllowedFilePath(
                "/data/user/0/$pkg/files/wear-music-pages.json",
                pkg,
                roots,
            ),
        )
        assertFalse(AudioPreviewUriValidator.isAllowedFilePath("/data/user_de/0/$pkg/cache/a.opus", pkg, roots))
        assertFalse(AudioPreviewUriValidator.isAllowedFilePath("/proc/self/environ", pkg, roots))
        assertFalse(AudioPreviewUriValidator.isAllowedFilePath("/dev/urandom", pkg, roots))
        assertTrue(AudioPreviewUriValidator.isAllowedFilePath("/storage/emulated/0/Music/track.mp3", pkg, roots))
    }
}
