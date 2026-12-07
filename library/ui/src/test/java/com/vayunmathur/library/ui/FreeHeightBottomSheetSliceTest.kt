package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression: a header-less sheet (FindFamily's family list passes no
 * `sheetHeader`) must still be placed at its peek. The placement gate used
 * to read content height from `onSizeChanged`, which only fires once the
 * sheet is placed — so a header-less sheet never placed, never reported a
 * size, and stayed invisible forever (only the nav gesture pill showed).
 */
@RunWith(RobolectricTestRunner::class)
class FreeHeightBottomSheetSliceTest {

    @get:Rule val rule = createComposeRule()

    @Test fun headerLessSheetRendersContentAtPeek() {
        rule.setContent {
            MaterialTheme {
                FreeHeightBottomSheetScaffold(
                    sheetPeekHeight = 200.dp,
                    sheetContent = { Text("Maya Chen") },
                ) { _ ->
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        rule.onNodeWithText("Maya Chen").assertIsDisplayed()
    }

    @Test fun headerLessSheetRendersSwappedContent() {
        rule.setContent {
            MaterialTheme {
                FreeHeightBottomSheetScaffold(
                    sheetPeekHeight = 200.dp,
                    contentKey = "person-1",
                    sheetContent = { Text("Ravi Patel") },
                ) { _ ->
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        rule.onNodeWithText("Ravi Patel").assertIsDisplayed()
    }
}
