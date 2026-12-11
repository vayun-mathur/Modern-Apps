package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.SingleChoiceDialog
import com.vayunmathur.library.ui.TextInputDialog
import com.vayunmathur.web.data.Bookmark
import com.vayunmathur.web.data.BookmarkFolder
import com.vayunmathur.web.data.DownloadEntry
import com.vayunmathur.web.data.HistoryEntry
import com.vayunmathur.web.data.InstalledSite
import com.vayunmathur.web.data.SitePermission
import com.vayunmathur.web.data.StorageInfo
import com.vayunmathur.web.domain.ShieldLevel
import com.vayunmathur.web.domain.ShieldsSettings
import com.vayunmathur.web.platform.BrowserTab
import com.vayunmathur.web.platform.CacheMode
import com.vayunmathur.web.platform.SearchEngine

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop/tablet window — comfortably above the 840dp expanded-width threshold. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

/** Fixed so the images are byte-identical from a clean checkout; neither screen shows a date. */
private const val JUL_2026 = 1_753_900_000_000L

/**
 * Store listing images for `:web`. See `common-conventions-preview-metadata`.
 *
 * A browser is mostly a WebView, which cannot render here, so these show the chrome around
 * it: the new-tab landing page, the tab switcher and bookmarks. [BrowserChrome] was split out
 * of [BrowserPage] and [BookmarksScreen] out of [BookmarksPage] to make that possible;
 * [TabSwitcher] and [QuickAccess] were already stateless. Every `Route` leaf has a
 * capture named `<n>-<route-kebab>`; the remaining routes render their stateless
 * slices ([HistoryContent], [SettingsContent], [DownloadsContent], [SiteDataContent],
 * [InstalledSitesContent], [ShieldsContent]) and the dialog routes render the
 * library dialog primitives their entries host.
 *
 * Each preview needs @PreviewTest as well as @Preview: @Preview alone renders in Studio but
 * is not collected as a screenshot test. Previews must also be class members, not top-level
 * functions. Order comes from the function names (Preview1…, Preview2…).
 */
class MetadataPreviews {

    private val bookmarks = listOf(
        Bookmark(id = 1, url = "https://f-droid.org/packages/", title = "F-Droid", createdAt = JUL_2026),
        Bookmark(id = 2, url = "https://en.wikipedia.org/wiki/Main_Page", title = "Wikipedia", createdAt = JUL_2026),
        Bookmark(id = 3, url = "https://news.ycombinator.com", title = "Hacker News", createdAt = JUL_2026),
        Bookmark(id = 4, url = "https://developer.android.com/jetpack/compose", title = "Jetpack Compose", createdAt = JUL_2026),
        Bookmark(id = 5, url = "https://www.openstreetmap.org", title = "OpenStreetMap", createdAt = JUL_2026),
        // Filed under "Reading" — the unfiled list the screen opens on deliberately omits these.
        Bookmark(id = 6, url = "https://kotlinlang.org/docs/coroutines-guide.html", title = "Coroutines guide", createdAt = JUL_2026, folderId = 1),
        Bookmark(id = 7, url = "https://source.android.com/docs/security", title = "Android security", createdAt = JUL_2026, folderId = 1),
    )

    private val folders = listOf(
        BookmarkFolder(id = 1, name = "Reading", createdAt = JUL_2026),
        BookmarkFolder(id = 2, name = "Work", createdAt = JUL_2026),
    )

    private val history = listOf(
        HistoryEntry(id = 1, url = "https://duckduckgo.com/?q=wireguard+mtu", title = "wireguard mtu at DuckDuckGo", visitedAt = JUL_2026),
        HistoryEntry(id = 2, url = "https://en.wikipedia.org/wiki/Curve25519", title = "Curve25519 — Wikipedia", visitedAt = JUL_2026),
        HistoryEntry(id = 3, url = "https://f-droid.org/packages/com.vayunmathur.web/", title = "Web | F-Droid", visitedAt = JUL_2026),
        HistoryEntry(id = 4, url = "https://developer.android.com/reference/android/webkit/WebView", title = "WebView — Android Developers", visitedAt = JUL_2026),
        HistoryEntry(id = 5, url = "https://www.openstreetmap.org/#map=12/47.61/-122.33", title = "OpenStreetMap", visitedAt = JUL_2026),
    )

    private val tabs = listOf(
        BrowserTab(id = "t1", url = "", title = ""),
        BrowserTab(id = "t2", url = "https://en.wikipedia.org/wiki/Curve25519", title = "Curve25519 — Wikipedia"),
        BrowserTab(id = "t3", url = "https://news.ycombinator.com", title = "Hacker News"),
        BrowserTab(id = "t4", url = "https://duckduckgo.com/?q=web+manifest", title = "web manifest at DuckDuckGo", isPrivate = true),
    )

