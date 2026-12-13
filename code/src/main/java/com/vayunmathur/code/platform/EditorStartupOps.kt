package com.vayunmathur.code.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.code.data.EditorInitialSnapshot
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private const val STARTUP_OPS_TAG = "EditorStartupOps"

/** Test seam: invoked before reading a restored session tab from disk. */
internal var beforeRestoreTabReadForTest: (suspend (File) -> Unit)? = null

/** Test seam: invoked before listing a restored saved folder from disk. */
internal var beforeRestoreFolderLoadForTest: (suspend (File) -> Unit)? = null

/** Remaining startup work to run asynchronously once the active tab is ready. */
internal data class DeferredWorkspaceRestore(
    val folderPath: String?,
    val savedOrder: Map<String, Int>,
    val remainingPaths: List<String>,
)

/** Result of synchronously restoring the single active session tab. */
internal data class ActiveTabRestoreResult(
    val savedOrder: Map<String, Int>,
    val remainingPaths: List<String>,
)

/** Applies all preference, credential, snippet, recent-file, and fold-state fields from one snapshot. */
internal fun EditorViewModel.applyInitialSnapshot(snapshot: EditorInitialSnapshot) {
    softWrap = snapshot.softWrap
    fontSizeState.intValue = snapshot.fontSize
    tabWidthState.intValue = snapshot.tabWidth
    themeModeState.value = snapshot.themeMode
    autoIndentState.value = snapshot.autoIndent
    autoCloseBracketsState.value = snapshot.autoCloseBrackets
    autoSaveState.value = snapshot.autoSave
    trimTrailingOnSaveState.value = snapshot.trimTrailingOnSave
    finalNewlineOnSaveState.value = snapshot.finalNewlineOnSave
    editorThemeState.value = snapshot.editorTheme
    experimentalEditorState.value = snapshot.experimentalEditor
    showWhitespaceState.value = snapshot.showWhitespace
    showIndentGuidesState.value = snapshot.showIndentGuides
    showMinimapState.value = snapshot.showMinimap
    gitUsernameState.value = snapshot.gitUsername
    gitTokenState.value = snapshot.gitToken
    gitAuthorNameState.value = snapshot.gitAuthorName
    gitAuthorEmailState.value = snapshot.gitAuthorEmail
    for (path in snapshot.recentFiles) {
        if (path !in recentPaths && recentPaths.size < MAX_RECENT_FILES) {
            recentPaths.add(path)
        }
    }
    userSnippets.addAll(snapshot.userSnippets)
    snapshot.foldState.forEach { (path, lines) -> foldStateByPath[path] = lines.toSet() }
    // Apply to any tabs already opened before the snapshot finished loading.
    for (tab in tabs) {
        val path = tab.file?.absolutePath ?: continue
        foldStateByPath[path]?.let { tab.foldedHeaders = it }
    }
}

/**
 * Restores only the active tab ([sessionCurrent], or the first valid saved path if absent/missing)
 * so startup can leave `Route.Loading` without reading every saved tab from disk.
 */
internal suspend fun EditorViewModel.restoreActiveSessionTab(
    sessionPaths: List<String>,
    sessionCurrent: String?,
): ActiveTabRestoreResult {
    val uniquePaths = sessionPaths.distinct()
    if (uniquePaths.isEmpty()) return ActiveTabRestoreResult(emptyMap(), emptyList())
    val savedOrder = uniquePaths.withIndex().associate { (index, path) -> path to index }
    val candidates = buildActiveCandidates(uniquePaths, sessionCurrent)
    val attempted = HashSet<String>()
    var restoredActive = false
    for (path in candidates) {
        attempted.add(path)
        if (restoreSingleActiveCandidate(path, savedOrder)) {
            restoredActive = true
            break
        }
    }
    if (restoredActive) scheduleDiagnostics()
    return ActiveTabRestoreResult(
        savedOrder = savedOrder,
        remainingPaths = uniquePaths.filterNot { it in attempted },
    )
}

