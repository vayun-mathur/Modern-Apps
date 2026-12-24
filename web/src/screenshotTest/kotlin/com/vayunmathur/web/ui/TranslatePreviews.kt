package com.vayunmathur.web.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.R
import com.vayunmathur.web.Route
import com.vayunmathur.web.data.Bookmark
import com.vayunmathur.web.data.BookmarkFolder
import com.vayunmathur.web.data.DownloadEntry
import com.vayunmathur.web.data.HistoryEntry
import com.vayunmathur.web.data.InstalledSite
import com.vayunmathur.web.data.ShieldSetting
import com.vayunmathur.web.data.SitePermission
import com.vayunmathur.web.data.StorageInfo
import com.vayunmathur.web.data.WebSearchTextItem
import com.vayunmathur.web.domain.EffectiveShields
import com.vayunmathur.web.domain.ShieldLevel
import com.vayunmathur.web.domain.ShieldsSettings
import com.vayunmathur.web.domain.WebUsbDeviceInfo
import com.vayunmathur.web.platform.BrowserTab
import com.vayunmathur.web.platform.SearchEngine
import com.vayunmathur.web.platform.SitePermissionType

/** Phone-shaped viewport matching MetadataPreviews. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Fixed timestamp so all captures are byte-identical across runs. */
private const val JUL_2026 = 1_753_900_000_000L

/**
 * Translator-only screenshot captures (`group = "translate"`) covering every
 * non-store UI state in `:web`: empty states, menus, permission dialogs,
 * shields sheets, search states, and snackbars.
 */
class TranslatePreviews {

    private val bookmarks = listOf(
        Bookmark(id = 1, url = "https://f-droid.org/packages/", title = "F-Droid", createdAt = JUL_2026),
        Bookmark(id = 2, url = "https://en.wikipedia.org/wiki/Main_Page", title = "Wikipedia", createdAt = JUL_2026),
    )

    private val folders = listOf(
        BookmarkFolder(id = 1, name = "Reading", createdAt = JUL_2026),
        BookmarkFolder(id = 2, name = "Work", createdAt = JUL_2026),
    )

    private val history = listOf(
        HistoryEntry(id = 1, url = "https://en.wikipedia.org/wiki/Curve25519", title = "Curve25519 — Wikipedia", visitedAt = JUL_2026),
        HistoryEntry(id = 2, url = "https://f-droid.org/packages/com.vayunmathur.web/", title = "Web | F-Droid", visitedAt = JUL_2026),
    )

