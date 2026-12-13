package com.vayunmathur.web.ui

import android.content.Context
import android.os.Looper
import android.webkit.WebView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.web.Route
import com.vayunmathur.web.data.Bookmark
import com.vayunmathur.web.data.BookmarkDao
import com.vayunmathur.web.data.BookmarkFolder
import com.vayunmathur.web.data.DownloadDao
import com.vayunmathur.web.data.DownloadEntry
import com.vayunmathur.web.data.HistoryDao
import com.vayunmathur.web.data.HistoryEntry
import com.vayunmathur.web.data.InstalledSite
import com.vayunmathur.web.data.InstalledSiteDao
import com.vayunmathur.web.data.ShieldSetting
import com.vayunmathur.web.data.ShieldSettingDao
import com.vayunmathur.web.data.SitePermission
import com.vayunmathur.web.data.SitePermissionDao
import com.vayunmathur.web.data.StorageInfo
import com.vayunmathur.web.data.StorageInfoDao
import com.vayunmathur.web.data.WebBookmarkStore
import com.vayunmathur.web.data.WebDatabase
import com.vayunmathur.web.data.WebDownloadStore
import com.vayunmathur.web.data.WebHistoryStore
import com.vayunmathur.web.data.WebInstalledSiteStore
import com.vayunmathur.web.data.WebShieldStore
import com.vayunmathur.web.data.WebSitePermissionStore
import com.vayunmathur.web.data.WebStorageStore
import com.vayunmathur.web.data.WebStores
import com.vayunmathur.web.domain.ShieldLevel
import com.vayunmathur.web.platform.TestStores
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.newTab
import com.vayunmathur.web.platform.shieldsFor
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
    fun `WebViewModel hasLoaded and per-table flags flip true even when all tables are empty`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db =
                Room
                    .inMemoryDatabaseBuilder(context, WebDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            val vm = WebViewModel(TestStores(db), context, windowId = "loading-test", incognito = false)
            try {
                awaitUntil("hasLoaded") { vm.hasLoaded.value }
                awaitUntil("per-table flags") {
                    vm.hasLoadedShields.value &&
                        vm.hasLoadedBookmarks.value &&
                        vm.hasLoadedHistory.value &&
                        vm.hasLoadedDownloads.value &&
                        vm.hasLoadedInstalledSites.value &&
                        vm.hasLoadedSiteData.value
                }
                assertTrue(vm.hasLoaded.value)
                assertTrue(vm.hasLoadedShields.value)
                assertTrue(vm.hasLoadedBookmarks.value)
                assertTrue(vm.hasLoadedHistory.value)
                assertTrue(vm.hasLoadedDownloads.value)
                assertTrue(vm.hasLoadedInstalledSites.value)
                assertTrue(vm.hasLoadedSiteData.value)
            } finally {
                tearDownVm(vm)
                db.close()
            }
        }

    @Test
    fun `WebViewModel hasLoaded flips true on tab restore without waiting on sub-screen Room tables`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val controlled = ControlledWebStores()
            val vm = WebViewModel(controlled, context, windowId = "loading-unblocked-test", incognito = false)
            try {
                awaitUntil("hasLoaded after tab restore") { vm.hasLoaded.value }
                assertTrue(vm.hasLoaded.value)
                assertTrue(vm.restoreCompleted)
                assertFalse(vm.hasLoadedShields.value)
                assertFalse(vm.hasLoadedBookmarks.value)
                assertFalse(vm.hasLoadedHistory.value)
                assertFalse(vm.hasLoadedDownloads.value)
                assertFalse(vm.hasLoadedInstalledSites.value)
                assertFalse(vm.hasLoadedSiteData.value)

                controlled.shieldsFlow.emit(
                    listOf(ShieldSetting(host = "relaxed.example", level = ShieldLevel.OFF.name)),
                )
                awaitUntil("shields loaded") { vm.hasLoadedShields.value }
                assertEquals(ShieldLevel.OFF, vm.shieldsFor("relaxed.example").level)
                assertFalse(vm.hasLoadedBookmarks.value)
                assertFalse(vm.hasLoadedHistory.value)
                assertFalse(vm.hasLoadedDownloads.value)
                assertFalse(vm.hasLoadedInstalledSites.value)
                assertFalse(vm.hasLoadedSiteData.value)

                controlled.historyFlow.emit(emptyList())
                awaitUntil("history loaded independently") { vm.hasLoadedHistory.value }
                assertFalse(vm.hasLoadedBookmarks.value)
                assertFalse(vm.hasLoadedDownloads.value)
                assertFalse(vm.hasLoadedInstalledSites.value)
                assertFalse(vm.hasLoadedSiteData.value)
            } finally {
                tearDownVm(vm)
            }
        }

    @Test
    fun `BrowserContent waits for shields on normal web tabs and mounts private tabs immediately`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val controlled = ControlledWebStores()
            val vm = WebViewModel(controlled, context, windowId = "loading-shields-gate-test", incognito = false)
            try {
                awaitUntil("tabs restored") { vm.hasLoaded.value }
                vm.newTab(url = "https://relaxed.example/page", isPrivate = false)
                val normalTab = vm.activeTab!!
                val normalPool = mutableMapOf<String, WebView>()
                val privatePool = mutableMapOf<String, WebView>()
                vm.newTab(url = "https://private.example/page", makeActive = false, isPrivate = true)
                val privateTab = vm.tabs.last()

                rule.setContent {
                    DynamicTheme(darkTheme = true) {
                        BrowserContent(
                            viewModel = vm,
                            activeTab = normalTab,
                            isNewTabActive = false,
                            webViewPool = normalPool,
                            fullscreenHost = WebFullscreenHost(context),
                            onOpenUrl = { _, _ -> },
                            onRequestNewTab = { _, _ -> },
                            onLinkLongPress = {},
                        )
                        BrowserContent(
                            viewModel = vm,
                            activeTab = privateTab,
                            isNewTabActive = false,
                            webViewPool = privatePool,
                            fullscreenHost = WebFullscreenHost(context),
                            onOpenUrl = { _, _ -> },
                            onRequestNewTab = { _, _ -> },
                            onLinkLongPress = {},
                        )
                    }
                }
                rule.waitForIdle()
                assertNull(normalPool[normalTab.id], "normal WebView must wait for per-site shields before first load")
                assertNotNull(privatePool[privateTab.id], "private WebView does not depend on Room shield overrides")

                controlled.shieldsFlow.emit(
                    listOf(ShieldSetting(host = "relaxed.example", level = ShieldLevel.OFF.name)),
                )
                rule.waitUntil(timeoutMillis = 5_000L) {
                    shadowOf(Looper.getMainLooper()).idle()
                    normalPool[normalTab.id] != null
                }
                assertNotNull(normalPool[normalTab.id])
                assertEquals(ShieldLevel.OFF, vm.shieldsFor("relaxed.example").level)
            } finally {
                tearDownVm(vm)
            }
        }

    private suspend fun awaitUntil(
        description: String,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!condition() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            delay(15)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(condition(), "timed out waiting for: $description")
    }

    private fun tearDownVm(vm: WebViewModel) {
        vm.viewModelScope.cancel()
        val onCleared = androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("onCleared")
        onCleared.isAccessible = true
        runCatching { onCleared.invoke(vm) }
    }
}