    @PreviewTest
    @Preview(name = "1-browser", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1NewTab() {
        DynamicTheme(darkTheme = true) {
            // Blank omnibox: this is what a fresh tab looks like before anything is typed.
            BrowserChrome(omniboxText = "", tabCount = tabs.size) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    QuickAccess(
                        bookmarks = bookmarks,
                        history = history,
                        onOpenUrl = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "2-browser-tabs", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Tabs() {
        DynamicTheme(darkTheme = true) {
            TabSwitcher(
                tabs = tabs,
                activeTabId = "t2",
                onSwitch = {},
                onClose = {},
                onNewTab = {},
                onNewWindow = {},
                onNewIncognitoTab = {},
                onNewIncognitoWindow = {},
                onDismiss = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-bookmarks", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Bookmarks() {
        DynamicTheme(darkTheme = true) {
            BookmarksScreen(bookmarks = bookmarks, folders = folders)
        }
    }

    @PreviewTest
    @Preview(name = "4-browser-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview4Expanded() {
        DynamicTheme(darkTheme = true) {
            // Expanded windows keep the browser visible while the detail pane
            // (bookmarks here) opens beside it instead of covering it.
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    BrowserChrome(omniboxText = "", tabCount = tabs.size) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding)) {
                            QuickAccess(
                                bookmarks = bookmarks,
                                history = history,
                                onOpenUrl = {},
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                Box(Modifier.weight(0.4f).fillMaxHeight()) {
                    BookmarksScreen(bookmarks = bookmarks, folders = folders)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "5-history", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5History() {
        DynamicTheme(darkTheme = true) {
            HistoryContent(
                grouped = listOf("Today" to history),
                historyEmpty = false,
                hasLoaded = true,
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-settings", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Settings() {
        DynamicTheme(darkTheme = true) {
            SettingsContent(
                searchEngineLabel = "DuckDuckGo",
                cacheModeLabel = "Default — Use HTTP cache as needed",
                shieldsLevel = ShieldLevel.STANDARD,
                searchBarAtBottom = true,
                jsEnabled = true,
                blockThirdPartyCookies = false,
                desktopMode = false,
                historyCount = history.size,
                downloadCount = 2,
                storageCount = 1,
                permissionCount = 1,
                installedCount = 1,
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-downloads", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7Downloads() {
        DynamicTheme(darkTheme = true) {
            DownloadsContent(
                downloads = listOf(
                    DownloadEntry(id = 1, url = "https://example.com/report.pdf", fileName = "report.pdf", mimeType = "application/pdf", startedAt = JUL_2026),
                    DownloadEntry(id = 2, url = "https://example.com/photo.jpg", fileName = "photo.jpg", mimeType = "image/jpeg", startedAt = JUL_2026),
                ),
                hasLoaded = true,
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-site-data", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8SiteData() {
        DynamicTheme(darkTheme = true) {
            SiteDataContent(
                storages = listOf(
                    StorageInfo(id = 1, origin = "https://example.com", host = "example.com", cookieCount = 3, hasLocalStorage = true, estimatedBytes = 2048L, lastSeen = JUL_2026),
                ),
                permissions = listOf(
                    SitePermission(id = 1, origin = "https://example.com", cameraAllowed = false, updatedAt = JUL_2026),
                ),
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "9-installed-sites", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9InstalledSites() {
        DynamicTheme(darkTheme = true) {
            InstalledSitesContent(
                installed = listOf(
                    InstalledSite(id = "s1", url = "https://example.com", title = "Example", origin = "https://example.com", installedAt = JUL_2026),
                ),
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-shields", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10Shields() {
        DynamicTheme(darkTheme = true) {
            ShieldsContent(
                global = ShieldsSettings(
                    level = ShieldLevel.STANDARD,
                    blockTrackers = true,
                    cosmeticFiltering = true,
                    fingerprintProtection = true,
                    httpsUpgrade = true,
                ),
                overrides = emptyList(),
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-new-folder-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11NewFolderDialog() {
        DynamicTheme(darkTheme = true) {
            TextInputDialog(
                title = "New folder",
                placeholder = "Folder name",
                confirmLabel = "Create",
                dismissLabel = "Cancel",
                confirmEnabled = { it.isNotBlank() },
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "12-delete-bookmark-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12DeleteBookmarkDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = "Delete bookmark?",
                message = "F-Droid",
                confirmLabel = "Delete",
                dismissLabel = "Cancel",
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "13-delete-folder-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview13DeleteFolderDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = "Delete folder?",
                message = "Bookmarks inside Reading will also be deleted.",
                confirmLabel = "Delete",
                dismissLabel = "Cancel",
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "14-clear-history-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview14ClearHistoryDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = "Clear history?",
                message = "Delete all browsing history.",
                confirmLabel = "Clear",
                dismissLabel = "Cancel",
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "15-cache-mode-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview15CacheModeDialog() {
        DynamicTheme(darkTheme = true) {
            SingleChoiceDialog(
                title = "Cache mode",
                options = CacheMode.entries,
                selected = CacheMode.DEFAULT,
                label = { it.title },
                supportingLabel = { it.description },
                onSelect = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "16-search-engine-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview16SearchEngineDialog() {
        DynamicTheme(darkTheme = true) {
            SingleChoiceDialog(
                title = "Search engine",
                options = SearchEngine.PICKABLE,
                selected = SearchEngine.DUCKDUCKGO,
                label = { it.displayName },
                supportingLabel = { it.homepage },
                onSelect = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "17-clear-browsing-data-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview17ClearBrowsingDataDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = "Clear browsing data?",
                message = "Deletes cookies, cache, history, and site data; tabs stay open.",
                confirmLabel = "Clear",
                dismissLabel = "Cancel",
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "18-search-text", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview18SearchText() {
        DynamicTheme(darkTheme = true) {
            SearchTextResults(
                items = listOf(
                    com.vayunmathur.web.data.WebSearchTextItem(
                        title = "Kotlin coroutines guide",
                        url = "https://example.com/coroutines",
                        snippet = "Structured concurrency in practice.",
                    ),
                ),
                loadingMore = false,
                onOpenResult = {},
                onLoadMore = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "19-search-news", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview19SearchNews() {
        DynamicTheme(darkTheme = true) {
            SearchNewsResults(
                items = listOf(
                    com.vayunmathur.web.data.WebSearchNewsItem(
                        title = "Big Story",
                        url = "https://news.example/1",
                        snippet = "A snippet.",
                        date = 1700000000,
                        source = "Wire",
                    ),
                ),
                onOpenResult = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "20-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview20Loading() {
        DynamicTheme(darkTheme = true) {
            WebLoadingScreen()
        }
    }
}
