package com.vayunmathur.files.platform

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.FileObserver
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.files.R
import com.vayunmathur.files.data.FilesPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import com.vayunmathur.library.ui.R as UiR

/** A directory listing: folders first, then files. */
internal typealias DirListing = Pair<List<FileBrowserItem>, List<FileBrowserItem>>

/**
 * Shared browser state and cross-cutting helpers behind [FilesViewModel].
 *
 * The ViewModel is one inheritance chain (core → browse → edit → share → home → trash →
 * [FilesViewModel]) so every layer sees one `this`: a single view model for the UI, with
 * each class declaring few enough functions to stay under the function cap. State lives
 * here so layers never duplicate flows; layers only add behaviour.
 *
 * Layers never define `init` blocks — only [FilesViewModel] does, once everything exists.
 */
abstract class FilesCoreModel(
    application: Application,
    internal val savedStateHandle: SavedStateHandle? = null,
) : AndroidViewModel(application) {
    internal val filesPrefs: FilesPrefs = FilesPrefs(application)

    val rootDirectory: File = Environment.getExternalStorageDirectory()
    internal val downloadsDir: File get() = File(rootDirectory, "Download")

    private val isFilesGrantedState = MutableStateFlow(Environment.isExternalStorageManager())
    val isFilesGranted: StateFlow<Boolean> = isFilesGrantedState.asStateFlow()

    private val hasPromptedNotificationsState =
        MutableStateFlow(filesPrefs.hasPromptedNotifications)
    val hasPromptedNotifications: StateFlow<Boolean> =
        hasPromptedNotificationsState.asStateFlow()

    internal fun setFilesGranted(granted: Boolean) {
        isFilesGrantedState.value = granted
    }

    internal fun setNotificationsPromptedState() {
        hasPromptedNotificationsState.value = true
    }

    internal val currentDirectoryState = MutableStateFlow(rootDirectory)
    val currentDirectory: StateFlow<File> = currentDirectoryState.asStateFlow()

    internal val zipPathState = MutableStateFlow<File?>(null)
    val zipPath: StateFlow<File?> = zipPathState.asStateFlow()

    internal val zipInternalPathState = MutableStateFlow("")
    val zipInternalPath: StateFlow<String> = zipInternalPathState.asStateFlow()

    internal val zipOpenedState = MutableSharedFlow<File>(extraBufferCapacity = 4)

    /**
     * Emitted once an archive has been confirmed readable, so that navigation happens only for a zip
     * that actually opens. Validation is IO, so it cannot be done by the caller before navigating.
     */
    val zipOpened: SharedFlow<File> = zipOpenedState.asSharedFlow()

    internal val categoryTitleState = MutableStateFlow<String?>(null)
    val categoryTitle: StateFlow<String?> = categoryTitleState.asStateFlow()

    internal val currentCategoryState = MutableStateFlow<FileCategory?>(null)

    internal val entriesState =
        MutableStateFlow<DirListing>(
            emptyList<FileBrowserItem>() to emptyList(),
        )
    val entries: StateFlow<DirListing> = entriesState.asStateFlow()

    internal val selectedPathsState = MutableStateFlow<Set<FileBrowserItem>>(emptySet())
    val selectedPaths: StateFlow<Set<FileBrowserItem>> = selectedPathsState.asStateFlow()

    internal val snackbarMessagesFlow = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = snackbarMessagesFlow.asSharedFlow()

    internal val intentsFlow = MutableSharedFlow<Intent>(extraBufferCapacity = 4)
    val intents: SharedFlow<Intent> = intentsFlow.asSharedFlow()

    // ---- System trash ----
    internal val trashedItemsState = MutableStateFlow<List<FileBrowserItem>>(emptyList())
    val trashedItems: StateFlow<List<FileBrowserItem>> = trashedItemsState.asStateFlow()

    internal val trashSelectionState = MutableStateFlow<Set<FileBrowserItem>>(emptySet())
    val trashSelection: StateFlow<Set<FileBrowserItem>> = trashSelectionState.asStateFlow()

    /** Selection staged for the "Optimize space" confirmation dialog, or null when none is staged. */
    internal val pendingOptimizeState = MutableStateFlow<List<FileBrowserItem>?>(null)
    val pendingOptimize: StateFlow<List<FileBrowserItem>?> =
        pendingOptimizeState.asStateFlow()

    internal val pendingPermanentDeleteState = MutableStateFlow<List<FileBrowserItem>?>(null)
    val pendingPermanentDelete: StateFlow<List<FileBrowserItem>?> =
        pendingPermanentDeleteState.asStateFlow()

    internal val trashConsentRequestsFlow =
        MutableSharedFlow<PendingIntent>(
            extraBufferCapacity = 4,
        )

    /**
     * System trash/restore/delete consent requests. Every MediaStore trash mutation needs a
     * user-confirmed PendingIntent, so the UI fires these via StartIntentSenderForResult —
     * same shape as [installPermissionRequests].
     */
    val trashConsentRequests: SharedFlow<PendingIntent> =
        trashConsentRequestsFlow.asSharedFlow()

    /** Snackbar for the operation whose consent dialog just resolved. Set before emitting. */
    @Volatile
    internal var pendingTrashMessage: String? = null

    // ---- APK install ----

    /** The APK waiting to be installed once the user grants the "install unknown apps" permission. */
    @Volatile
    internal var pendingApkInstall: File? = null

    internal val installPermissionRequestsFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emitted when an APK was tapped but Files lacks permission to install; UI opens settings. */
    val installPermissionRequests: SharedFlow<Unit> = installPermissionRequestsFlow.asSharedFlow()

    private val directoryObserverJob =
        java.util.concurrent.atomic
            .AtomicReference<Job?>(null)
    private val directoryLoadJob =
        java.util.concurrent.atomic
            .AtomicReference<Job?>(null)

    // Guards against a stale reload (e.g. a FileObserver event that snapshots the
    // directory mid-deletion) overwriting a newer one. Only the latest load wins.
    private val loadGeneration = AtomicInteger(0)

    internal fun cancelDirectoryObserver() {
        directoryObserverJob.getAndSet(null)?.cancel()
    }

    internal fun isZipMode(): Boolean = zipPathState.value != null

    internal fun isCategoryMode(): Boolean = currentCategoryState.value != null

    internal fun emit(message: String) {
        viewModelScope.launch { snackbarMessagesFlow.emit(message) }
    }

    internal fun emitMoveFailed(error: IOException) {
        emitMoveFailedMessage(error.localizedMessage)
    }

    internal fun emitMoveFailed(error: IllegalArgumentException) {
        emitMoveFailedMessage(error.localizedMessage)
    }

    internal fun emitMoveFailedMessage(detail: String?) {
        val ctx = getApplication<Application>()
        val reason = detail?.takeIf { it.isNotBlank() } ?: ctx.getString(UiR.string.unknown)
        emit(ctx.getString(R.string.move_failed, reason))
    }

    internal fun loadDirectory() {
        val gen = loadGeneration.incrementAndGet()
        val zipFile = zipPathState.value
        val category = currentCategoryState.value
        val dir = currentDirectoryState.value
        val inner = zipInternalPathState.value
        val showHidden = showHiddenState.value
        val sort = sortByState.value
        val ascending = sortAscendingState.value
        val job =
            viewModelScope.launch(Dispatchers.IO) {
                val raw =
                    when {
                        zipFile != null -> listZipDirItems(zipFile, inner)
                        category != null ->
                            emptyList<FileBrowserItem>() to
                                queryCategoryItems(getApplication(), category)
                        else -> listRealDirItems(dir, showHidden)
                    }
                val sorted = sortListing(raw, sort, ascending)
                if (gen == loadGeneration.get()) {
                    entriesState.value = sorted
                }
            }
        directoryLoadJob.getAndSet(job)?.cancel()
    }

    internal fun restartObserver() {
        if (isZipMode() || isCategoryMode()) {
            cancelDirectoryObserver()
            return
        }
        val dir = currentDirectoryState.value
        val job =
            viewModelScope.launch {
                val observer =
                    object : FileObserver(dir, CREATE or DELETE or MOVED_FROM or MOVED_TO) {
                        override fun onEvent(
                            event: Int,
                            path: String?,
                        ) {
                            loadDirectory()
                        }
                    }
                observer.startWatching()
                try {
                    awaitCancellation()
                } finally {
                    observer.stopWatching()
                }
            }
        directoryObserverJob.getAndSet(job)?.cancel()
    }

    // ---- Sort state lives here so loadDirectory can apply it; behaviour in FilesBrowseModel. ----
    internal val sortByState = MutableStateFlow(filesPrefs.sortBy)
    val sortBy: StateFlow<SortBy> = sortByState.asStateFlow()

    internal val sortAscendingState = MutableStateFlow(filesPrefs.sortAscending)
    val sortAscending: StateFlow<Boolean> = sortAscendingState.asStateFlow()

    internal val viewModeState = MutableStateFlow(filesPrefs.viewMode)
    val viewMode: StateFlow<ViewMode> = viewModeState.asStateFlow()

    internal val searchQueryState =
        MutableStateFlow(
            savedStateHandle?.get<String>(STATE_SEARCH_QUERY).orEmpty(),
        )
    val searchQuery: StateFlow<String> = searchQueryState.asStateFlow()

    internal val isSearchActiveState =
        MutableStateFlow(
            savedStateHandle?.get<Boolean>(STATE_SEARCH_ACTIVE) ?: false,
        )
    val isSearchActive: StateFlow<Boolean> = isSearchActiveState.asStateFlow()

    /** Flattened recursive-search hits for [searchQuery] under the browsed folder. */
    internal val searchResultsState = MutableStateFlow<List<FilesSearchHit>>(emptyList())
    val searchResults: StateFlow<List<FilesSearchHit>> = searchResultsState.asStateFlow()

    /** True while the recursive walk for the current query is still running. */
    internal val isSearchLoadingState = MutableStateFlow(false)
    val isSearchLoading: StateFlow<Boolean> = isSearchLoadingState.asStateFlow()

    internal val showHiddenState = MutableStateFlow(filesPrefs.showHidden)
    val showHidden: StateFlow<Boolean> = showHiddenState.asStateFlow()

    // ---- Clipboard state lives here for the same reason; behaviour in FilesShareModel. ----
    internal val clipboardState = MutableStateFlow<List<File>>(emptyList())
    val clipboard: StateFlow<List<File>> = clipboardState.asStateFlow()

    internal val clipboardIsCutState = MutableStateFlow(false)
    val clipboardIsCut: StateFlow<Boolean> = clipboardIsCutState.asStateFlow()

    internal val incomingUrisState = MutableStateFlow<List<Uri>?>(null)
    val incomingUris: StateFlow<List<Uri>?> = incomingUrisState.asStateFlow()

    // ---- Trash operations are implemented by FilesTrashModel; stubs here so earlier layers ----
    // ---- (browse, edit) can call them polymorphically without knowing about that layer. ----
    internal abstract fun trashSelection()

    internal abstract fun confirmPendingPermanentDelete()

    internal abstract fun loadTrash()
}

