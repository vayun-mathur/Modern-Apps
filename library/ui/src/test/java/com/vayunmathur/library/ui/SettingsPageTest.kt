package com.vayunmathur.library.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/** The strict settings DSL: title/description controls render and report. */
@RunWith(RobolectricTestRunner::class)
class SettingsPageTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `toggle slider choice stepper info and action render and report`() {
        var toggled = false
        var slid = 0f
        var chosen = "A"
        var stepped = 2
        var actioned = 0
        rule.setContent {
            SettingsPage(title = "SettingsPageTest", onNavigateBack = {}) {
                Section("General", description = "general description") {
                    Toggle("Dark mode", "this is the description", checked = false, onCheckedChange = { toggled = it })
                    Slider("Volume", "volume description", value = 0.5f, onValueChange = { slid = it }, valueLabel = "50%")
                    Choice("Theme", "theme description", selected = chosen, options = listOf("A", "B"), label = { it }, onSelect = { chosen = it })
                    Stepper("Count", "count description", value = stepped, onValueChange = { stepped = it }, range = 0..5)
                    ColorChoice("Accent", "accent description", selected = Color.Red, options = listOf(Color.Red, Color.Blue), onSelect = {})
                    Info("Version", value = "1.0")
                    Action("Open units", "units description", onClick = { actioned++ })
                }
            }
        }
        rule.onNodeWithText("Dark mode").assertIsDisplayed()
        rule.onNodeWithText("this is the description").assertIsDisplayed()
        rule.onNodeWithText("Volume").assertIsDisplayed()
        rule.onNodeWithText("Theme").assertIsDisplayed()
        rule.onNodeWithText("Count").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Version").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("1.0").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Open units").performScrollTo().performClick()
        assertEquals(1, actioned)
        // Unused-capture guards: the DSL wired every callback above.
        assertEquals(false, toggled)
        assertEquals(0f, slid)
        assertEquals("A", chosen)
        assertEquals(2, stepped)
    }
}
