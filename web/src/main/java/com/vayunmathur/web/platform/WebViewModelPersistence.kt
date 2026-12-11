package com.vayunmathur.web.platform

import com.vayunmathur.library.log.Log
import com.vayunmathur.web.data.WebPrefs
import com.vayunmathur.web.data.WebSettingsPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val TAG = "WebViewModel"

// ---- Persistence ----

fun WebViewModel.onClearedPersist() { persistTabsSync() }

internal fun WebViewModel.persistTabs() {
    // Incognito windows leave no trace on disk, and pre-restore mutations (e.g. a cold-start
    // external intent) must not overwrite saved tabs before restorePersistedState finishes.
    if (incognito || !restoreCompleted) return
    // Snapshot Compose SnapshotStateList on the calling (main) thread to avoid concurrent
    // iteration races on Dispatchers.IO.
    val toSave = tabs.filter { !it.isPrivate }
    val savedActiveId = activeTabId?.takeIf { id -> toSave.any { it.id == id } }
        ?: toSave.lastOrNull()?.id
    val seq = persistSeq.incrementAndGet()
    scope.launch(Dispatchers.IO) {
        if (persistSeq.get() != seq) return@launch
        runCatching {
            WebPrefs.writeTabs(context, savedTabsKey, activeTabKey, toSave, savedActiveId)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "persistTabs failed", e)
        }
    }
}

internal fun WebViewModel.persistTabsSync() {
    // Incognito windows leave no trace on disk.
    if (incognito) return
    persistSeq.incrementAndGet()
    runCatching {
        if (!restoreCompleted && WebPrefs.hasSavedTabs(context, savedTabsKey)) return
        val toSave = tabs.filter { !it.isPrivate }
        // Private tabs are not saved, so their id must not be saved as the
        // active id either: restore would point at a tab that is not in the
        // saved list and leave the browser with no active tab. Fall back to
        // the last saved tab, which is the most recent non-private one.
        val savedActiveId = activeTabId?.takeIf { id -> toSave.any { it.id == id } }
            ?: toSave.lastOrNull()?.id
        WebPrefs.writeTabs(context, savedTabsKey, activeTabKey, toSave, savedActiveId)
    }.onFailure { e -> Log.error(TAG, "persistTabs failed", e) }
}

internal fun WebViewModel.persistPrefs() {
    val snapshot = WebSettingsPrefs(
        cacheMode = cacheMode,
        searchEngine = searchEngine,
        jsEnabled = jsEnabled,
        blockThirdPartyCookies = blockThirdPartyCookies,
        desktopMode = desktopMode,
        searchBarAtBottom = searchBarAtBottom,
        shields = shields,
    )
    scope.launch(Dispatchers.IO) {
        runCatching {
            WebPrefs.writeSettings(context, snapshot)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "persistPrefs failed", e)
        }
    }
}
