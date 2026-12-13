package com.vayunmathur.files.platform

import android.app.Application
import android.os.StatFs
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.files.R
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

private const val TAG_HOME = "FilesHome"

/**
 * Home-screen state (storage meter, recents, bookmarks, categories) behind [FilesViewModel],
 * as a layer of the chain (see FilesCoreModel) so the ViewModel stays under the function cap.
 */
abstract class FilesHomeModel(
    application: Application,
    savedStateHandle: SavedStateHandle? = null,
) : FilesOptimizeModel(application, savedStateHandle),
    HomeActions {
    internal val storageState = MutableStateFlow<StorageInfo?>(null)
    val storage: StateFlow<StorageInfo?> = storageState.asStateFlow()

    internal val recentsState = MutableStateFlow<List<FileBrowserItem>>(emptyList())
    val recents: StateFlow<List<FileBrowserItem>> = recentsState.asStateFlow()

    private val hasLoadedRecentsState = MutableStateFlow(false)
    val hasLoadedRecents: StateFlow<Boolean> = hasLoadedRecentsState.asStateFlow()

    internal val bookmarksState = MutableStateFlow<List<FileBrowserItem>>(emptyList())
    val bookmarks: StateFlow<List<FileBrowserItem>> = bookmarksState.asStateFlow()

    private val hasLoadedState = MutableStateFlow(false)
    val hasLoaded: StateFlow<Boolean> = hasLoadedState.asStateFlow()

    private var homeLoadJob: Job? = null
    private var recentsLoadJob: Job? = null

    internal var storageReader: suspend () -> StorageInfo = { readStorage() }
    internal var bookmarksReader: suspend () -> List<FileBrowserItem> = { loadBookmarks() }
    internal var recentsReader: suspend () -> List<FileBrowserItem> = { queryRecentItems(getApplication()) }

    override fun loadHome() {
        homeLoadJob?.cancel()
        recentsLoadJob?.cancel()
        recentsLoadJob =
            viewModelScope.launch(Dispatchers.IO) {
                var cancelled = false
                try {
                    recentsState.value = recentsReader()
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                } finally {
                    if (!cancelled) hasLoadedRecentsState.value = true
                }
            }
        homeLoadJob =
            viewModelScope.launch(Dispatchers.IO) {
                var cancelled = false
                try {
                    coroutineScope {
                        val storageDeferred = async { storageReader() }
                        val bookmarksDeferred = async { bookmarksReader() }
                        storageState.value = storageDeferred.await()
                        bookmarksState.value = bookmarksDeferred.await()
                    }
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                } finally {
                    if (!cancelled) hasLoadedState.value = true
                }
            }
    }

    override fun goHome() {
        clearCategoryMode()
        clearSelection()
        trashSelectionState.value = emptySet()
        pendingPermanentDeleteState.value = null
        cancelDirectoryObserver()
        loadHome()
    }

    override fun openInternalStorage() {
        categoryTitleState.value = null
        navigateTo(rootDirectory)
    }

    override fun openBookmark(path: File) {
        categoryTitleState.value = null
        navigateTo(path)
    }

    override fun openCategory(category: FileCategory) {
        if (category == FileCategory.DOWNLOADS) {
            val downloads = File(rootDirectory, "Download")
            openBookmark(if (downloads.isDirectory) downloads else rootDirectory)
            return
        }
        zipPathState.value = null
        zipInternalPathState.value = ""
        currentCategoryState.value = category
        val label = getApplication<Application>().getString(categoryLabel(category))
        categoryTitleState.value = label
        clearSelection()
        cancelDirectoryObserver()
        loadDirectory()
    }

    override fun addBookmark(item: FileBrowserItem) {
        val path = item.realFile ?: return
        filesPrefs.addBookmark(path.absolutePath)
        bookmarksState.value =
            (
                bookmarksState.value.filterNot { it.realFile?.absolutePath == path.absolutePath } + item
            ).sortedBy { it.name.lowercase() }
        emit(getApplication<Application>().getString(R.string.bookmark_added))
    }

    override fun removeBookmark(path: File) {
        filesPrefs.removeBookmark(path.absolutePath)
        bookmarksState.value =
            bookmarksState.value.filterNot {
                it.realFile?.absolutePath == path.absolutePath
            }
    }

    /** Clears category/zip state before a home-screen reload. */
    private fun clearCategoryMode() {
        categoryTitleState.value = null
        currentCategoryState.value = null
        zipPathState.value = null
        zipInternalPathState.value = ""
    }

    private fun loadBookmarks(): List<FileBrowserItem> = loadBookmarkItems(filesPrefs.bookmarks)

    private fun readStorage(): StorageInfo =
        try {
            val stat = StatFs(rootDirectory.absolutePath)
            StorageInfo(totalBytes = stat.totalBytes, freeBytes = stat.availableBytes)
        } catch (e: IllegalArgumentException) {
            Log.status(TAG_HOME, "Could not stat external storage", e)
            StorageInfo(0, 0)
        } catch (e: SecurityException) {
            Log.status(TAG_HOME, "Permission denied reading storage stats", e)
            StorageInfo(0, 0)
        }
}

/** Label for a home-screen category shortcut. */
internal fun categoryLabel(category: FileCategory): Int =
    when (category) {
        FileCategory.IMAGES -> R.string.cat_images
        FileCategory.VIDEOS -> R.string.cat_videos
        FileCategory.AUDIO -> R.string.cat_audio
        FileCategory.DOCUMENTS -> R.string.cat_documents
        FileCategory.DOWNLOADS -> R.string.cat_downloads
    }