/** Launches background restoration of the saved folder and any inactive session tabs. */
internal fun EditorViewModel.launchDeferredRestore(deferred: DeferredWorkspaceRestore) {
    val folderPath = deferred.folderPath
    if (folderPath != null) {
        folderRestoreJob = viewModelScope.launch { restoreSavedFolder(folderPath) }
    }
    if (deferred.remainingPaths.isNotEmpty()) {
        backgroundTabsRestoring = true
        sessionModifiedDuringRestore = false
        sessionRestoreJob =
            viewModelScope.launch {
                try {
                    restoreInactiveSessionTabs(deferred.savedOrder, deferred.remainingPaths)
                } finally {
                    backgroundTabsRestoring = false
                }
                if (sessionModifiedDuringRestore) {
                    sessionModifiedDuringRestore = false
                    saveSession()
                }
            }
    }
}

/**
 * Inserts a restored [tab] at its saved-session position while keeping [EditorViewModel.currentIndex],
 * [EditorViewModel.secondaryIndex], and any tabs opened meanwhile pointing to the same buffers.
 */
internal fun EditorViewModel.insertRestoredTab(
    tab: OpenTab,
    savedRank: Int,
    savedOrder: Map<String, Int>,
): Int {
    val existing = tabs.indexOfFirst { it.key == tab.key }
    if (existing >= 0) return existing
    val insertAt = findRestoredInsertIndex(savedRank, savedOrder)
    tabs.add(insertAt, tab)
    if (currentIndex >= insertAt) {
        currentIndex++
    } else if (currentIndex < 0) {
        currentIndex = insertAt
    }
    secondaryIndex?.let { sec ->
        if (sec >= insertAt) secondaryIndex = sec + 1
    }
    return insertAt
}

private suspend fun EditorViewModel.restoreSingleActiveCandidate(
    path: String,
    savedOrder: Map<String, Int>,
): Boolean {
    val existing = tabs.indexOfFirst { it.key == path }
    if (existing >= 0) {
        if (currentIndex < 0) currentIndex = existing
        return true
    }
    val tab = restoreFileTab(path) ?: return false
    insertRestoredTab(tab, savedOrder.getValue(path), savedOrder)
    return true
}

private suspend fun EditorViewModel.restoreInactiveSessionTabs(
    savedOrder: Map<String, Int>,
    remainingPaths: List<String>,
) {
    for (path in remainingPaths) {
        if (tabs.none { it.key == path }) {
            val tab = restoreFileTab(path)
            if (tab != null) {
                val hadSelection = currentIndex >= 0
                insertRestoredTab(tab, savedOrder.getValue(path), savedOrder)
                if (!hadSelection && currentIndex >= 0) scheduleDiagnostics()
            }
        }
    }
}

private suspend fun EditorViewModel.restoreFileTab(path: String): OpenTab? {
    val file = File(path)
    beforeRestoreTabReadForTest?.invoke(file)
    val isFile = withContext(Dispatchers.IO) { file.isFile }
    if (!isFile) return null
    return makeFileTab(file)
}

private suspend fun EditorViewModel.restoreSavedFolder(stored: String) {
    val dir = File(stored)
    beforeRestoreFolderLoadForTest?.invoke(dir)
    if (rootDir != null) return
    val isDir = withContext(Dispatchers.IO) { dir.isDirectory }
    if (rootDir != null) return
    if (isDir) {
        try {
            loadFolder(dir)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(STARTUP_OPS_TAG, "Failed restoring saved folder", e)
            prefs.clearFolderPath()
        } catch (e: SecurityException) {
            Log.error(STARTUP_OPS_TAG, "Permission denied restoring saved folder", e)
            prefs.clearFolderPath()
        } catch (e: IllegalArgumentException) {
            Log.error(STARTUP_OPS_TAG, "Invalid saved folder path", e)
            prefs.clearFolderPath()
        }
    } else {
        prefs.clearFolderPath()
    }
}

private fun EditorViewModel.findRestoredInsertIndex(
    savedRank: Int,
    savedOrder: Map<String, Int>,
): Int {
    var lastSavedIndex = -1
    for (i in tabs.indices) {
        val rank = savedOrder[tabs[i].key] ?: continue
        if (rank > savedRank) return i
        lastSavedIndex = i
    }
    return lastSavedIndex + 1
}

private fun buildActiveCandidates(
    uniquePaths: List<String>,
    sessionCurrent: String?,
): List<String> =
    if (sessionCurrent != null && sessionCurrent in uniquePaths) {
        buildList(uniquePaths.size) {
            add(sessionCurrent)
            for (path in uniquePaths) {
                if (path != sessionCurrent) add(path)
            }
        }
    } else {
        uniquePaths
    }
