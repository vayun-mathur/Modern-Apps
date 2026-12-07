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
        val html = buildArkoseChallengeHtml("abc123", "https://a4gds3vfh.hbomax.com/v2")
        assertNotNull(html)
        assertTrue(html.contains("""src="https://a4gds3vfh.hbomax.com/v2/abc123/api.js""""), html)
        assertTrue(html.contains("""data-callback="onArkoseLoad""""), html)
        // Canonical Arkose v2: the client calls the data-callback WITH the
        // enforcement object; there is no ArkoseEnforcement global and no
        // start() in selector mode (that mismatch was the white screen).
        assertTrue(html.contains("function onArkoseLoad(enforcement)"), html)
        assertTrue(html.contains("window.__arkoseEnforcement = enforcement"), html)
        assertTrue(html.contains("enforcement.setConfig({"), html)
        assertTrue(html.contains("selector: '#arkose-verify'"), html)
        assertTrue(html.contains("""<button id="arkose-verify" type="button">Continue</button>"""), html)
        assertTrue(html.contains("ArkoseBridge.onToken(r.token)"), html)
        assertTrue(html.contains("ArkoseBridge.onError(JSON.stringify(r))"), html)
        assertTrue(html.contains("ArkoseBridge.onReady()"), html)
        assertTrue(html.contains("window.onerror"), html)
        kotlin.test.assertFalse(html.contains("ArkoseEnforcement"), html)
        kotlin.test.assertFalse(html.contains(".start()"), html)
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
