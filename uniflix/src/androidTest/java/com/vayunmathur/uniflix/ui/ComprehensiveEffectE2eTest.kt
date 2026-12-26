package com.vayunmathur.uniflix.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.APP_NAME
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.HOME_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.LISTS_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIE_NEBULA_TITLE
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIE_ORBITAL_TITLE
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.PERSON_NEBULA_NAME
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.SEARCH_DESC
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.TV_NEBULA_TITLE
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clearTransport
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickCenter
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickDesc
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickTextContains
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.fillFieldForLabel
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.fillFirstField
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.installCatalogAndAddonTransport
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.launchApp
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.packageName
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.resetState
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollToText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedHomeDiskCache
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitButtonByText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitDesc
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitGone
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitTextContains
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect E2E for Search and User Lists:
 * - Search: empty-match query state, matching movie/series results with
 *   `person` records filtered out, clearing the query, opening Detail from a
 *   search hit, and returning with the saved query preserved.
 * - User lists: create list, cancel & confirm rename, add title to an existing
 *   list and create-and-add a new list from Detail's `AddToListPickerDialog`,
 *   open Detail from a list item, remove an item from a list, and delete lists
 *   back to the empty state.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Before
    fun setUp() {
        resetState()
    }

    @After
    fun tearDown() {
        clearTransport()
    }

    @Test
    fun search_emptyMatchResultsPersonFilteringClearAndOpenDetail() {
        installCatalogAndAddonTransport()
        val device = launchApp()

        clickDesc(device, SEARCH_DESC)

        // 1. No-match query surfaces EmptyState echoing the query.
        fillFirstField(device, NO_MATCH_QUERY)
        waitText(device, NO_RESULTS)
        waitText(device, "No results for \"$NO_MATCH_QUERY\"")

        // 2. Matching query shows movie + TV results and drops `person` items.
        fillFirstField(device, MATCH_QUERY)
        waitTextContains(device, MOVIE_NEBULA_TITLE)
        waitTextContains(device, TV_NEBULA_TITLE)
        assertNull(
            "person results must be dropped at decode",
            device.findObject(By.textContains(PERSON_NEBULA_NAME)),
        )

        // 3. Clearing the query clears results without showing empty-match text.
        fillFirstField(device, "")
        waitGone(device, By.textContains(MOVIE_NEBULA_TITLE), MOVIE_NEBULA_TITLE)
        assertNull(device.findObject(By.text(NO_RESULTS)))

        // 4. Re-query, tap movie result -> opens Detail; Back returns to Search, then Home.
        fillFirstField(device, MATCH_QUERY)
        clickTextContains(device, MOVIE_NEBULA_TITLE)
        waitText(device, MOVIE_NEBULA_TITLE)
        waitText(device, "Year: 2025")
        waitText(device, "Runtime: 124 min")

        device.pressBack()
        waitTextContains(device, MOVIE_NEBULA_TITLE)

        device.pressBack()
        waitText(device, APP_NAME)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun lists_createRenameAddItemFromDetailRemoveItemAndDelete() {
        seedHomeDiskCache()
        installCatalogAndAddonTransport()
        val device = launchApp()

        // 1. Empty state on Lists tab.
        clickText(device, LISTS_TAB)
        waitText(device, NO_LISTS)
        val initialAdd = waitButtonByText(device, ADD_BUTTON)
        assertFalse("Add must be disabled when list name is blank", initialAdd.isEnabled)

        // 2. Create a new list.
        fillFieldForLabel(device, NEW_LIST_LABEL, LIST_INITIAL_NAME)
        val enabledAdd = waitButtonByText(device, ADD_BUTTON)
        assertTrue("Add must be enabled for a non-blank list name", enabledAdd.isEnabled)
        clickCenter(device, enabledAdd)
        waitText(device, LIST_INITIAL_NAME)
        waitText(device, EMPTY_LIST_HINT)
        assertNull(device.findObject(By.text(NO_LISTS)))

        // 3. Rename: first cancel (keeps original name), then confirm rename.
        clickDesc(device, "Rename $LIST_INITIAL_NAME")
        waitText(device, RENAME_BUTTON)
        clickText(device, CANCEL_BUTTON)
        waitText(device, LIST_INITIAL_NAME)

        clickDesc(device, "Rename $LIST_INITIAL_NAME")
        fillFieldForLabel(device, LIST_NAME_LABEL, LIST_RENAMED)
        val confirmRename = waitButtonByText(device, RENAME_BUTTON)
        assertTrue("Rename must be enabled for a non-blank name", confirmRename.isEnabled)
        clickCenter(device, confirmRename)
        waitText(device, LIST_RENAMED)
        waitGone(device, By.text(LIST_INITIAL_NAME), LIST_INITIAL_NAME)

        // 4. Open a title Detail from Home and file it into both an existing list
        //    and a brand-new list via AddToListPickerDialog.
        clickText(device, HOME_TAB)
        clickTextContains(device, MOVIE_ORBITAL_TITLE)
        waitText(device, MOVIE_ORBITAL_TITLE)
        waitText(device, "Year: 2024")
        scrollToText(device, ADD_TO_LIST)
        clickText(device, ADD_TO_LIST)
        waitText(device, CREATE_AND_ADD)
        assertFalse(
            "Create and add must be disabled while new list name is blank",
            waitButtonByText(device, CREATE_AND_ADD).isEnabled,
        )
        // Add to the existing renamed list.
        clickText(device, LIST_RENAMED)
        waitGone(device, By.text(CREATE_AND_ADD), CREATE_AND_ADD)

        // Create a second list with the title filed in one step.
        clickText(device, ADD_TO_LIST)
        waitText(device, CREATE_AND_ADD)
        fillFieldForLabel(device, NEW_LIST_NAME_LABEL, LIST_CREATED_FROM_DETAIL)
        val createAndAdd = waitButtonByText(device, CREATE_AND_ADD)
        assertTrue("Create and add must be enabled for a non-blank name", createAndAdd.isEnabled)
        clickCenter(device, createAndAdd)
        waitGone(device, By.text(CREATE_AND_ADD), CREATE_AND_ADD)

        // 5. Return to Lists tab: both lists show the filed title.
        device.pressBack()
        waitText(device, APP_NAME)
        clickText(device, LISTS_TAB)
        waitText(device, LIST_RENAMED)
        waitText(device, LIST_CREATED_FROM_DETAIL)
        waitText(device, MOVIE_ORBITAL_TITLE)
        assertNull(
            "empty list hint must not show when both lists have an item",
            device.findObject(By.text(EMPTY_LIST_HINT)),
        )

        // 6. Tapping a list item opens its Detail, and Back returns to Lists.
        clickText(device, MOVIE_ORBITAL_TITLE)
        waitText(device, "Year: 2024")
        device.pressBack()
        waitText(device, LIST_RENAMED)

        // 7. Remove the title from the first list -> empty-list hint returns.
        clickCenter(device, waitDesc(device, "Remove $MOVIE_ORBITAL_TITLE"))
        waitText(device, EMPTY_LIST_HINT)

        // 8. Delete both lists -> Lists returns to its empty state.
        clickDesc(device, "Delete $LIST_RENAMED")
        waitGone(device, By.text(LIST_RENAMED), LIST_RENAMED)
        clickDesc(device, "Delete $LIST_CREATED_FROM_DETAIL")
        waitGone(device, By.text(LIST_CREATED_FROM_DETAIL), LIST_CREATED_FROM_DETAIL)
        waitText(device, NO_LISTS)
        assertEquals(packageName(), device.currentPackageName)
    }

    private companion object {
        const val NO_MATCH_QUERY = "zzxqyNoMatchQuery"
        const val MATCH_QUERY = "Nebula"
        const val NO_RESULTS = "Nothing here yet."
        const val NO_LISTS = "No lists yet."
        const val NEW_LIST_LABEL = "New list"
        const val LIST_NAME_LABEL = "List name"
        const val NEW_LIST_NAME_LABEL = "New list name"
        const val ADD_BUTTON = "Add"
        const val RENAME_BUTTON = "Rename"
        const val CANCEL_BUTTON = "Cancel"
        const val EMPTY_LIST_HINT = "Add titles from any detail page."
        const val ADD_TO_LIST = "Add to list"
        const val CREATE_AND_ADD = "Create and add"
        const val LIST_INITIAL_NAME = "Weekend Queue"
        const val LIST_RENAMED = "Sci-Fi Classics"
        const val LIST_CREATED_FROM_DETAIL = "Director Cuts"
    }
}
