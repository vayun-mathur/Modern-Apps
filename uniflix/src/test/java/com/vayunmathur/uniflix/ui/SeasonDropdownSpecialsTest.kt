package com.vayunmathur.uniflix.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.uniflix.domain.SeasonSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** C6: season 0 (Specials) appears in the phone season selector. */
@RunWith(RobolectricTestRunner::class)
class SeasonDropdownSpecialsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun specialsSeason_isSelectable() {
        var selected: Int? = null
        composeRule.setContent {
            DynamicTheme {
                SeasonDropdown(
                    seasons = listOf(
                        SeasonSummary(0, "Specials", 1),
                        SeasonSummary(1, "Season 1", 2),
                    ),
                    selectedSeason = 1,
                    onSelect = { selected = it },
                )
            }
        }
        composeRule.onNodeWithText("Season 1 · 2 episodes").performClick()
        composeRule.onNodeWithText("Specials · 1 episodes").performClick()
        assertEquals(0, selected)
    }
}
