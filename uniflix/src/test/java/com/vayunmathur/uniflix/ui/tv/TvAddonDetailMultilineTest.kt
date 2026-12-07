package com.vayunmathur.uniflix.ui.tv

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.vayunmathur.library.tv.MaTvTheme
import com.vayunmathur.library.tv.TvAccent
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.platform.AddonRow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** TV addon detail: settings JSON is multiline; the password stays masked single-line. */
@RunWith(RobolectricTestRunner::class)
class TvAddonDetailMultilineTest {

    @get:Rule val rule = createComposeRule()

    private val prettyConfig = "{\n" +
        "\"username\": \"viewer@example.com\",\n" +
        "\"appKey\": \"fixture-app-key\",\n" +
        "\"appId\": \"fixture-app-id\",\n" +
        "\"appKeyVersion\": \"1\",\n" +
        "\"configUrl\": \"https://example.com/disney-config\"\n" +
        "}"

    private fun jsRow() = AddonRow(
        entity = AddonEntity(
            dbId = 7,
            manifestUrl = "js:com.vayunmathur.uniflix.disneyplus",
            baseUrl = "",
            addonId = "com.vayunmathur.uniflix.disneyplus",
            name = "Disney+",
            version = "0.2.0",
            kind = "js",
            configJson = prettyConfig,
        ),
        isDefault = false,
    )

    private fun render() {
        rule.setContent {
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
                    initialPassword = "hunter2",
                )
            }
        }
        rule.waitForIdle()
    }

    @Test fun `settings field shows whole multiline config json`() {
        render()
        rule.onNodeWithText("\"appKey\": \"fixture-app-key\"", substring = true).assertExists()
        rule.onNodeWithText("\"configUrl\": \"https://example.com/disney-config\"", substring = true)
            .assertExists()
        val editables = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
        val settings = editables.single { node ->
            node.config[androidx.compose.ui.semantics.SemanticsProperties.EditableText]
                .text.contains("configUrl")
        }
        assertTrue(
            settings.config[androidx.compose.ui.semantics.SemanticsProperties.EditableText]
                .text.contains('\n'),
            "settings JSON must retain its lines",
        )
        // Height growth for multiline is asserted in :library:tv; here the
        // field sits below the scroll fold, so its semantics (above) are the
        // observable contract.
        rule.onNodeWithText("Save settings").assertExists()
    }

    @Test fun `password field remains masked and single-line next to multiline settings`() {
        render()
        val editables = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
        val password = editables.single { node ->
            node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Password)
        }
        assertEquals(
            "•••••••",
            password.config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text,
        )
        // Single-line height for a masked field is asserted in :library:tv
        // (password forced single-line); here the masked value itself and
        // the absence of any line break are the observable contract.
        assertTrue(
            !password.config[androidx.compose.ui.semantics.SemanticsProperties.EditableText]
                .text.contains('\n'),
        )
    }
}
