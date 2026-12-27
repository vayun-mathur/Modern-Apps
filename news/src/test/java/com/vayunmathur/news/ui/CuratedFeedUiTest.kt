package com.vayunmathur.news.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.news.domain.CuratedFeed
import com.vayunmathur.news.ui.dialogs.CuratedFeedEditorDialog
import com.vayunmathur.news.ui.dialogs.DeleteCuratedFeedDialog
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compose unit tests for CuratedFeedEditorDialog, DeleteCuratedFeedDialog, and FeedContent curated controls. */
@RunWith(RobolectricTestRunner::class)
class CuratedFeedUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun editorDialog_validatesLiveShowsMatchCountAndQuickInserts() {
        var savedName: String? = null
        var savedQuery: String? = null
        var dismissed = 0
        rule.setContent {
            DynamicTheme {
                CuratedFeedEditorDialog(
                    existing = null,
                    suggestedSources = listOf("BBC News", "TechCrunch"),
                    suggestedTopics = listOf("technology", "science"),
                    countMatches = { 4 },
                    onSave = { name, query ->
                        savedName = name
                        savedQuery = query
                    },
                    onDismiss = { dismissed++ },
                )
            }
        }

        // Save starts disabled while name and query are blank.
        rule.onNodeWithText("New curated feed").assertExists()
        rule.onNodeWithText("Save").assertIsNotEnabled()

        // Tapping quick-insert suggestion chip builds a valid predicate and previews match count.
        rule.onNodeWithText("Feed name").performTextInput("My Tech")
        rule.onNodeWithText("BBC News").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("Matches 4 stories").assertExists()
        rule.onNodeWithText("Save").assertIsEnabled()

        // Tapping an incomplete operator triggers live error and disables Save.
        rule.onNodeWithText("OR").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("Invalid query: Expected a term after 'OR'").assertExists()
        rule.onNodeWithText("Save").assertIsNotEnabled()

        // Completing with a topic suggestion makes it valid again and saves cleanly.
        rule.onNodeWithText("technology").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("Matches 4 stories").assertExists()
        rule.onNodeWithText("Save").assertIsEnabled().performClick()

        assertEquals("My Tech", savedName)
        assertEquals("""source="BBC News" OR topic=technology""", savedQuery)
        assertEquals(1, dismissed)
    }

    @Test fun deleteDialog_confirmsAndDismisses() {
        var confirmed = 0
        var dismissed = 0
        rule.setContent {
            DynamicTheme {
                DeleteCuratedFeedDialog(
                    feedName = "Tech Watch",
                    onConfirm = { confirmed++ },
                    onDismiss = { dismissed++ },
                )
            }
        }
        rule.onNodeWithText("Delete curated feed?").assertExists()
        rule.onNodeWithText("Delete").performClick()
        assertEquals(1, confirmed)
        assertEquals(1, dismissed)
    }

    @Test fun feedContent_showsCuratedFeedStripAndEmptyEditAction() {
        val feed = CuratedFeed(id = "cf-1", name = "AI Watch", query = "topic=technology AND contains=ai")
        var editedId: String? = null
        var created = 0
        rule.setContent {
            DynamicTheme {
                FeedContent(
                    stories = emptyList(),
                    corpusNotEmpty = true,
                    searchStories = emptyList(),
                    isRefreshing = false,
                    refreshFailed = false,
                    categoryFilter = null,
                    curatedFeeds = listOf(feed),
                    activeCuratedFeedId = feed.id,
                    localLocation = null,
                    searchQuery = "",
                    onSearchQueryChange = {},
                    onRefresh = {},
                    onCategoryFilterChange = {},
                    onSelectCuratedFeed = {},
                    onCreateCuratedFeed = { created++ },
                    onEditCuratedFeed = { editedId = it },
                    onOpenSaved = {},
                    onOpenStory = {},
                    onOpenLocalLocation = {},
                    chipListState = rememberLazyListState(initialFirstVisibleItemIndex = 6),
                )
            }
        }
        rule.onNodeWithText("AI Watch").assertIsDisplayed()
        rule.onNodeWithText("Curated").assertIsDisplayed().performClick()
        assertEquals(1, created)
        rule.onNodeWithText("No stories match this curated feed.").assertIsDisplayed()
        rule.onNodeWithText("Edit feed").assertIsDisplayed().performClick()
        assertEquals("cf-1", editedId)
    }
}
