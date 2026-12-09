package com.vayunmathur.uniflix.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.library.ui.DynamicTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Arkose dialog HTML/validation helpers, plus a compose presence check that
 * deliberately uses an unsafe site key: the dialog then renders its error
 * state without ever constructing a WebView, so Robolectric (which has no
 * real WebView provider) cannot break it.
 */
@RunWith(RobolectricTestRunner::class)
class ArkoseChallengeDialogTest {

    @get:Rule val composeRule = createComposeRule()

    @Test fun html_containsArkoseScriptAndBridgeCallbacks() {
        val html = buildArkoseChallengeHtml(
            "abc123", "https://a4gds3vfh.hbomax.com/v2",
            blob = "ab+cd/ef==", language = "en-GB",
        )
        assertNotNull(html)
        assertTrue(html.contains("""src="https://a4gds3vfh.hbomax.com/v2/abc123/api.js""""), html)
        // Mirrors the official Max arkose.html: #CAPTCHA div (no button),
        // setupEnforcement callback, run() on ready, auto challenge.
        assertTrue(html.contains("""<div id="CAPTCHA"></div>"""), html)
        assertTrue(html.contains("""data-callback="setupEnforcement""""), html)
        assertTrue(html.contains("function setupEnforcement(myEnforcement)"), html)
        assertTrue(html.contains("myEnforcement.setConfig({"), html)
        assertTrue(html.contains("selector: '#CAPTCHA'"), html)
        assertTrue(html.contains("""data: {blob: "ab+cd/ef=="}"""), html)
        assertTrue(html.contains("""language: "en-GB""""), html)
        assertTrue(html.contains("myEnforcement.run()"), html)
        assertTrue(html.contains("ArkoseBridge.onToken(r.token)"), html)
        assertTrue(html.contains("r.error.error"), html)
        assertTrue(html.contains("ArkoseBridge.onError('Arkose challenge failed')"), html)
        assertTrue(html.contains("onSuppress"), html)
        assertTrue(html.contains("ArkoseBridge.onReady()"), html)
        assertTrue(html.contains("window.onerror"), html)
        kotlin.test.assertFalse(html.contains("arkose-verify"), html)
        kotlin.test.assertFalse(html.contains("ArkoseEnforcement"), html)
    }

    @Test fun html_differsPerBlob_soKeyedWebViewReloads() {
        // Regression input for the stale-page bug: a second challenge carries
        // a fresh blob, so the keyed AndroidView must be able to tell the two
        // challenges apart. The key/recreate behaviour itself is code-level
        // (key(siteKey, apiDomain, blob, language) + onRelease destroy) and
        // cannot be exercised under Robolectric's WebView stub.
        val first = buildArkoseChallengeHtml(
            "abc123", "https://a4gds3vfh.hbomax.com/v2", blob = "first-blob",
        )
        val second = buildArkoseChallengeHtml(
            "abc123", "https://a4gds3vfh.hbomax.com/v2", blob = "second-blob",
        )
        assertNotNull(first)
        assertNotNull(second)
        kotlin.test.assertNotEquals(first, second)
        assertTrue(first.contains("""blob: "first-blob""""), first)
        assertTrue(second.contains("""blob: "second-blob""""), second)
    }

    @Test fun html_defaultsBlobEmptyAndLanguageEnUs() {
        val html = buildArkoseChallengeHtml("abc123", "https://a4gds3vfh.hbomax.com/v2")
        assertNotNull(html)
        assertTrue(html.contains("""data: {blob: ""}"""), html)
        assertTrue(html.contains("""language: "en-US""""), html)
    }

    @Test fun jsStringLiteral_escapesQuotesBackslashAndScriptClose() {
        assertEquals("\"plain\"", jsStringLiteral("plain"))
        assertEquals("\"a\\\"b\"", jsStringLiteral("a\"b"))
        assertEquals("\"a\\\\b\"", jsStringLiteral("a\\b"))
        assertEquals("\"ab+cd/ef==\"", jsStringLiteral("ab+cd/ef=="))
        val escaped = jsStringLiteral("x</script><script>alert(1)</script>")
        kotlin.test.assertFalse(escaped.contains("</script>"), escaped)
        assertTrue(escaped.contains("\\u003C/script>"), escaped)
        assertEquals("\"a\\nb\"", jsStringLiteral("a\nb"))
    }

    @Test fun html_rejectsUnsafeServerValues() {
        assertNull(buildArkoseChallengeHtml("""a"b""", "https://h.example/v2"))
        assertNull(buildArkoseChallengeHtml("abc", "https://h.example/v2?x=1"))
        assertNull(buildArkoseChallengeHtml("a b", "https://h.example/v2"))
        assertNull(buildArkoseChallengeHtml("", "https://h.example/v2"))
        assertNull(buildArkoseChallengeHtml("abc", ""))
    }

    @Test fun baseUrl_isOriginWithTrailingSlash() {
        assertEquals(
            "https://a4gds3vfh.hbomax.com/",
            arkoseBaseUrl("https://a4gds3vfh.hbomax.com/v2"),
        )
    }

    @Test fun dialog_unsafeValuesShowErrorAndCancelDismisses() {
        var dismissed = false
        composeRule.setContent {
            DynamicTheme {
                ArkoseChallengeDialog(
                    siteKey = """bad"key""",
                    apiDomain = "https://a4gds3vfh.hbomax.com/v2",
                    onToken = {},
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeRule.onNodeWithText("Security check").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Max asked for a security check. Complete it to finish signing in.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed().performClick()
        assertTrue(dismissed)
    }
}
