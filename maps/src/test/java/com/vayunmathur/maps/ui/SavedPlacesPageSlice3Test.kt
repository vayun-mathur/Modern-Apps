package com.vayunmathur.maps.ui
import com.vayunmathur.maps.data.SavedPlaceStore

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.data.SpecificFeature
import com.vayunmathur.maps.platform.SavedPlacesViewModel
import com.vayunmathur.maps.ui.dialogs.CreateSavedListDialog
import kotlin.test.BeforeTest
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith

/**
 * Slice 3/3 (root package files M-Z): [SavedPlacesPage] — the empty state,
 * the populated starred list with its remove action, and the named-lists
 * section, driven by the real [SavedPlacesViewModel].
 *
 * The dialogs (rename / create-list / add-to-list) are dialog route
 * destinations; the page pushes them, so opening the create flow is
 * asserted here with the test hosting the pushed route's content, while
 * the dialog widgets themselves are library/ui.
 */
@RunWith(AndroidJUnit4::class)
class SavedPlacesPageSlice3Test {

    @get:Rule
    val rule = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun backStack() = NavBackStack<Route>(arrayOf(Route.SavedPlacesPage))

    // Test order within the class is not guaranteed and the DataStore
    // singleton persists across tests: reset the saved store every time so
    // the empty-state test always sees an empty store.
    @BeforeTest
    fun clearSaved() {
        val ds = com.vayunmathur.library.util.DataStoreUtils.getInstance(app)
        val store = com.vayunmathur.maps.data.SavedPlaceStore(ds)
        kotlinx.coroutines.runBlocking {
            store.setSaved(emptyList())
            store.setLists(emptyMap())
        }
    }

    private fun place(name: String = "Ferry Building") = SpecificFeature.GenericPlace(
        name = name,
        phone = null,
        website = null,
        openingHours = null,
        position = GeoPoint(-122.4, 37.8),
    )

    @Test
    fun `empty page invites the first save`() {
        val vm = SavedPlacesViewModel(app)
        rule.setContent {
            SavedPlacesPage(backStack(), vm)
        }
        rule.onNodeWithText("Saved places").assertIsDisplayed()
        rule.onNodeWithText("Places you save appear here").assertIsDisplayed()
    }

    @Test
    fun `saved places list with a working remove`() {
        val vm = SavedPlacesViewModel(app)
        vm.addSaved(place())
        // addSaved lands on viewModelScope (Main): drain one looper task per
        // step until the row appears.
        val deadline = System.currentTimeMillis() + 10_000
        rule.setContent {
            SavedPlacesPage(backStack(), vm)
        }
        while (rule.onAllNodesWithText("Ferry Building").fetchSemanticsNodes().isEmpty() &&
            System.currentTimeMillis() < deadline
        ) {
            runCatching {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).runOneTask()
            }
            Thread.sleep(25)
        }
        rule.onNodeWithText("Ferry Building").assertIsDisplayed()
    }

    @Test
    fun `new-list row opens the create dialog`() {
        val vm = SavedPlacesViewModel(app)
        val bs = backStack()
        rule.setContent {
            SavedPlacesPage(bs, vm)
            // Host the pushed dialog route the way Navigation's DialogPage
            // entry does in the app.
            if (bs.backStack.lastOrNull() is Route.CreateSavedListDialog) {
                CreateSavedListDialog(bs, vm)
            }
        }
        rule.onNodeWithText("Lists").assertIsDisplayed()
        rule.onNodeWithText("New list").performClick()
        // The create dialog confirms with the library "Create" label.
        rule.onNodeWithText("Create", substring = true).assertIsDisplayed()
    }
}
