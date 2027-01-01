package com.vayunmathur.musichoarder.intents

import android.content.Intent
import com.vayunmathur.musichoarder.domain.YtUrlTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HoarderLaunchIntentTest {
    @Test
    fun fromIntent_acceptsSharedYouTubeMusicLinkAndRejectsUnrelatedText() {
        val valid =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Check out https://music.youtube.com/playlist?list=PL1234567890abcdef")
            }
        val parsed = HoarderLaunchIntent.fromIntent(valid)
        assertTrue(parsed is HoarderLaunchIntent.SharedUrls)
        val shared = parsed as HoarderLaunchIntent.SharedUrls
        assertEquals(listOf(YtUrlTarget.Playlist("PL1234567890abcdef")), shared.targets)

        val invalid =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "https://example.com/some-page")
            }
        assertEquals(HoarderLaunchIntent.Default, HoarderLaunchIntent.fromIntent(invalid))
    }
}
