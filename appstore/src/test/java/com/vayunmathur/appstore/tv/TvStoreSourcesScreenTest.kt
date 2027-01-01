package com.vayunmathur.appstore.tv
import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.platform.TvStoreViewModel
import com.vayunmathur.appstore.ui.tv.TvStoreSources
import com.vayunmathur.appstore.ui.tv.TvStoreSourcesScreen
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * TV sources screen: every source row in phone order, the all-disabled
 * warning, and the wrapper wiring to the real ViewModel.
 */
@RunWith(RobolectricTestRunner::class)
class TvStoreSourcesScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private fun exists(text: String) =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `default sources render every row`() {
        rule.setContent {
            TvStoreSourcesScreen(
                enabledSources = AppSource.DEFAULT_ENABLED,
                autoInstallUpdates = false,
            )
        }
        rule.onNodeWithText("Sources").assertIsDisplayed()
        // The TV grid is lazy: only the first rows are composed.
        assertTrue(exists("Modern Apps"))
        assertTrue(exists("Automatically install updates"))
    }

    @Test
    fun `no sources enabled shows the warning`() {
        rule.setContent {
            TvStoreSourcesScreen(enabledSources = emptySet(), autoInstallUpdates = true)
        }
        assertTrue(exists("All sources are off"))
        assertTrue(exists("Modern Apps"))
    }

    @Test
    fun `only watch faces in enabled set still shows all sources off on tv`() {
        rule.setContent {
            TvStoreSourcesScreen(
                enabledSources = setOf(AppSource.WATCH_FACES),
                autoInstallUpdates = false,
            )
        }
        assertTrue(exists("All sources are off"))
    }

    @Test
    fun `all sources enabled renders without the warning`() {
        rule.setContent {
            TvStoreSourcesScreen(
                enabledSources = AppSource.entries.toSet(),
                autoInstallUpdates = false,
            )
        }
        assertTrue(exists("Modern Apps"))
        assertTrue(!exists("All sources are off"))
    }

    @Test
    fun `wrapper reads the view model flows`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        // Not closed: the ViewModel's scope keeps collecting DB flows, and
        // closing under it surfaces as a background failure in a later test.
        // The in-memory DB dies with the Robolectric sandbox.
        val vm = TvStoreViewModel(app, db)
        rule.setContent { TvStoreSources(viewModel = vm) }
        rule.onNodeWithText("Sources").assertIsDisplayed()
        assertTrue(exists("Modern Apps"))
    }

    @Test
    fun `tv sources render in AppSource PRIORITY order`() {
        rule.setContent {
            Box(Modifier.requiredSize(1200.dp, 2400.dp)) {
                TvStoreSourcesScreen(
                    enabledSources = AppSource.DEFAULT_ENABLED,
                    autoInstallUpdates = false,
                )
            }
        }
        val expected = AppSource.PRIORITY.filter { it != AppSource.WATCH_FACES }
        val tops =
            expected.map { source ->
                val title =
                    when (source) {
                        AppSource.MODERN_APPS -> "Modern Apps"
                        AppSource.PROPRIETARY -> "Proprietary"
                        AppSource.ACCRESCENT -> "Accrescent"
                        AppSource.FDROID -> "F-Droid"
                        AppSource.IZZY -> "IzzyOnDroid"
                        AppSource.WATCH_FACES -> error("WATCH_FACES excluded on TV")
                    }
                source to
                    rule
                        .onNodeWithText(title)
                        .fetchSemanticsNode()
                        .boundsInRoot.top
            }
        for (i in 0 until tops.lastIndex) {
            val (first, firstTop) = tops[i]
            val (second, secondTop) = tops[i + 1]
            assertTrue(
                firstTop < secondTop,
                "Expected TV source $first ($firstTop) above $second ($secondTop) per AppSource.PRIORITY",
            )
        }
        assertTrue(exists("First-party apps built and signed by Modern Apps"))
        assertTrue(
            exists("Curated proprietary apps from static.maproj.org, plus on-demand downloads via api.maproj.org"),
        )
        assertTrue(exists("Developer-signed apps from our verified mirror"))
        assertTrue(exists("Open-source reproducible builds from our verified mirror"))
        assertTrue(exists("Community reproducible builds from our verified mirror"))
        assertFalse(exists("Play Store (anonymous)"))
        assertFalse(exists("https://"))
        assertFalse(exists("github.com"))
        assertFalse(exists("play.google.com"))
    }
}
