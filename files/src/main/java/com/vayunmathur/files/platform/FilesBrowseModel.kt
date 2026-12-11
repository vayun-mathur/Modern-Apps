package com.vayunmathur.files.platform

import android.app.Application
import android.os.Environment
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Selection, listing, sort/view/search, and structural edits behind [FilesViewModel].
 *
 * Second layer of the chain (see FilesCoreModel): navigation, selection, sort, and file
 * mutations. Sort persistence stays next to the comparators it feeds.
 */
abstract class FilesBrowseModel(
    application: Application,
    savedStateHandle: SavedStateHandle? = null,
) : FilesCoreModel(application, savedStateHandle),
    SelectionActions,
    NavigationActions,
    BrowseViewActions {
    // ---- Selection (only valid in real FS mode) ----
    override fun clearSelection() {
        if (selectedPathsState.value.isNotEmpty()) selectedPathsState.value = emptySet()
    }

    override fun addToSelection(item: FileBrowserItem) {
        if (isZipMode()) return
        selectedPathsState.value = selectedPathsState.value + item
    }

    override fun toggleSelection(item: FileBrowserItem) {
        if (isZipMode()) return
        val current = selectedPathsState.value
        selectedPathsState.value =
            if (current.any { it.key == item.key }) {
                current.filterNot { it.key == item.key }.toSet()
            } else {
                current + item
            }
    }

    override fun selectAll() {
        if (isZipMode()) return
        val (dirs, files) = entriesState.value
        selectedPathsState.value = (dirs + files).toSet()
    }

    // ---- Sort, view mode, search ----
    override fun setSortBy(sortBy: SortBy) {
        if (sortByState.value == sortBy) return
        sortByState.value = sortBy
        filesPrefs.sortBy = sortBy
        loadDirectory()
    }

    override fun toggleSortDirection() {
        setSortAscending(!sortAscendingState.value)
    }

    override fun setSortAscending(ascending: Boolean) {
        if (sortAscendingState.value == ascending) return
        sortAscendingState.value = ascending
        filesPrefs.sortAscending = ascending
        loadDirectory()
    }

    override fun toggleViewMode() {
        val next = if (viewModeState.value == ViewMode.LIST) ViewMode.GRID else ViewMode.LIST
        viewModeState.value = next
        filesPrefs.viewMode = next
    }

    override fun setSearchActive(active: Boolean) {
        isSearchActiveState.value = active
        savedStateHandle?.set(STATE_SEARCH_ACTIVE, active)
        if (!active) {
            searchQueryState.value = ""
            savedStateHandle?.set(STATE_SEARCH_QUERY, "")
            searchResultsState.value = emptyList()
            isSearchLoadingState.value = false
        }
    }

    override fun setSearchQuery(query: String) {
        searchQueryState.value = query
        savedStateHandle?.set(STATE_SEARCH_QUERY, query)
    }

    /**
     * Recursive search behind [setSearchQuery]: while a non-blank query is
     * active in a real folder, walk that folder (never the whole device, and
     * never inside a zip or a MediaStore category, which keep the old
     * current-listing filter). Debounced, and `collectLatest` cancels the
     * previous walk on Dispatchers.IO as soon as the query or folder changes.
     * Started once from [FilesViewModel]'s init.
     */
    @OptIn(FlowPreview::class)
    fun startSearchPipeline() {
        viewModelScope.launch {
            combine(
                searchQueryState,
                currentDirectoryState,
                zipPathState,
                categoryTitleState,
                showHiddenState,
            ) { query, dir, zip, category, hidden ->
                SearchRequest(query, dir, zip != null, category != null, hidden)
            }.debounce(SEARCH_DEBOUNCE_MS)
                .distinctUntilChanged()
                .collectLatest { request ->
                    if (request.query.isBlank() || request.isVirtual) {
                        searchResultsState.value = emptyList()
                        isSearchLoadingState.value = false
                        return@collectLatest
                    }
                    isSearchLoadingState.value = true
                    try {
                        searchResultsState.value =
                            withContext(Dispatchers.IO) {
                                recursiveSearch(request.root, request.query, request.showHidden)
                            }
                    } finally {
                        isSearchLoadingState.value = false
                    }
                }
        }
    }

    override fun toggleHidden() {
        val next = !showHiddenState.value
        showHiddenState.value = next
        filesPrefs.showHidden = next
        loadDirectory()
    }

    /**
     * Apply the sensible default sort when *entering* a folder: the Downloads folder shows
     * newest-first (by date), which is what people usually want there; every other folder
     * uses the persisted global sort. This only sets the in-memory sort, so an explicit
     * choice via the menu (which persists) still wins while you stay in the folder.
     */
    private fun applyDirDefaults(path: File) {
        if (path.absolutePath == downloadsDir.absolutePath) {
            sortByState.value = SortBy.DATE
            sortAscendingState.value = false
        } else {
            sortByState.value = filesPrefs.sortBy
            sortAscendingState.value = filesPrefs.sortAscending
        }
    }

    fun refreshPermissions() {
        val granted = Environment.isExternalStorageManager()
        if (isFilesGranted.value != granted) {
            setFilesGranted(granted)
            if (granted) {
                loadDirectory()
                loadHome()
            }
        }
    }

    fun setNotificationsPrompted() {
        filesPrefs.hasPromptedNotifications = true
        setNotificationsPromptedState()
    }

    open fun loadHome() {}

    // ---- Navigation ----
    override fun navigateTo(path: File) {
        if (isZipMode()) {
            zipPathState.value = null
            zipInternalPathState.value = ""
        }
        categoryTitleState.value = null
        currentCategoryState.value = null
        currentDirectoryState.value = path
        applyDirDefaults(path)
        clearSelection()
        trashSelectionState.value = emptySet()
        pendingPermanentDeleteState.value = null
        loadDirectory()
        restartObserver()
    }

    override fun navigateIntoZipDir(dirName: String) {
        val current = zipInternalPathState.value
        val newPath = if (current.isEmpty()) dirName else "$current/$dirName"
        zipInternalPathState.value = newPath
        clearSelection()
        loadDirectory()
    }

    override fun navigateToZipInternalPath(fullInternalPath: String) {
        zipInternalPathState.value = fullInternalPath
        clearSelection()
        loadDirectory()
    }

    override fun navigateToZipParentRealFolder(target: File) {
        // breadcrumb click on real-FS part while in zip mode → exit zip
        navigateTo(target)
    }

    /**
     * Back within a screen, not between screens.
     *
     * Directory, archive and category traversal used to live here, walking the location state by
     * hand. That is the navigation back stack's job now - one entry per level - and doing it in both
     * places meant the predictive-back preview showed one destination while this produced another.
     * What is left is the part that is genuinely not navigation: dismissing a selection.
     */
    override fun handleBack(): Boolean {
        if (selectedPathsState.value.isNotEmpty()) {
            clearSelection()
            return true
        }
        return false
    }

    /** Loads a location inside an archive. Called by the navigation layer for a `Route.Zip`. */
    override fun showZip(
        zip: File,
        internalPath: String,
    ) {
        categoryTitleState.value = null
        currentCategoryState.value = null
        zipPathState.value = zip
        zipInternalPathState.value = internalPath
        currentDirectoryState.value = File("/") // placeholder not used in zip mode
        clearSelection()
        loadDirectory()
        restartObserver()
    }

    /** Reloads the system-trash listing. Called by the navigation layer for a `Route.Trash`. */
    override fun showTrash() {
        categoryTitleState.value = null
        currentCategoryState.value = null
        zipPathState.value = null
        zipInternalPathState.value = ""
        clearSelection()
        cancelDirectoryObserver()
        loadTrash()
    }
}

/** One debounced search-pipeline request; virtual (zip/category) scopes skip the walk. */
private data class SearchRequest(
    val query: String,
    val root: File,
    val inZip: Boolean,
    val inCategory: Boolean,
    val showHidden: Boolean,
) {
    val isVirtual: Boolean get() = inZip || inCategory
}