internal const val STATE_SEARCH_QUERY = "files_search_query"
internal const val STATE_SEARCH_ACTIVE = "files_search_active"

internal fun sortListing(
    entries: DirListing,
    sortBy: SortBy,
    ascending: Boolean,
): DirListing =
    sortItemsList(entries.first, sortBy, ascending) to
        sortItemsList(entries.second, sortBy, ascending)

internal fun sortItemsList(
    items: List<FileBrowserItem>,
    sortBy: SortBy,
    ascending: Boolean,
): List<FileBrowserItem> {
    val cmp: Comparator<FileBrowserItem> =
        when (sortBy) {
            SortBy.NAME -> compareBy { it.name.lowercase() }
            SortBy.DATE -> compareBy { it.lastModified }
            SortBy.SIZE -> compareBy { it.size ?: -1L }
            SortBy.TYPE ->
                compareBy<FileBrowserItem> {
                    it.name.substringAfterLast('.', "").lowercase()
                }.thenBy { it.name.lowercase() }
        }
    val sorted = items.sortedWith(cmp)
    return if (ascending) sorted else sorted.reversed()
}

/**
 * Best-effort atomic move with a copy fallback, so a rename never half-completes.
 *
 * A move must never overwrite: [target] already existing is an error the caller
 * reports, leaving both files untouched. Callers that want a fresh name use
 * `uniqueDestination` first (paste, create), so refusing here does not change them.
 */
