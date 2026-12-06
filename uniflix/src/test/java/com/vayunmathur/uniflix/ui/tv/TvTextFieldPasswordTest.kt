package com.vayunmathur.uniflix.ui.tv

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.vayunmathur.library.tv.TvTextField
import com.vayunmathur.library.ui.DynamicTheme
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The TV password field must mask its value, like the phone field does. */
@RunWith(RobolectricTestRunner::class)
class TvTextFieldPasswordTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test fun passwordFieldMasksValue() {
        composeRule.setContent {
            DynamicTheme {
                TvTextField(
                    value = "hunter2",
                    onValueChange = {},
                    placeholder = "Password",
                    keyboardType = KeyboardType.Password,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        }
        // Semantics keep the raw value as editable text for input, so check
        // the displayed (transformed) text: U+2022 bullets, marked Password.
        val node = composeRule.onNode(
            androidx.compose.ui.test.hasSetTextAction(),
        ).fetchSemanticsNode()
        val displayed = node.config[
            androidx.compose.ui.semantics.SemanticsProperties.EditableText
        ].text
        kotlin.test.assertEquals("•••••••", displayed)
        kotlin.test.assertTrue(
            node.config.contains(
                androidx.compose.ui.semantics.SemanticsProperties.Password,
            ),
        )
    }

    @Test fun plainFieldShowsValueUnmasked() {
        composeRule.setContent {
            DynamicTheme {
                TvTextField(
                    value = "viewer@example.com",
                    onValueChange = {},
                    placeholder = "Username or email",
                )
            }
        }
        composeRule.onNodeWithText("viewer@example.com").assertIsDisplayed()
    }
}
