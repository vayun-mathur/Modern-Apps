package com.vayunmathur.web.platform

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.web.R
import com.vayunmathur.web.data.Bookmark
import com.vayunmathur.web.data.BookmarkFolder
import com.vayunmathur.web.data.HistoryEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val TAG = "WebViewModel"

// ---- History and bookmarks ----

fun WebViewModel.recordHistoryVisit(url: String, title: String, isPrivateTab: Boolean) {
    if (!BrowserUtils.isWebUrl(url)) return
    // The owning tab's privacy flag, not the active tab's: background tabs finish
    // loading while another tab is active, and the active tab may differ.
    if (isPrivateTab || incognito) return
    scope.launch(Dispatchers.IO) {
        runCatching {
            repository.history.upsert(HistoryEntry(url = url, title = title))
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "recordHistory", e)
        }
    }
}

fun WebViewModel.addBookmark(url: String, title: String, folderId: Long? = null) {
    scope.launch(Dispatchers.IO) {
        val entry = Bookmark(url = url, title = title, folderId = folderId)
        runCatching {
            repository.bookmarks.upsert(entry)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "addBookmark", e)
            AppMessages.show(context.getString(R.string.bookmark_save_failed))
        }
    }
}

fun WebViewModel.removeBookmark(bookmark: Bookmark) {
    scope.launch(Dispatchers.IO) {
        runCatching {
            repository.bookmarks.delete(bookmark)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "removeBookmark", e)
            AppMessages.show(context.getString(R.string.bookmark_delete_failed))
        }
    }
}

fun WebViewModel.createFolder(name: String) {
    scope.launch(Dispatchers.IO) {
        runCatching {
            repository.bookmarks.upsertFolder(BookmarkFolder(name = name))
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "createFolder", e)
            AppMessages.show(context.getString(R.string.folder_create_failed))
        }
    }
}

fun WebViewModel.deleteFolder(folder: BookmarkFolder) {
    scope.launch(Dispatchers.IO) {
        runCatching {
            repository.bookmarks.deleteByFolder(folder.id)
            repository.bookmarks.deleteFolder(folder)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "deleteFolder", e)
            AppMessages.show(context.getString(R.string.folder_delete_failed))
        }
    }
}

fun WebViewModel.clearHistory() {
    scope.launch(Dispatchers.IO) {
        runCatching {
            repository.history.clearAll()
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "clearHistory", e)
            AppMessages.show(context.getString(R.string.history_clear_failed))
        }
    }
}