    @PreviewTest
    @Preview(name = "90-empty-new-tab", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyNewTab() {
        DynamicTheme(darkTheme = true) {
            BrowserChrome(omniboxText = "https://en.wikipedia.org/wiki/Main_Page", tabCount = 1) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    QuickAccess(
                        bookmarks = emptyList(),
                        history = emptyList(),
                        onOpenUrl = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-omnibox-editor", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91OmniboxEditor() {
        DynamicTheme(darkTheme = true) {
            OmniboxEditorContent(
                currentDraft = "https://en.wikipedia.org",
                onDraftChange = {},
                searchEngine = SearchEngine.DUCKDUCKGO,
                searchBarAtBottom = false,
                bookmarks = bookmarks,
                history = history,
                searchFocusRequester = remember { FocusRequester() },
                onNavigate = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-browser-menu-install", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92BrowserMenuInstall() {
        DynamicTheme(darkTheme = true) {
            MenuOverlayFrame(
                background = {
                    BrowserChrome(omniboxText = "https://en.wikipedia.org/wiki/Curve25519", tabCount = 4) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding)) {
                            QuickAccess(bookmarks = bookmarks, history = history, onOpenUrl = {}, modifier = Modifier.fillMaxSize())
                        }
                    }
                },
                alignment = Alignment.TopEnd,
                menuPadding = PaddingValues(top = 64.dp, end = 8.dp),
            ) {
                BrowserMenuItems(
                    isNewTabActive = false,
                    hasActiveTab = true,
                    hasActiveUrl = true,
                    canInstallPin = true,
                    hasManifest = true,
                    isCurrentBookmarked = false,
                    canGoBack = true,
                    canGoForward = false,
                    shareEnabled = true,
                    shieldHost = "en.wikipedia.org",
                    blockedCount = 12,
                    onDismiss = {},
                    onGoBack = {},
                    onGoForward = {},
                    onReload = {},
                    onShare = {},
                    onHistory = {},
                    onShieldClick = {},
                    onShowInstallDialog = {},
                    onToggleBookmark = {},
                    onNewTab = {},
                    onNewPrivateTab = {},
                    onBookmarks = {},
                    onDownloads = {},
                    onInstalledSites = {},
                    onSiteData = {},
                    onSettings = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-browser-menu-shortcut", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93BrowserMenuShortcut() {
        DynamicTheme(darkTheme = true) {
            MenuOverlayFrame(
                background = {
                    BrowserChrome(omniboxText = "https://news.ycombinator.com", tabCount = 4) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding)) {
                            QuickAccess(bookmarks = bookmarks, history = history, onOpenUrl = {}, modifier = Modifier.fillMaxSize())
                        }
                    }
                },
                alignment = Alignment.TopEnd,
                menuPadding = PaddingValues(top = 64.dp, end = 8.dp),
            ) {
                BrowserMenuItems(
                    isNewTabActive = false,
                    hasActiveTab = true,
                    hasActiveUrl = true,
                    canInstallPin = true,
                    hasManifest = false,
                    isCurrentBookmarked = true,
                    canGoBack = true,
                    canGoForward = true,
                    shareEnabled = true,
                    shieldHost = "news.ycombinator.com",
                    blockedCount = 3,
                    onDismiss = {},
                    onGoBack = {},
                    onGoForward = {},
                    onReload = {},
                    onShare = {},
                    onHistory = {},
                    onShieldClick = {},
                    onShowInstallDialog = {},
                    onToggleBookmark = {},
                    onNewTab = {},
                    onNewPrivateTab = {},
                    onBookmarks = {},
                    onDownloads = {},
                    onInstalledSites = {},
                    onSiteData = {},
                    onSettings = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-install-app-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94InstallAppDialog() {
        DynamicTheme(darkTheme = true) {
            InstallAppDialogContent(
                hasManifest = true,
                url = "https://en.wikipedia.org",
                initialTitle = "Wikipedia",
                onDismiss = {},
                onSubmit = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-add-to-home-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95AddToHomeDialog() {
        DynamicTheme(darkTheme = true) {
            InstallAppDialogContent(
                hasManifest = false,
                url = "https://news.ycombinator.com",
                initialTitle = "Hacker News",
                onDismiss = {},
                onSubmit = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-permission-prompt", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96PermissionPrompt() {
        DynamicTheme(darkTheme = true) {
            PermissionPromptSheet(
                origin = "https://meet.example.com",
                types = SitePermissionType.entries,
                onGrant = {},
                onDeny = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-geolocation-prompt", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97GeolocationPrompt() {
        DynamicTheme(darkTheme = true) {
            GeolocationPromptSheet(
                origin = "https://maps.example.com",
                onAllow = {},
                onDeny = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-local-network-prompt", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98LocalNetworkPrompt() {
        DynamicTheme(darkTheme = true) {
            LocalNetworkPromptSheet(
                host = "printer.local",
                onAllow = {},
                onDeny = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-webusb-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99WebUsbPicker() {
        DynamicTheme(darkTheme = true) {
            BottomSheetFrame(
                background = {
                    BrowserChrome(omniboxText = "https://flash.android.com", tabCount = 2) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding)) {
                            QuickAccess(bookmarks = bookmarks, history = history, onOpenUrl = {}, modifier = Modifier.fillMaxSize())
                        }
                    }
                },
            ) {
                WebUsbDevicePickerSheetContent(
                    origin = "https://flash.android.com",
                    host = "flash.android.com",
                    devices = listOf(
                        WebUsbDeviceInfo(
                            deviceKey = "6353:20199:s:PIXEL9",
                            deviceId = 1,
                            deviceName = "/dev/bus/usb/001/002",
                            vendorId = 0x18D1,
                            productId = 0x4EE7,
                            manufacturerName = "Google",
                            productName = "Pixel 9",
                            serialNumber = "PIXEL9",
                        ),
                        WebUsbDeviceInfo(
                            deviceKey = "1234:5678:p:/dev/bus/usb/001/003",
                            deviceId = 2,
                            deviceName = "/dev/bus/usb/001/003",
                            vendorId = 0x04D2,
                            productId = 0x162E,
                        ),
                    ),
                    onSelect = {},
                    onCancel = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99b-webusb-picker-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bWebUsbPickerEmpty() {
        DynamicTheme(darkTheme = true) {
            BottomSheetFrame(
                background = {
                    BrowserChrome(omniboxText = "https://flash.android.com", tabCount = 2) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding)) {
                            QuickAccess(bookmarks = bookmarks, history = history, onOpenUrl = {}, modifier = Modifier.fillMaxSize())
                        }
                    }
                },
            ) {
                WebUsbDevicePickerSheetContent(
                    origin = "https://flash.android.com",
                    host = "flash.android.com",
                    devices = emptyList(),
                    onSelect = {},
                    onCancel = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90a-link-context-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90aLinkContextMenu() {
        DynamicTheme(darkTheme = true) {
            BottomSheetFrame(
                background = {
                    BrowserChrome(omniboxText = "https://en.wikipedia.org/wiki/Curve25519", tabCount = 2) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding)) {
                            QuickAccess(bookmarks = bookmarks, history = history, onOpenUrl = {}, modifier = Modifier.fillMaxSize())
                        }
                    }
                },
            ) {
                LinkContextMenuSheetContent(
                    url = "https://en.wikipedia.org/wiki/Curve25519",
                    onDismiss = {},
                    onCopyLink = {},
                    onShareLink = {},
                    onOpenInNewTab = {},
                    onOpenLink = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90b-shields-panel", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90bShieldsPanel() {
        DynamicTheme(darkTheme = true) {
            BottomSheetFrame(
                background = {
                    BrowserChrome(omniboxText = "https://en.wikipedia.org/wiki/Curve25519", tabCount = 2) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding)) {
                            QuickAccess(bookmarks = bookmarks, history = history, onOpenUrl = {}, modifier = Modifier.fillMaxSize())
                        }
                    }
                },
            ) {
                ShieldsPanelSheetContent(
                    host = "en.wikipedia.org",
                    blockedCount = 12,
                    effective = EffectiveShields.resolve(ShieldsSettings(level = ShieldLevel.STANDARD), null),
                    onUpdate = {},
                    onReset = {},
                    onReload = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90c-shields-panel-off", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90cShieldsPanelOff() {
        DynamicTheme(darkTheme = true) {
            BottomSheetFrame(
                background = {
                    BrowserChrome(omniboxText = "https://news.example.com", tabCount = 2) { padding ->
                        Column(Modifier.fillMaxSize().padding(padding)) {
                            QuickAccess(bookmarks = bookmarks, history = history, onOpenUrl = {}, modifier = Modifier.fillMaxSize())
                        }
                    }
                },
            ) {
                ShieldsPanelSheetContent(
                    host = "news.example.com",
                    blockedCount = 0,
                    effective = EffectiveShields.resolve(ShieldsSettings(level = ShieldLevel.OFF), null),
                    onUpdate = {},
                    onReset = {},
                    onReload = {},
                    onDismiss = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90d-shields-exceptions", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90dShieldsExceptions() {
        DynamicTheme(darkTheme = true) {
            ShieldsContent(
                global = ShieldsSettings(
                    level = ShieldLevel.STANDARD,
                    blockTrackers = true,
                    cosmeticFiltering = true,
                    fingerprintProtection = true,
                    httpsUpgrade = true,
                ),
                overrides = listOf(
                    ShieldSetting(host = "news.example.com", level = ShieldLevel.OFF.name),
                ),
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "90e-incognito-tabs", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90eIncognitoTabs() {
        DynamicTheme(darkTheme = true) {
            TabSwitcher(
                tabs = listOf(
                    BrowserTab(id = "t4", url = "https://duckduckgo.com/?q=web+manifest", title = "web manifest at DuckDuckGo", isPrivate = true),
                ),
                activeTabId = "t4",
                onSwitch = {},
                onClose = {},
                onNewTab = {},
                onNewIncognitoTab = {},
                onNewWindow = {},
                onNewIncognitoWindow = {},
                onDismiss = {},
                isIncognitoWindow = true,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @PreviewTest
    @Preview(name = "90f-empty-bookmarks", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90fEmptyBookmarks() {
        DynamicTheme(darkTheme = true) {
            BookmarksScreen(bookmarks = emptyList(), folders = emptyList())
        }
    }

    @PreviewTest
    @Preview(name = "90g-empty-bookmark-folder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90gEmptyBookmarkFolder() {
        DynamicTheme(darkTheme = true) {
            MenuOverlayFrame(
                background = {
                    BookmarksScreen(
                        bookmarks = listOf(
                            Bookmark(id = 6, url = "https://kotlinlang.org/docs/coroutines-guide.html", title = "Coroutines guide", createdAt = JUL_2026, folderId = 1),
                        ),
                        folders = folders,
                    )
                },
                alignment = Alignment.TopStart,
                menuPadding = PaddingValues(top = 120.dp, start = 76.dp),
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete_folder)) },
                    onClick = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90h-delete-folder-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90hDeleteFolderDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = stringResource(R.string.delete_folder_2),
                message = stringResource(R.string.bookmarks_inside_will_also_be_deleted, "Reading"),
                confirmLabel = stringResource(R.string.delete),
                dismissLabel = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "90i-empty-downloads", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90iEmptyDownloads() {
        DynamicTheme(darkTheme = true) {
            DownloadsContent(downloads = emptyList(), hasLoaded = true, onNavigateBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "90j-empty-history", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90jEmptyHistory() {
        DynamicTheme(darkTheme = true) {
            HistoryContent(grouped = emptyList(), historyEmpty = true, hasLoaded = true, onNavigateBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "90k-empty-installed-sites", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90kEmptyInstalledSites() {
        DynamicTheme(darkTheme = true) {
            InstalledSitesContent(installed = emptyList(), hasLoaded = true, onNavigateBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "90l-empty-site-data", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90lEmptySiteData() {
        DynamicTheme(darkTheme = true) {
            SiteDataContent(storages = emptyList(), permissions = emptyList(), hasLoaded = true, onNavigateBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "90m-site-data-permissions", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90mSiteDataPermissions() {
        DynamicTheme(darkTheme = true) {
            SiteDataContent(
                storages = emptyList(),
                permissions = listOf(
                    SitePermission(
                        id = 1,
                        origin = "https://meet.example.com",
                        cameraAllowed = true,
                        microphoneAllowed = true,
                        locationAllowed = false,
                        notificationsAllowed = true,
                        updatedAt = JUL_2026,
                    ),
                    SitePermission(id = 2, origin = "https://news.example.com", updatedAt = JUL_2026),
                ),
                hasLoaded = true,
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "90n-search-results-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90nSearchResultsEmpty() {
        DynamicTheme(darkTheme = true) {
            val query = "wireguard mtu"
            val backStack = remember { NavBackStack<Route>(arrayOf(Route.SearchText(query))) }
            SearchResultsShell(query = query, backStack = backStack) {
                SearchTextResults(
                    items = emptyList(),
                    loadingMore = false,
                    onOpenResult = {},
                    onLoadMore = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90o-search-results-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90oSearchResultsLoading() {
        DynamicTheme(darkTheme = true) {
            val query = "kotlin coroutines"
            val backStack = remember { NavBackStack<Route>(arrayOf(Route.SearchText(query))) }
            SearchResultsShell(query = query, backStack = backStack) {
                SearchTextResults(
                    items = listOf(
                        WebSearchTextItem(
                            title = "Kotlin coroutines guide",
                            url = "https://example.com/coroutines",
                            snippet = "Structured concurrency in practice.",
                        ),
                    ),
                    loadingMore = true,
                    onOpenResult = {},
                    onLoadMore = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90p-search-results-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90pSearchResultsError() {
        DynamicTheme(darkTheme = true) {
            val query = "wireguard mtu"
            val backStack = remember { NavBackStack<Route>(arrayOf(Route.SearchText(query))) }
            SearchResultsShell(query = query, backStack = backStack) {
                SearchErrorState(
                    message = "Could not reach server",
                    onRetry = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90q-browser-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90qBrowserSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlayFrame(
                messages = listOf(
                    stringResource(R.string.link_copied),
                    stringResource(R.string.download_failed),
                    stringResource(R.string.open_failed),
                    stringResource(R.string.pwa_install_failed),
                ),
            ) {
                BrowserChrome(omniboxText = "https://en.wikipedia.org/wiki/Curve25519", tabCount = 2) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        QuickAccess(bookmarks = bookmarks, history = history, onOpenUrl = {}, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "90r-bookmarks-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90rBookmarksSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlayFrame(
                messages = listOf(
                    stringResource(R.string.bookmark_save_failed),
                    stringResource(R.string.bookmark_delete_failed),
                    stringResource(R.string.folder_create_failed),
                    stringResource(R.string.folder_delete_failed),
                ),
            ) {
                BookmarksScreen(bookmarks = bookmarks, folders = folders)
            }
        }
    }

    @PreviewTest
    @Preview(name = "90s-history-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90sHistorySnackbar() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlayFrame(
                messages = listOf(stringResource(R.string.history_clear_failed)),
            ) {
                HistoryContent(
                    grouped = listOf("Today" to history),
                    historyEmpty = false,
                    hasLoaded = true,
                    onNavigateBack = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90t-downloads-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90tDownloadsSnackbar() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlayFrame(
                messages = listOf(stringResource(R.string.downloads_clear_failed)),
            ) {
                DownloadsContent(
                    downloads = listOf(
                        DownloadEntry(id = 1, url = "https://example.com/report.pdf", fileName = "report.pdf", mimeType = "application/pdf", startedAt = JUL_2026),
                    ),
                    hasLoaded = true,
                    onNavigateBack = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90u-site-data-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90uSiteDataSnackbar() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlayFrame(
                messages = listOf(stringResource(R.string.site_data_clear_failed)),
            ) {
                SiteDataContent(
                    storages = listOf(
                        StorageInfo(id = 1, origin = "https://example.com", host = "example.com", cookieCount = 3, hasLocalStorage = true, estimatedBytes = 2048L, lastSeen = JUL_2026),
                    ),
                    permissions = emptyList(),
                    hasLoaded = true,
                    onNavigateBack = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "90v-installed-sites-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90vInstalledSitesSnackbar() {
        DynamicTheme(darkTheme = true) {
            SnackbarOverlayFrame(
                messages = listOf(stringResource(R.string.pwa_remove_failed)),
            ) {
                InstalledSitesContent(
                    installed = listOf(
                        InstalledSite(id = "s1", url = "https://example.com", title = "Example", origin = "https://example.com", installedAt = JUL_2026),
                    ),
                    hasLoaded = true,
                    onNavigateBack = {},
                )
            }
        }
    }
}

@Composable
private fun MenuOverlayFrame(
    background: @Composable () -> Unit,
    alignment: Alignment,
    menuPadding: PaddingValues,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        background()
        Box(
            modifier = Modifier
                .align(alignment)
                .padding(menuPadding),
        ) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                shadowElevation = 3.dp,
                modifier = Modifier.width(220.dp),
            ) {
                Column(modifier = Modifier.padding(vertical = 8.dp), content = menuContent)
            }
        }
    }
}

@Composable
private fun BottomSheetFrame(
    background: @Composable () -> Unit,
    sheetContent: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        background()
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f)),
        )
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 1.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            sheetContent()
        }
    }
}

@Composable
private fun SnackbarOverlayFrame(
    messages: List<String>,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        content()
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            messages.forEach { msg ->
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }
}
