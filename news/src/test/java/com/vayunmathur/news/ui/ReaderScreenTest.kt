package com.vayunmathur.news.ui

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.news.domain.isValidBrowserUrl
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Reader error-state browser fallback and strict HTTP(S) URL validation. */
@RunWith(RobolectricTestRunner::class)
class ReaderScreenTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun errorStateOffersBothRetryAndOpenInBrowser() {
        var retries = 0
        var browserOpens = 0
        rule.setContent {
            ReaderContent(
                body = null,
                error = true,
                bookmarked = false,
                textSp = 18,
                serif = false,
                onToggleBookmark = {},
                onTextSp = {},
                onSerif = {},
                onBack = {},
                onRetry = { retries++ },
                canOpenInBrowser = true,
                onOpenInBrowser = { browserOpens++ },
            )
        }
        rule.onNodeWithText("Could not load this article.").assertIsDisplayed()
        rule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        rule.onNodeWithText("Open in browser").assertIsDisplayed().performClick()
        assertEquals(1, retries)
        assertEquals(1, browserOpens)
    }

    @Test
    fun invalidUrlDisablesBrowserFallbackActions() {
        rule.setContent {
            ReaderContent(
                body = null,
                error = true,
                bookmarked = false,
                textSp = 18,
                serif = false,
                onToggleBookmark = {},
                onTextSp = {},
                onSerif = {},
                onBack = {},
                canOpenInBrowser = false,
                onOpenInBrowser = {},
            )
        }
        rule.onNodeWithText("Open in browser").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Open in browser").assertIsNotEnabled()
    }

    @Test
    fun validBrowserUrlAcceptsOnlySafeHttpAndHttps() {
        assertTrue(isValidBrowserUrl("https://www.seattletimes.com/seattle-news/story"))
        assertTrue(isValidBrowserUrl("http://example.com/path?a=1#frag"))
        assertTrue(isValidBrowserUrl("  HTTPS://EXAMPLE.COM/article  "))
        assertFalse(isValidBrowserUrl(""))
        assertFalse(isValidBrowserUrl("   "))
        assertFalse(isValidBrowserUrl("javascript:alert(1)"))
        assertFalse(isValidBrowserUrl("file:///etc/passwd"))
        assertFalse(isValidBrowserUrl("content://com.example/provider/1"))
        assertFalse(isValidBrowserUrl("intent://example.com/#Intent;end"))
        assertFalse(isValidBrowserUrl("https:///no-host"))
        assertFalse(isValidBrowserUrl("https://example.com/a\nb"))
        assertFalse(isValidBrowserUrl("https://example.com/a b"))
    }

    @Test
    fun launchArticleInBrowserValidatesSchemeAndLaunchesActionView() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(context)
        shadowApp.clearNextStartedActivities()

        assertFalse(launchArticleInBrowser(context, "javascript:alert(1)"))
        assertNull(shadowApp.nextStartedActivity)

        assertTrue(launchArticleInBrowser(context, "https://www.seattletimes.com/seattle-news/ballard-rail"))
        val launched = shadowApp.nextStartedActivity
        assertNotNull(launched)
        assertEquals(Intent.ACTION_VIEW, launched.action)
        assertEquals("https://www.seattletimes.com/seattle-news/ballard-rail", launched.dataString)
    }
}
