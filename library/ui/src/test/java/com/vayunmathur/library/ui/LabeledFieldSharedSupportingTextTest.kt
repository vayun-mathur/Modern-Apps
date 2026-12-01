package com.vayunmathur.library.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test

/**
 * Regression: the shared-text branch of [LabeledTextField] must honour
 * `supportingText` (and the error semantics tied to it) exactly like the
 * plain branch does.
 */
@RunWith(RobolectricTestRunner::class)
class LabeledFieldSharedSupportingTextTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun sharedTextFieldShowsSupportingText() {
        rule.setContent {
            LabeledTextField(
                value = "bad",
                onValueChange = {},
                label = "Field",
                supportingText = "A helpful hint",
                sharedTextKey = "shared-supporting-key",
            )
        }
        rule.onNodeWithText("A helpful hint").assertIsDisplayed()
    }

    @Test
    fun sharedTextFieldAssociatesErrorWhenErrorWithSupportingText() {
        rule.setContent {
            LabeledTextField(
                value = "bad",
                onValueChange = {},
                label = "Field",
                isError = true,
                supportingText = "Must not be empty",
                sharedTextKey = "shared-error-key",
            )
        }
        rule.onNodeWithText("Must not be empty").assertIsDisplayed()
        rule
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Must not be empty"))
    }
}