internal fun File.atomicMoveTo(target: File) {
    val srcPath = toPath().toAbsolutePath().normalize()
    val dstPath = target.toPath().toAbsolutePath().normalize()
    if (srcPath == dstPath || isSameParentAndExactName(target)) return
    if (isCaseOnlySameFile(srcPath, dstPath, target)) {
        moveCaseOnly(target)
        return
    }
    if (!java.nio.file.Files
            .isSymbolicLink(srcPath) &&
        isDirectory &&
        target.isSameOrDescendantOf(this)
    ) {
        throw IOException("Cannot move a folder into itself: $absolutePath")
    }
    checkMoveTargetAbsent(target)
    try {
        java.nio.file.Files.move(
            srcPath,
            dstPath,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
    } catch (e: java.nio.file.FileAlreadyExistsException) {
        throw e
    } catch (_: IOException) {
        // Cross-volume (or non-atomic) move: rename, else copy then delete the source.
        fallbackMoveTo(target)
    }
}

private fun File.canonicalParent(): File? = parentFile?.let { runCatching { it.canonicalFile }.getOrNull() }

private fun File.isSameParentAndExactName(target: File): Boolean {
    val srcParent = canonicalParent()
    val dstParent = target.canonicalParent()
    return srcParent != null && srcParent == dstParent && name == target.name
}

private fun File.isCaseOnlySameFile(
    srcPath: java.nio.file.Path,
    dstPath: java.nio.file.Path,
    target: File,
): Boolean {
    val srcParent = canonicalParent()
    val dstParent = target.canonicalParent()
    return srcParent != null &&
        srcParent == dstParent &&
        name.equals(target.name, ignoreCase = true) &&
        !java.nio.file.Files
            .isSymbolicLink(dstPath) &&
        runCatching {
            java.nio.file.Files
                .isSameFile(srcPath, dstPath)
        }.getOrDefault(false)
}

/** Case-only rename on a case-insensitive filesystem (same directory, same inode). */
private fun File.moveCaseOnly(target: File) {
    try {
        java.nio.file.Files.move(
            toPath(),
            target.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
    } catch (_: IOException) {
        renameViaTemp(target)
    }
}

private fun File.renameViaTemp(target: File) {
    val parent = parentFile ?: throw IOException("Cannot rename $absolutePath")
    val tmp = uniqueDestination(parent, ".rename_tmp_$name")
    val renamed = renameTo(tmp)
    if (!renamed || !tmp.renameTo(target)) {
        if (renamed) tmp.renameTo(this)
        throw IOException("Could not rename $absolutePath to ${target.name}")
    }
}

/** True when [path] equals [rootPath] or sits strictly beneath it (handles root `"/"`). */
internal fun isPathWithin(
    rootPath: String,
    path: String,
): Boolean {
    if (path == rootPath) return true
    val prefix = if (rootPath.endsWith(File.separator)) rootPath else rootPath + File.separator
    return path.startsWith(prefix)
}

/** True when this file resolves to [ancestor] itself or any path inside it. */
internal fun File.isSameOrDescendantOf(ancestor: File): Boolean {
    val ancestorPath = runCatching { ancestor.canonicalPath }.getOrDefault(ancestor.absolutePath)
    val path = runCatching { canonicalPath }.getOrDefault(absolutePath)
    return isPathWithin(ancestorPath, path)
}

/** Refuses a move whose destination already exists (including dangling symlinks). */
private fun File.checkMoveTargetAbsent(target: File) {
    if (java.nio.file.Files
            .exists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
    ) {
        throw java.nio.file.FileAlreadyExistsException(
            absolutePath,
            target.absolutePath,
            "destination already exists",
        )
    }
}

/**
 * Rename-or-copy fallback for a move `ATOMIC_MOVE` could not do. The copy never
 * overwrites, and the source is only deleted after it succeeds.
 */
private fun File.fallbackMoveTo(target: File) {
    // A concurrent creation may have landed while the atomic move was tried.
    checkMoveTargetAbsent(target)
    if (!renameTo(target)) {
        copyMoveTo(target)
    }
}

/** Copies this file or directory tree to [target], then deletes the source. */
private fun File.copyMoveTo(target: File) {
    copyTreeSafely(target)
    // Not deleteRecursively(): that follows a symlink inside the tree and
    // would delete the link target's contents outside the moved folder.
    if (isDirectory) deleteTreeWithoutFollowingLinks() else delete()
}

/**
 * Copies this file or directory tree to [target] without overwriting, rejecting
 * symlink cycles and removing any partial output on failure.
 */
internal fun File.copyTreeSafely(target: File) {
    checkMoveTargetAbsent(target)
    var createdRoot = false
    try {
        copyNodeSafely(target, mutableSetOf()) { createdRoot = true }
    } catch (e: java.nio.file.FileAlreadyExistsException) {
        // Root collision: never delete a pre-existing file/dir that raced us.
        // Child collision after we created the root: clean up our partial tree.
        if (createdRoot) target.deleteTreeWithoutFollowingLinks()
        throw e
    } catch (e: IOException) {
        target.deleteTreeWithoutFollowingLinks()
        throw e
    }
}

private fun File.copyNodeSafely(
    target: File,
    activeDirs: MutableSet<String>,
    onRootCreated: () -> Unit = {},
) {
    checkMoveTargetAbsent(target)
    if (!exists()) throw IOException("Source does not exist: $absolutePath")
    if (isDirectory) {
        copyDirectorySafely(target, activeDirs, onRootCreated)
    } else {
        target.parentFile?.mkdirs()
        java.nio.file.Files
            .copy(toPath(), target.toPath())
        onRootCreated()
    }
}

private fun File.copyDirectorySafely(
    target: File,
    activeDirs: MutableSet<String>,
    onRootCreated: () -> Unit,
) {
    val canon = canonicalPath
    if (!activeDirs.add(canon)) throw IOException("Symlink cycle detected: $absolutePath")
    try {
        target.parentFile?.mkdirs()
        java.nio.file.Files
            .createDirectory(target.toPath())
        onRootCreated()
        val children = listFiles() ?: throw IOException("Could not copy directory: $absolutePath")
        for (child in children) {
            child.copyNodeSafely(File(target, child.name), activeDirs)
        }
    } finally {
        activeDirs.remove(canon)
    }
}
