package com.vayunmathur.youpipe.intents

import android.content.ComponentName
import android.content.Intent
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.youpipe.network.decodeVideoID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.runner.RunWith

/** Validation tests for [YouPipeLaunchIntent] exported deep-link and share contracts. */
@RunWith(AndroidJUnit4::class)
class YouPipeLaunchIntentTest {
    private val pkg = "com.vayunmathur.youpipe"
    private val videoId = "dQw4w9WgXcQ"

    @Test
    fun actionApplicationPreferences_opensSettings() {
        val intent = Intent(Intent.ACTION_APPLICATION_PREFERENCES)
        assertEquals(YouPipeLaunchIntent.OpenSettings, YouPipeLaunchIntent.fromIntent(intent, pkg))
    }

    @Test
    fun actionView_allowedYouTubeHosts_openVideo() {
        for (url in listOf(
            "https://www.youtube.com/watch?v=$videoId",
            "https://youtube.com/shorts/$videoId",
            "https://m.youtube.com/live/$videoId",
            "https://youtu.be/$videoId?t=42",
        )) {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            val parsed = YouPipeLaunchIntent.fromIntent(intent, pkg)
            val opened = assertIs<YouPipeLaunchIntent.OpenVideo>(parsed, url)
            assertEquals(videoId, decodeVideoID(opened.videoId))
        }
    }

    @Test
    fun actionView_disallowedHostOrScheme_fallsBackToDefault() {
        for (url in listOf(
            "https://evil.example.com/watch?v=$videoId",
            "javascript://www.youtube.com/watch?v=$videoId",
            "file:///www.youtube.com/watch?v=$videoId",
            "https://www.youtube.com/watch?v=short",
        )) {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            assertEquals(YouPipeLaunchIntent.Default, YouPipeLaunchIntent.fromIntent(intent, pkg), url)
        }
    }

    @Test
    fun actionSend_routesShareAliasesAndDefault() {
        val plain = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Watch https://youtu.be/$videoId")
        }
        val opened = assertIs<YouPipeLaunchIntent.OpenVideo>(YouPipeLaunchIntent.fromIntent(plain, pkg))
        assertEquals(videoId, decodeVideoID(opened.videoId))

        val watchLater = Intent(plain).apply {
            component = ComponentName(pkg, "$pkg.ShareWatchLater")
        }
        val wl = assertIs<YouPipeLaunchIntent.AddToWatchLater>(YouPipeLaunchIntent.fromIntent(watchLater, pkg))
        assertEquals(videoId, decodeVideoID(wl.videoId))

        val playlist = Intent(plain).apply {
            component = ComponentName(pkg, "$pkg.SharePlaylist")
        }
        val pl = assertIs<YouPipeLaunchIntent.AddToPlaylist>(YouPipeLaunchIntent.fromIntent(playlist, pkg))
        assertEquals(videoId, decodeVideoID(pl.videoId))
    }

    @Test
    fun actionSend_nonTextPlainMimeType_ignored() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/html"
            putExtra(Intent.EXTRA_TEXT, "https://youtu.be/$videoId")
        }
        assertEquals(YouPipeLaunchIntent.Default, YouPipeLaunchIntent.fromIntent(intent, pkg))
    }
}
