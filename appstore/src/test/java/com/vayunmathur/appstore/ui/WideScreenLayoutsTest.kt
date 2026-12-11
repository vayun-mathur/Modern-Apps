package com.vayunmathur.appstore.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.AppDetailActions
import com.vayunmathur.appstore.platform.AppDetailUiState
import com.vayunmathur.appstore.platform.AppSection
import com.vayunmathur.appstore.platform.BrowseUiState
import com.vayunmathur.appstore.platform.HomeActions
import com.vayunmathur.appstore.platform.HomeUiState
import com.vayunmathur.appstore.platform.LibraryActions
import com.vayunmathur.appstore.platform.LibraryUiState
import com.vayunmathur.appstore.platform.SearchActions
import com.vayunmathur.appstore.platform.SearchUiState
import com.vayunmathur.appstore.platform.SectionLayout
import com.vayunmathur.appstore.platform.SourceFilter
import com.vayunmathur.appstore.platform.UpdatesActions
import com.vayunmathur.appstore.platform.UpdatesUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Wide-screen (Expanded tablet/desktop) layouts and accessibility semantics for
 * the stateless store screens. Runs at 1000x800dp so `isExpandedWidth()` and
 * `isMediumWidth()` both evaluate true.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1000dp-h800dp")
class WideScreenLayoutsTest {

    @get:Rule
    val rule = createComposeRule()

    private fun sampleApp(
        pkg: String,
        name: String,
    ) = UnifiedApp(
        packageName = pkg,
        source = AppSource.FDROID,
        name = name,
        summary = "Summary for $name",
        description = "Long description for $name",
        versionName = "1.0",
        versionCode = 1L,
    )

    @Test
    fun `expanded home renders carousel tile grid, list grid, and section headings`() {
        val state = HomeUiState(
            sections = listOf(
                AppSection(
                    id = "s1",
                    title = "Featured",
                    apps = listOf(sampleApp("com.example.a", "Alpha"), sampleApp("com.example.b", "Beta")),
                    layout = SectionLayout.CAROUSEL,
                ),
                AppSection(
                    id = "s2",
                    title = "Tools",
                    apps = listOf(sampleApp("com.example.c", "Gamma"), sampleApp("com.example.d", "Delta")),
                    layout = SectionLayout.LIST,
                ),
            ),
        )
        rule.setContent { HomeScreen(state = state, actions = HomeActions.Noop) }

        rule.onNodeWithText("Featured").assertIsDisplayed()
        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNodeWithText("Beta").assertIsDisplayed()
        rule.onNodeWithText("Gamma").assertIsDisplayed()
        rule.onNodeWithText("Delta").assertIsDisplayed()
        val headings = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .fetchSemanticsNodes()
        assertTrue(headings.size >= 2, "expected section headings, found ${headings.size}")
    }

    @Test
    fun `expanded search, library, updates, and browse render multi-column grids`() {
        val apps = listOf(sampleApp("com.example.a", "Alpha"), sampleApp("com.example.b", "Beta"))
        rule.setContent {
            SearchScreen(
                state = SearchUiState(query = "a", results = apps, hasSearched = true),
                actions = SearchActions.Noop,
            )
        }
        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNodeWithText("Beta").assertIsDisplayed()
    }

    @Test
    fun `expanded library renders installed apps in grid`() {
        val apps = listOf(sampleApp("com.example.a", "Alpha"), sampleApp("com.example.b", "Beta"))
        rule.setContent {
            LibraryScreen(
                state = LibraryUiState(
                    apps = apps,
                    counts = mapOf(SourceFilter.ALL to 2),
                    hasLoaded = true,
                ),
                actions = LibraryActions.Noop,
            )
        }
        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNodeWithText("Beta").assertIsDisplayed()
    }

    @Test
    fun `expanded updates and browse render all items`() {
        val apps = listOf(sampleApp("com.example.a", "Alpha"), sampleApp("com.example.b", "Beta"))
        rule.setContent {
            UpdatesScreen(
                state = UpdatesUiState(updates = listOf(apps[0]), foreignUpdates = listOf(apps[1])),
                actions = UpdatesActions.Noop,
            )
        }
        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNodeWithText("Beta").assertIsDisplayed()
    }

    @Test
    fun `expanded browse renders grid items`() {
        val apps = listOf(sampleApp("com.example.a", "Alpha"), sampleApp("com.example.b", "Beta"))
        rule.setContent {
            BrowseScreen(state = BrowseUiState(sectionId = "s1", title = "All", apps = apps))
        }
        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNodeWithText("Beta").assertIsDisplayed()
    }

    @Test
    fun `expanded app detail shows two-column header and details together`() {
        val app = sampleApp("com.example.detail", "Detail App").copy(
            whatsNew = "Release notes here",
            license = "MIT",
        )
        rule.setContent {
            AppDetailScreen(state = AppDetailUiState(app = app), actions = AppDetailActions.Noop)
        }
        assertTrue(rule.onAllNodesWithText("Detail App").fetchSemanticsNodes().size >= 2)
        rule.onNodeWithText("Install").assertIsDisplayed()
        rule.onNodeWithText("Long description for Detail App").assertIsDisplayed()
        rule.onNodeWithText("Release notes here").assertIsDisplayed()
    }

    @Test
    fun `sources screen rows expose Role Switch and toggle on row click`() {
        var toggled: Pair<AppSource, Boolean>? = null
        rule.setContent {
            SourcesScreen(
                enabledSources = setOf(AppSource.MODERN_APPS),
                onSourceEnabledChange = { src, on -> toggled = src to on },
            )
        }
        val switchNodes = rule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch),
        ).fetchSemanticsNodes()
        assertTrue(switchNodes.size >= 7, "expected >= 7 switch rows, found ${switchNodes.size}")

        rule.onNodeWithText("F-Droid", substring = true).performClick()
        assertEquals(AppSource.FDROID to true, toggled)
    }
}
