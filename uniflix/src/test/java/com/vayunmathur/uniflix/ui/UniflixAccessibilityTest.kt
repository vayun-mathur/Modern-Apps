package com.vayunmathur.uniflix.ui

import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.ui.tv.TvAddonCard
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Accessibility semantics for the provider (addon) flows. */
@RunWith(RobolectricTestRunner::class)
class UniflixAccessibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun jsRow(config: String = """{"username":"u@example.com"}""", lastError: String? = null) =
        AddonRow(
            entity = AddonEntity(
                dbId = 7, manifestUrl = "js:com.vayunmathur.uniflix.max",
                baseUrl = "", addonId = "com.vayunmathur.uniflix.max", name = "Max",
                version = "1.0.0", enabled = true, kind = "js",
                configJson = config, lastError = lastError,
            ),
            isDefault = false,
        )

    @Test fun signInFieldsHaveAutofillContentTypes() {
        composeRule.setContent {
            DynamicTheme { AddonDetailContent(row = jsRow(), onBack = {}) }
        }
        composeRule.onNodeWithText("Username or email")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentType, ContentType.Username))
        composeRule.onNodeWithText("Password")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentType, ContentType.Password))
    }

    @Test fun lastErrorBannerIsLiveRegion() {
        composeRule.setContent {
            DynamicTheme {
                AddonDetailContent(row = jsRow(lastError = "HTTP 401 bad credentials"), onBack = {})
            }
        }
        composeRule.onNodeWithText("HTTP 401 bad credentials")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion, LiveRegionMode.Polite,
                ),
            )
    }

    @Test fun iconOnlyButtonsHaveContextualDescriptions() {
        composeRule.setContent {
            DynamicTheme {
                AddonCard(
                    row = jsRow().copy(isDefault = true),
                    onToggle = {}, onSetDefault = {}, onClearDefault = {},
                    onMoveUp = {}, onMoveDown = {}, onRemove = {},
                    onRefresh = {}, onOpenDetail = {},
                )
            }
        }
        composeRule.onNode(hasContentDescription("Clear default addon")).assertExists()
        composeRule.onNode(hasContentDescription("Move Max up")).assertExists()
        composeRule.onNode(hasContentDescription("Move Max down")).assertExists()
        composeRule.onNode(hasContentDescription("Refresh Max")).assertExists()
        composeRule.onNode(hasContentDescription("Remove Max")).assertExists()
    }

    @Test fun tvCardDistinguishesSignedOutWithText() {
        composeRule.setContent {
            DynamicTheme { TvAddonCard(row = jsRow(), onOpenDetail = {}) }
        }
        composeRule.onNodeWithText("Not signed in").assertExists()
    }

    @Test fun longErrorIsFullyPresentInBanner() {
        val longError = "E".repeat(280)
        composeRule.setContent {
            DynamicTheme {
                AddonDetailContent(row = jsRow(lastError = longError), onBack = {})
            }
        }
        composeRule.onNodeWithText(longError).assertExists()
    }

    @Test fun configFieldHasLabel() {
        composeRule.setContent {
            DynamicTheme { AddonDetailContent(row = jsRow(), onBack = {}) }
        }
        composeRule.onNodeWithText("Settings JSON").assertExists()
    }
}
