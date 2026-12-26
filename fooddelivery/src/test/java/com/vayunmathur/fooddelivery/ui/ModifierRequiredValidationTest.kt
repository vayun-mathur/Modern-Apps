package com.vayunmathur.fooddelivery.ui

import com.vayunmathur.fooddelivery.ui.dialogs.ModifierDialog
import android.app.Application
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.Modifier
import com.vayunmathur.fooddelivery.data.ModifierGroup
import com.vayunmathur.fooddelivery.data.SelectedModifier
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression: a required modifier group must block confirming the item even
 * when the server sends minSelections = 0 for it (the model default). The
 * assistant-side cart validation already treats required as at least one
 * selection (see FoodAssistantBackend.selectModifiers); the dialog allowed
 * zero, so a $9.99 Burger could be added with no pick from its Required
 * "Size" group.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ModifierRequiredValidationTest {
    @get:Rule val rule = createComposeRule()

    private fun burgerWithRequiredSize(minSelections: Int) = MenuItem(
        id = 10,
        name = "Burger",
        price = 999,
        modifierGroups = listOf(
            ModifierGroup(
                id = 1,
                name = "Size",
                required = true,
                minSelections = minSelections,
                maxSelections = 1,
                modifiers = listOf(Modifier(id = 100, name = "Large", price = 300)),
            ),
        ),
    )

    @Test fun requiredGroupWithZeroMinStillNeedsOneSelection() {
        var confirmed: List<SelectedModifier>? = null
        rule.setContent {
            ModifierDialog(
                item = burgerWithRequiredSize(minSelections = 0),
                onDismiss = {},
                onConfirm = { confirmed = it },
            )
        }
        // No selection yet: "Add $9.99" must be disabled despite minSelections = 0.
        rule.onNodeWithText("Add $9.99").assertIsNotEnabled()
        rule.onNode(isSelectable()).performClick()
        rule.onNodeWithText("Add $12.99").assertIsEnabled()
        rule.onNodeWithText("Add $12.99").performClick()
        assertEquals(listOf(100), confirmed?.map { it.modifierId })
        assertEquals(listOf(1), confirmed?.map { it.modifierGroupId })
    }

    @Test fun multiSelectModifierToggleRecomputesPriceImmediately() {
        var confirmed: List<SelectedModifier>? = null
        val item = MenuItem(
            id = 11,
            name = "Burger",
            price = 999,
            modifierGroups = listOf(
                ModifierGroup(
                    id = 2,
                    name = "Extras",
                    required = false,
                    minSelections = 0,
                    maxSelections = 2,
                    modifiers = listOf(
                        Modifier(id = 201, name = "Extra Cheese", price = 100),
                        Modifier(id = 202, name = "Bacon", price = 200),
                    ),
                ),
            ),
        )
        rule.setContent {
            ModifierDialog(
                item = item,
                onDismiss = {},
                onConfirm = { confirmed = it },
            )
        }
        rule.onNodeWithText("Add $9.99").assertIsEnabled()
        rule.onNodeWithText("Extra Cheese").performClick()
        rule.onNodeWithText("Add $10.99").assertIsEnabled()
        rule.onNodeWithText("Bacon").performClick()
        rule.onNodeWithText("Add $12.99").performClick()
        assertEquals(listOf(201, 202), confirmed?.map { it.modifierId })
    }
}
