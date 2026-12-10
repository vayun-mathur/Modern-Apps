package com.vayunmathur.web.platform

import com.vayunmathur.library.log.Log
import com.vayunmathur.web.data.Bookmark
import com.vayunmathur.web.data.BookmarkFolder
import com.vayunmathur.web.data.HistoryEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val TAG = "WebViewModel"

// ---- History and bookmarks ----

fun WebViewModel.recordHistoryVisit(url: String, title: String, isPrivateTab: Boolean) {
    if (!BrowserUtils.isWebUrl(url)) return
    // The owning tab's privacy flag, not the active tab's: background tabs finish
    // loading while another tab is active, and the active tab may differ.
    if (isPrivateTab || incognito) return
    scope.launch {
        try {
            repository.history.upsert(HistoryEntry(url = url, title = title))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "recordHistory", e)
        }
    }
}

fun WebViewModel.addBookmark(url: String, title: String, folderId: Long? = null) {
    scope.launch {
        val entry = Bookmark(url = url, title = title, folderId = folderId)
        try {
            repository.bookmarks.upsert(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "addBookmark", e)
        }
    }
}

fun WebViewModel.removeBookmark(bookmark: Bookmark) {
    scope.launch { repository.bookmarks.delete(bookmark) }
}

fun WebViewModel.createFolder(name: String) {
    scope.launch {
        try {
            repository.bookmarks.upsertFolder(BookmarkFolder(name = name))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "createFolder", e)
        }
    }
}

fun WebViewModel.deleteFolder(folder: BookmarkFolder) {
    scope.launch {
        try {
            repository.bookmarks.deleteByFolder(folder.id)
            repository.bookmarks.deleteFolder(folder)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "deleteFolder", e)
        }
    }
}

fun WebViewModel.clearHistory() {
    scope.launch { repository.history.clearAll() }
}