/**
 * [WebStores] backed by [MutableSharedFlow]s that stay silent until a test explicitly emits,
 * letting startup tests prove `hasLoaded` and per-table flags progress independently.
 */
private class ControlledWebStores : WebStores {
    val historyFlow = MutableSharedFlow<List<HistoryEntry>>(replay = 1)
    val bookmarksFlow = MutableSharedFlow<List<Bookmark>>(replay = 1)
    val foldersFlow = MutableSharedFlow<List<BookmarkFolder>>(replay = 1)
    val permissionsFlow = MutableSharedFlow<List<SitePermission>>(replay = 1)
    val storageFlow = MutableSharedFlow<List<StorageInfo>>(replay = 1)
    val downloadsFlow = MutableSharedFlow<List<DownloadEntry>>(replay = 1)
    val installedFlow = MutableSharedFlow<List<InstalledSite>>(replay = 1)
    val shieldsFlow = MutableSharedFlow<List<ShieldSetting>>(replay = 1)

    override val history =
        WebHistoryStore(
            object : HistoryDao {
                override fun allFlow(): Flow<List<HistoryEntry>> = historyFlow

                override fun searchFlow(query: String): Flow<List<HistoryEntry>> = emptyFlow()

                override suspend fun upsert(entry: HistoryEntry): Long = 0L

                override suspend fun clearAll() {}

                override suspend fun deleteBefore(before: Long) {}

                override suspend fun recent(limit: Int): List<HistoryEntry> = emptyList()
            },
        )

