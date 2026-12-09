package com.vayunmathur.uniflix.ui.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import com.vayunmathur.library.tv.MaTvTheme
import com.vayunmathur.library.tv.TvAccent
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.platform.AddonRow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * TV addon detail sign-in: the Sign-in button must hold D-pad focus for the
 * whole login. It stays focusable while `signingIn` (clicks ignored), so
 * focus does not vanish when sign-in starts.
 */
@RunWith(RobolectricTestRunner::class)
class TvAddonDetailSigningInFocusTest {

    @get:Rule val rule = createComposeRule()

    private fun jsRow() = AddonRow(
        entity = AddonEntity(
            dbId = 9,
            manifestUrl = "js:com.vayunmathur.uniflix.max",
            baseUrl = "",
            addonId = "com.vayunmathur.uniflix.max",
            name = "Max",
            version = "0.2.0",
            kind = "js",
            configJson = """{"username":"viewer@example.com"}""",
        ),
        isDefault = false,
    )

    @Test fun `sign-in button keeps focus and ignores clicks while signing in`() {
        var signingIn by mutableStateOf(false)
        var signInCalls = 0
        rule.setContent {
            MaTvTheme(TvAccent.Amber) {
                TvAddonDetailContent(
                    row = jsRow(),
                    signingIn = signingIn,
                    onToggleEnabled = {},
                    onToggleDefault = {},
                    onTest = {},
                    onRefresh = {},
                    onRemove = {},
                    onSignIn = { _, _, _ -> signInCalls++ },
                    onSignOut = {},
                    onImportJs = {},
                    onSaveConfig = { _, _ -> },
                    initialPassword = "fixture-password",
                )
            }
        }
        rule.waitForIdle()

        val signInNode = rule.onNode(hasText("Sign in") and hasClickAction())
        signInNode.performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        signInNode.assertIsFocused()

        // Sign-in starts, as AddonsViewModel sets signingInDbId: the button
        // relabels but must keep the focus it already holds.
        signingIn = true
        rule.waitForIdle()
        val busyNode = rule.onNode(hasText("Signing in", substring = true) and hasClickAction())
        busyNode.assertIsFocused()

        // Clicks while busy are ignored, not a second login.
        busyNode.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(0, signInCalls)
        busyNode.assertIsFocused()
    }
}
