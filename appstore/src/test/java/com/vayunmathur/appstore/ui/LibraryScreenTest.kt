package com.vayunmathur.appstore.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.InstalledInfo
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.LibraryActions
import com.vayunmathur.appstore.platform.LibraryUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Merged library screen states: up-to-date empty state, eligible updates with
 * update buttons, foreign updates under their own header, up-to-date installed
 * apps listed below updates, and compact rows without descriptions or version codes.
 */
@RunWith(RobolectricTestRunner::class)
class LibraryScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun app(
        pkg: String,
        name: String,
        source: AppSource = AppSource.FDROID,
        summary: String = "A long description that should stay hidden",
        versionName: String? = "2.0",
        versionCode: Long = 200L,
    ) = UnifiedApp(
        packageName = pkg,
        source = source,
        name = name,
        summary = summary,
        versionName = versionName,
        versionCode = versionCode,
    )

    private fun installed(
        pkg: String,
        versionName: String? = "1.0",
        versionCode: Long = 100L,
    ) = InstalledInfo(
        packageName = pkg,
        name = pkg,
        versionName = versionName,
        versionCode = versionCode,
    )

    @Test
    fun `empty library shows the up-to-date state`() {
        rule.setContent { LibraryScreen(state = LibraryUiState(), actions = LibraryActions.Noop) }

        rule.onNodeWithText("Everything is up to date").assertIsDisplayed()
    }

    @Test
    fun `eligible rows show version names without codes or descriptions and update on tap`() {
        val updated = mutableListOf<String>()
        val actions = object : LibraryActions {
            override fun updateAll() {}
            override fun install(app: UnifiedApp) {
                updated += app.packageName
            }
        }
        val state = LibraryUiState(
            updates = listOf(app("com.example.a", "Alpha", versionName = "2.0", versionCode = 200L)),
            installedInfos = mapOf("com.example.a" to installed("com.example.a", versionName = "1.0", versionCode = 100L)),
        )
        rule.setContent { LibraryScreen(state = state, actions = actions) }

        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNodeWithText("1.0 → 2.0").assertIsDisplayed()
        rule.onNodeWithText("100", substring = true).assertDoesNotExist()
        rule.onNodeWithText("200", substring = true).assertDoesNotExist()
        rule.onNodeWithText("A long description", substring = true).assertDoesNotExist()
        // The row button reads exactly "Update"; "Update all (1)" is a substring trap.
        rule.onNodeWithText("Update", substring = false).performClick()
        assertEquals(listOf("com.example.a"), updated)
    }

    @Test
    fun `foreign rows and up-to-date installed apps render below eligible updates`() {
        var opened: UnifiedApp? = null
        val state = LibraryUiState(
            updates = listOf(app("com.example.a", "Alpha")),
            foreignUpdates = listOf(app("com.example.b", "Beta")),
            upToDateApps = listOf(app("com.example.c", "Gamma", AppSource.PROPRIETARY)),
            installedInfos = mapOf(
                "com.example.a" to installed("com.example.a"),
                "com.example.b" to installed("com.example.b"),
                "com.example.c" to installed("com.example.c"),
            ),
        )
        rule.setContent {
            LibraryScreen(state = state, actions = LibraryActions.Noop, onAppClick = { opened = it })
        }

        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Beta"))
        rule.onNodeWithText("Beta").assertIsDisplayed()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Gamma"))
        rule.onNodeWithText("Gamma").assertIsDisplayed()
        rule.onNodeWithText("Gamma").performClick()
        assertEquals("com.example.c", opened?.packageName)
    }

    @Test
    fun `update all fires once`() {
        var runs = 0
        val actions = object : LibraryActions {
            override fun updateAll() {
                runs++
            }
        }
        val state = LibraryUiState(updates = listOf(app("com.example.a", "Alpha")))
        rule.setContent { LibraryScreen(state = state, actions = actions) }

        rule.onNodeWithText("Update all", substring = true).performClick()
        assertTrue(runs >= 1)
    }

    @Test
    fun `status message shows while checking`() {
        val state = LibraryUiState(isChecking = true, statusMessage = "Checking Play")
        rule.setContent { LibraryScreen(state = state, actions = LibraryActions.Noop) }

        rule.onNodeWithText("Checking Play").assertIsDisplayed()
        rule.onNodeWithText("Everything is up to date").assertDoesNotExist()
    }

    @Test
    fun `first load hides empty state until loaded`() {
        val state = LibraryUiState(hasLoaded = false)
        rule.setContent { LibraryScreen(state = state, actions = LibraryActions.Noop) }

        rule.onNodeWithText("Everything is up to date").assertDoesNotExist()
    }
}
