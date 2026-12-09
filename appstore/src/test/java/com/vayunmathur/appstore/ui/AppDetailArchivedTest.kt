package com.vayunmathur.appstore.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.InstalledInfo
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.AppDetailActions
import com.vayunmathur.appstore.platform.AppDetailUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Archived apps on the detail page: Restore replaces Open/Install. */
@RunWith(RobolectricTestRunner::class)
class AppDetailArchivedTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `archived app offers restore and says its data is kept`() {
        var restored: String? = null
        val actions = object : AppDetailActions {
            override fun restoreApp(packageName: String) {
                restored = packageName
            }
        }
        val state = AppDetailUiState(
            app = UnifiedApp(
                packageName = "com.example.app",
                source = AppSource.FDROID,
                name = "Example",
                versionCode = 2L,
            ),
            installedInfo = InstalledInfo(
                packageName = "com.example.app",
                name = "Example",
                versionName = null,
                versionCode = 2L,
                isArchived = true,
            ),
        )
        rule.setContent { AppDetailScreen(state = state, actions = actions) }

        rule.onNodeWithText("Restore").assertIsDisplayed()
        rule.onNodeWithText("Archived", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Restore").performClick()
        assertEquals("com.example.app", restored)
    }
}
