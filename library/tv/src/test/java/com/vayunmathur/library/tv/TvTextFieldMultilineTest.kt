package com.vayunmathur.library.tv

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Multiline opt-in for [TvTextField]; defaults and passwords stay single-line. */
@RunWith(RobolectricTestRunner::class)
class TvTextFieldMultilineTest {

    @get:Rule val rule = createComposeRule()

    private fun editableTexts(): List<String> =
        rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().map { node ->
            node.config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        }

    private fun editableHeights(): List<Float> =
        rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().map { it.boundsInRoot.height }

    @Test fun `multiline renders all lines, keeps newlines and grows taller`() {
        rule.setContent {
            MaTvTheme(Color.Blue) {
                Column {
                    TvTextField(
                        value = "{\n\"appKey\": \"abc\",\n\"configUrl\": \"https://example.com\"\n}",
                        onValueChange = {},
                        placeholder = "Settings",
                        singleLine = false,
                        minLines = 3,
                        maxLines = 6,
                    )
                    TvTextField(value = "one line", onValueChange = {}, placeholder = "Name")
                }
            }
        }
        rule.onNodeWithText("\"appKey\": \"abc\",", substring = true).assertExists()
        rule.onNodeWithText("\"configUrl\": \"https://example.com\"", substring = true).assertExists()
        assertTrue(editableTexts().first().contains('\n'), "multiline value lost its newlines")
        val heights = editableHeights()
        assertEquals(2, heights.size)
        assertTrue(heights[0] > heights[1], "multiline ${heights[0]} should exceed single-line ${heights[1]}")
    }

    @Test fun `default field stays single-line height`() {
        rule.setContent {
            MaTvTheme(Color.Blue) {
                Column {
                    TvTextField(
                        value = "alpha\nbeta\ngamma",
                        onValueChange = {},
                        placeholder = "Multi",
                        singleLine = false,
                        minLines = 3,
                        maxLines = 6,
                    )
                    TvTextField(value = "alpha beta gamma", onValueChange = {}, placeholder = "Default")
                }
            }
        }
        val heights = editableHeights()
        assertEquals(2, heights.size)
        assertTrue(heights[1] < heights[0], "default ${heights[1]} should stay below multiline ${heights[0]}")
    }

    @Test fun `password stays single-line masked even when multiline requested`() {
        rule.setContent {
            MaTvTheme(Color.Blue) {
                Column {
                    TvTextField(
                        value = "{\n\"k\": \"v\"\n}",
                        onValueChange = {},
                        placeholder = "Settings",
                        singleLine = false,
                        minLines = 4,
                        maxLines = 8,
                    )
                    TvTextField(
                        value = "hunter2",
                        onValueChange = {},
                        placeholder = "Password",
                        singleLine = false,
                        minLines = 4,
                        maxLines = 8,
                        keyboardType = KeyboardType.Password,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            }
        }
        val nodes = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
        assertEquals(2, nodes.size)
        val passwordNode = nodes[1]
        assertEquals(
            "•••••••",
            passwordNode.config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text,
        )
        assertTrue(
            passwordNode.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Password),
        )
        assertTrue(
            passwordNode.boundsInRoot.height < nodes[0].boundsInRoot.height,
            "password ${passwordNode.boundsInRoot.height} must not grow to multiline height",
        )
    }
}
