package com.vayunmathur.web.ui

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.web.Route
import com.vayunmathur.web.data.WebDatabase
import com.vayunmathur.web.platform.TestStores
import com.vayunmathur.web.platform.WebViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebLoadingScreenTest {

    @get:Rule val rule = createComposeRule()

    @Test
    fun `Route Loading serializes cleanly`() {
        val encoded = Json.encodeToString<Route>(Route.Loading)
        assertEquals(Route.Loading, Json.decodeFromString<Route>(encoded))
    }

    @Test
    fun `WebLoadingScreen shows browser chrome with no New tab empty-state prompt`() {
        rule.setContent {
            DynamicTheme(darkTheme = true) {
                WebLoadingScreen()
            }
        }
        rule.onNodeWithText("Search with", substring = true).assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("New tab").fetchSemanticsNodes().size)
    }

    @Test
    fun `History, Bookmarks, Downloads, InstalledSites, and SiteData suppress empty copy while loading`() {
        rule.setContent {
            DynamicTheme(darkTheme = true) {
                HistoryContent(
                    grouped = emptyList(),
                    historyEmpty = true,
                    hasLoaded = false,
                    onNavigateBack = {},
                )
            }
        }
        assertEquals(0, rule.onAllNodesWithText("No history yet").fetchSemanticsNodes().size)
    }

    @Test
    fun `BookmarksScreen suppresses empty copy while loading`() {
        rule.setContent {
            DynamicTheme(darkTheme = true) {
                BookmarksScreen(
                    bookmarks = emptyList(),
                    folders = emptyList(),
                    hasLoaded = false,
                )
            }
        }
        assertEquals(0, rule.onAllNodesWithText("No bookmarks yet").fetchSemanticsNodes().size)
    }

    @Test
    fun `DownloadsContent suppresses empty copy while loading`() {
        rule.setContent {
            DynamicTheme(darkTheme = true) {
                DownloadsContent(
                    downloads = emptyList(),
                    hasLoaded = false,
                    onNavigateBack = {},
                )
            }
        }
        assertEquals(0, rule.onAllNodesWithText("No downloads").fetchSemanticsNodes().size)
    }

    @Test
    fun `InstalledSitesContent suppresses empty copy while loading`() {
        rule.setContent {
            DynamicTheme(darkTheme = true) {
                InstalledSitesContent(
                    installed = emptyList(),
                    hasLoaded = false,
                    onNavigateBack = {},
                )
            }
        }
        assertEquals(0, rule.onAllNodesWithText("No installed apps").fetchSemanticsNodes().size)
    }

    @Test
    fun `SiteDataContent suppresses empty copy while loading`() {
        rule.setContent {
            DynamicTheme(darkTheme = true) {
                SiteDataContent(
                    storages = emptyList(),
                    permissions = emptyList(),
                    hasLoaded = false,
                    onNavigateBack = {},
                )
            }
        }
        assertEquals(0, rule.onAllNodesWithText("No site data yet", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `WebViewModel hasLoaded flips true even when all tables are empty`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, WebDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val vm = WebViewModel(TestStores(db), context, windowId = "loading-test", incognito = true)
        try {
            val deadline = System.currentTimeMillis() + 5_000L
            while (!vm.hasLoaded.value && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(15)
            }
            assertTrue(vm.hasLoaded.value)
            assertTrue(vm.hasLoadedBookmarks.value)
            assertTrue(vm.hasLoadedHistory.value)
            assertTrue(vm.hasLoadedDownloads.value)
            assertTrue(vm.hasLoadedInstalledSites.value)
            assertTrue(vm.hasLoadedSiteData.value)
        } finally {
            vm.viewModelScope.cancel()
            val onCleared = androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("onCleared")
            onCleared.isAccessible = true
            runCatching { onCleared.invoke(vm) }
            db.close()
        }
    }
}
