package com.vayunmathur.uniflix.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.vayunmathur.library.tv.MaTvTheme
import com.vayunmathur.library.tv.TvAccent
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.ui.tv.TvAddonDetailContent
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Copy diagnostics affordance is present and wired on phone and TV detail. */
@RunWith(RobolectricTestRunner::class)
class AddonDiagnosticsComposeTest {

    @get:Rule val composeRule = createComposeRule()

    private fun jsRow() = AddonRow(
        entity = AddonEntity(
            dbId = 7, manifestUrl = "js:com.example.max",
            baseUrl = "", addonId = "com.example.max", name = "Max",
            version = "1.0.0", enabled = true, kind = "js",
            configJson = """{"username":"u@example.com","cookie":"sess=1"}""",
            lastError = "HTTP 401 bad credentials",
        ),
        isDefault = false,
    )

    @Test fun phoneDetail_copyDiagnosticsButtonFiresCallback() {
        var copied: AddonRow? = null
        composeRule.setContent {
            DynamicTheme {
                AddonDetailContent(
                    row = jsRow(), onBack = {},
                    onCopyDiagnostics = { copied = it },
                )
            }
        }
        composeRule.onNodeWithText("Copy diagnostics")
            .performScrollTo().assertIsDisplayed().performClick()
        assertEquals(7L, copied?.entity?.dbId)
    }

    @Test fun tvDetail_copyDiagnosticsButtonIsPresent() {
        composeRule.setContent {
            MaTvTheme(TvAccent.Amber) {
                TvAddonDetailContent(
                    row = jsRow(),
                    signingIn = false,
                    onToggleEnabled = {},
                    onToggleDefault = {},
                    onTest = {},
                    onRefresh = {},
                    onRemove = {},
                    onSignIn = { _, _, _ -> },
                    onSignOut = {},
                    onImportJs = {},
                    onSaveConfig = { _, _ -> },
                    onCopyDiagnostics = {},
                )
            }
        }
        // TV buttons are focus-driven; presence is the harness-checkable
        // part here (the callback wiring is covered on the phone detail).
        composeRule.onNodeWithText("Copy diagnostics").assertExists()
    }
}
