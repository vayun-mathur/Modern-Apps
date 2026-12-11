package com.vayunmathur.web.ui

import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.SingleChoiceDialog
import com.vayunmathur.library.ui.TextInputDialog
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.R
import com.vayunmathur.web.Route
import com.vayunmathur.web.data.Bookmark
import com.vayunmathur.web.data.BookmarkFolder
import com.vayunmathur.web.platform.CacheMode
import com.vayunmathur.web.platform.SearchEngine
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.clearAllDownloads
import com.vayunmathur.web.platform.clearAllSiteData
import com.vayunmathur.web.platform.clearHistory
import com.vayunmathur.web.platform.createFolder
import com.vayunmathur.web.platform.deleteFolder
import com.vayunmathur.web.platform.removeBookmark
import com.vayunmathur.web.platform.updateCacheMode
import com.vayunmathur.web.platform.updateSearchEngine

/**
 * Dialog destinations for web: every dialog is a [Route] with `DialogPage()`
 * metadata, rendered unconditionally by its entry. The library dialogs call
 * dismiss before confirm, so confirms here only perform the action.
 */
internal fun EntryProviderScope<Route>.webDialogEntries(
    viewModel: WebViewModel,
    backStack: NavBackStack<Route>,
) {
    entry<Route.NewFolderDialog>(metadata = DialogPage()) {
        TextInputDialog(
            title = stringResource(R.string.new_folder),
            placeholder = stringResource(R.string.folder_name),
            confirmLabel = stringResource(UiR.string.create),
            dismissLabel = stringResource(UiR.string.cancel),
            confirmEnabled = { it.isNotBlank() },
            onConfirm = { viewModel.createFolder(it.trim()) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.DeleteBookmarkDialog>(metadata = DialogPage()) { route ->
        ConfirmDialog(
            title = stringResource(R.string.delete_bookmark),
            message = route.title.ifBlank { route.url },
            confirmLabel = stringResource(UiR.string.delete),
            dismissLabel = stringResource(UiR.string.cancel),
            destructive = true,
            onConfirm = {
                viewModel.removeBookmark(
                    Bookmark(id = route.bookmarkId, url = route.url, title = route.title, createdAt = 0L),
                )
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.DeleteFolderDialog>(metadata = DialogPage()) { route ->
        ConfirmDialog(
            title = stringResource(R.string.delete_folder_2),
            message = stringResource(R.string.bookmarks_inside_will_also_be_deleted, route.folderName),
            confirmLabel = stringResource(UiR.string.delete),
            dismissLabel = stringResource(UiR.string.cancel),
            destructive = true,
            onConfirm = {
                viewModel.deleteFolder(BookmarkFolder(id = route.folderId, name = route.folderName, createdAt = 0L))
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.ClearHistoryDialog>(metadata = DialogPage()) {
        ConfirmDialog(
            title = stringResource(R.string.clear_history),
            message = stringResource(R.string.this_will_permanently_delete_your_browsi),
            confirmLabel = stringResource(UiR.string.clear),
            dismissLabel = stringResource(UiR.string.cancel),
            destructive = true,
            onConfirm = { viewModel.clearHistory() },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.CacheModeDialog>(metadata = DialogPage()) {
        SingleChoiceDialog(
            title = stringResource(R.string.cache_mode),
            options = CacheMode.entries,
            selected = viewModel.cacheMode,
            label = { it.title },
            supportingLabel = { it.description },
            onSelect = { viewModel.updateCacheMode(it) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.SearchEngineDialog>(metadata = DialogPage()) {
        SingleChoiceDialog(
            title = stringResource(R.string.search_engine),
            options = SearchEngine.PICKABLE,
            selected = viewModel.searchEngine,
            label = { it.displayName },
            supportingLabel = { it.homepage },
            onSelect = { viewModel.updateSearchEngine(it) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.ClearBrowsingDataDialog>(metadata = DialogPage()) {
        ClearBrowsingDataDialogHost(viewModel, backStack)
    }
}

@Composable
private fun ClearBrowsingDataDialogHost(
    viewModel: WebViewModel,
    backStack: NavBackStack<Route>,
) {
    val context = LocalContext.current
    ConfirmDialog(
        title = stringResource(R.string.clear_browsing_data_2),
        message = stringResource(R.string.clears_cookies_cache_storage_history_dow),
        confirmLabel = stringResource(UiR.string.clear),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }.onFailure { Log.error("WebDialogEntries", "clear cookies failed", it) }
            runCatching { WebStorage.getInstance().deleteAllData() }
                .onFailure { Log.error("WebDialogEntries", "clear web storage failed", it) }
            runCatching { WebView(context).apply { clearCache(true); destroy() } }
                .onFailure { Log.error("WebDialogEntries", "clear web cache failed", it) }
            viewModel.clearHistory()
            viewModel.clearAllDownloads()
            viewModel.clearAllSiteData()
        },
        onDismiss = { backStack.pop() },
    )
}