    override val bookmarks =
        WebBookmarkStore(
            object : BookmarkDao {
                override fun allFlow(): Flow<List<Bookmark>> = bookmarksFlow

                override fun byFolderFlow(folderId: Long?): Flow<List<Bookmark>> = emptyFlow()

                override suspend fun byUrl(url: String): Bookmark? = null

                override fun byUrlFlow(url: String): Flow<Bookmark?> = emptyFlow()

                override suspend fun upsert(entry: Bookmark): Long = 0L

                override suspend fun delete(entry: Bookmark) {}

                override fun foldersFlow(): Flow<List<BookmarkFolder>> = foldersFlow

                override suspend fun upsertFolder(folder: BookmarkFolder): Long = 0L

                override suspend fun deleteFolder(folder: BookmarkFolder) {}

                override suspend fun deleteByFolder(folderId: Long) {}
            },
        )

    override val permissions =
        WebSitePermissionStore(
            object : SitePermissionDao {
                override fun allFlow(): Flow<List<SitePermission>> = permissionsFlow

                override suspend fun byOrigin(origin: String): SitePermission? = null

                override fun byOriginFlow(origin: String): Flow<SitePermission?> = emptyFlow()

                override suspend fun upsert(p: SitePermission): Long = 0L

                override suspend fun delete(p: SitePermission) {}

                override suspend fun clearAll() {}

                override suspend fun deleteOrigin(origin: String) {}
            },
        )

    override val storage =
        WebStorageStore(
            object : StorageInfoDao {
                override fun allFlow(): Flow<List<StorageInfo>> = storageFlow

                override suspend fun byOrigin(origin: String): StorageInfo? = null

                override suspend fun upsert(info: StorageInfo): Long = 0L

                override suspend fun delete(info: StorageInfo) {}

                override suspend fun deleteOrigin(origin: String) {}

                override suspend fun clearAll() {}
            },
        )

    override val downloads =
        WebDownloadStore(
            object : DownloadDao {
                override fun allFlow(): Flow<List<DownloadEntry>> = downloadsFlow

                override suspend fun upsert(d: DownloadEntry): Long = 0L

                override suspend fun deleteById(id: Long) {}

                override suspend fun clearAll() {}
            },
        )

    override val installed =
        WebInstalledSiteStore(
            object : InstalledSiteDao {
                override fun allFlow(): Flow<List<InstalledSite>> = installedFlow

                override suspend fun byId(id: String): InstalledSite? = null

                override suspend fun byOrigin(origin: String): InstalledSite? = null

                override suspend fun upsert(site: InstalledSite) {}

                override suspend fun deleteById(id: String) {}

                override suspend fun clearAll() {}
            },
        )

    override val shields =
        WebShieldStore(
            object : ShieldSettingDao {
                override fun allFlow(): Flow<List<ShieldSetting>> = shieldsFlow

                override suspend fun all(): List<ShieldSetting> = emptyList()

                override suspend fun byHost(host: String): ShieldSetting? = null

                override suspend fun upsert(setting: ShieldSetting) {}

                override suspend fun deleteHost(host: String) {}

                override suspend fun clearAll() {}
            },
        )
}
