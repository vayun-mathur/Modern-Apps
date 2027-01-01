package com.vayunmathur.appstore.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.platform.AppStoreViewModel
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Sources screen against the real ViewModel and stateless screen checks:
 * top bar + back button, source cards in [AppSource.PRIORITY] order with
 * concise human-readable descriptions (no raw repo URLs), and the auto-install row.
 */
@RunWith(RobolectricTestRunner::class)
class SourcesPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var vm: AppStoreViewModel

    @BeforeTest
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        vm = AppStoreViewModel(app, db)
    }

    // DB not closed: the ViewModel's background coroutines keep
    // collecting its flows (see the matching fix in the ViewModel
    // tests); the in-memory DB dies with the Robolectric sandbox.

    /** Waits for [text] to exist, idling the paused Robolectric main looper per poll: the first composition lands on it, and the compose rule's waits do not pump it. */
    private fun awaitNode(text: String) {
        rule.waitUntil(timeoutMillis = 15_000) {
            org.robolectric.Shadows
                .shadowOf(android.os.Looper.getMainLooper())
                .idle()
            rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun expectedTitle(source: AppSource): String =
        when (source) {
            AppSource.MODERN_APPS -> "Modern Apps"
            AppSource.PROPRIETARY -> "Proprietary"
            AppSource.WATCH_FACES -> "Watch Faces"
            AppSource.ACCRESCENT -> "Accrescent"
            AppSource.FDROID -> "F-Droid"
            AppSource.IZZY -> "IzzyOnDroid"
        }

    @Test
    fun `all source cards, auto install row, and back button render`() {
        var backed = 0
        rule.setContent { SourcesPage(viewModel = vm, onBack = { backed++ }) }
        awaitNode("Modern Apps")
        rule.onNodeWithText("Sources").assertIsDisplayed()
        rule.onNodeWithText("Modern Apps", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Automatically install updates", substring = true).assertIsDisplayed()
        // The F-Droid card sits below the scroll fold on the Robolectric
        // display (further down when a status line is showing): scroll it
        // into view, then require it to actually be displayed.
        rule.onNodeWithText("F-Droid", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("First-party apps built and signed by Modern Apps", substring = true).assertExists()
        rule
            .onNodeWithText(
                "Curated proprietary apps from static.maproj.org, plus on-demand downloads via api.maproj.org",
                substring = true,
            ).assertExists()
        rule.onNodeWithText("Developer-signed apps from our verified mirror", substring = true).assertExists()
        rule.onNodeWithText("Open-source reproducible builds from our verified mirror", substring = true).assertExists()
        rule.onNodeWithText("Community reproducible builds from our verified mirror", substring = true).assertExists()
        assertTrue(rule.onAllNodesWithText("Play Store (anonymous)", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("https://", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("github.com", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("play.google.com", substring = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        assertEquals(1, backed)
    }

    @Test
    fun `sources render in AppSource PRIORITY order without watch`() {
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 2000.dp)) {
                SourcesScreen(
                    enabledSources = AppSource.DEFAULT_ENABLED,
                    watchConnected = false,
                )
            }
        }
        val expected = AppSource.PRIORITY.filter { it != AppSource.WATCH_FACES }
        val tops =
            expected.map { source ->
                source to
                    rule
                        .onNodeWithText(expectedTitle(source))
                        .fetchSemanticsNode()
                        .boundsInRoot.top
            }
        for (i in 0 until tops.lastIndex) {
            val (first, firstTop) = tops[i]
            val (second, secondTop) = tops[i + 1]
            assertTrue(
                firstTop < secondTop,
                "Expected $first ($firstTop) above $second ($secondTop) per AppSource.PRIORITY",
            )
        }
    }

    @Test
    fun `sources render in AppSource PRIORITY order with watch connected`() {
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 2000.dp)) {
                SourcesScreen(
                    enabledSources = AppSource.DEFAULT_ENABLED,
                    watchConnected = true,
                )
            }
        }
        val tops =
            AppSource.PRIORITY.map { source ->
                source to
                    rule
                        .onNodeWithText(expectedTitle(source))
                        .fetchSemanticsNode()
                        .boundsInRoot.top
            }
        for (i in 0 until tops.lastIndex) {
            val (first, firstTop) = tops[i]
            val (second, secondTop) = tops[i + 1]
            assertTrue(
                firstTop < secondTop,
                "Expected $first ($firstTop) above $second ($secondTop) per AppSource.PRIORITY",
            )
        }
    }

    @Test
    fun `sources screen shows all disabled warning when only hidden watch faces source is enabled`() {
        rule.setContent {
            SourcesScreen(
                enabledSources = setOf(AppSource.WATCH_FACES),
                watchConnected = false,
            )
        }
        rule
            .onNodeWithText("All sources are off", substring = true)
            .assertIsDisplayed()
    }
}
