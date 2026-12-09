package com.vayunmathur.web.platform

import android.content.Context
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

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
            val sp = context.getSharedPreferences("web_prefs", Context.MODE_PRIVATE)
            writePersistedTabs(sp, toSave, savedActiveId)
        }.onFailure { e -> Log.error(TAG, "persistTabs failed", e) }
    }
}

internal fun WebViewModel.persistTabsSync() {
    // Incognito windows leave no trace on disk.
    if (incognito) return
    persistSeq.incrementAndGet()
    runCatching {
        val sp = context.getSharedPreferences("web_prefs", Context.MODE_PRIVATE)
        if (!restoreCompleted && sp.contains(savedTabsKey)) return
        val toSave = tabs.filter { !it.isPrivate }
        // Private tabs are not saved, so their id must not be saved as the
        // active id either: restore would point at a tab that is not in the
        // saved list and leave the browser with no active tab. Fall back to
        // the last saved tab, which is the most recent non-private one.
        val savedActiveId = activeTabId?.takeIf { id -> toSave.any { it.id == id } }
            ?: toSave.lastOrNull()?.id
        writePersistedTabs(sp, toSave, savedActiveId)
    }.onFailure { e -> Log.error(TAG, "persistTabs failed", e) }
}

private fun WebViewModel.writePersistedTabs(
    sp: android.content.SharedPreferences,
    toSave: List<BrowserTab>,
    savedActiveId: String?,
) {
    sp.edit {
        putString(savedTabsKey, json.encodeToString(toSave))
        putString(activeTabKey, savedActiveId)
    }
}

internal fun WebViewModel.persistPrefs() {
    scope.launch(Dispatchers.IO) {
        runCatching {
            val sp = context.getSharedPreferences("web_prefs", Context.MODE_PRIVATE)
            sp.edit {
                putString(P_CACHE_MODE, cacheMode.name)
                putString(P_SEARCH_ENGINE, searchEngine.name)
                putBoolean(P_JS_ENABLED, jsEnabled)
                putBoolean(P_BLOCK_THIRD_PARTY, blockThirdPartyCookies)
                putBoolean(P_DESKTOP_MODE, desktopMode)
                putBoolean(P_SEARCH_BAR_BOTTOM, searchBarAtBottom)
                putString(P_SHIELD_LEVEL, shields.level?.name)
                putBoolean(P_SHIELD_TRACKERS, shields.blockTrackers != false)
                putBoolean(P_SHIELD_COSMETIC, shields.cosmeticFiltering != false)
                putBoolean(P_SHIELD_FINGERPRINT, shields.fingerprintProtection != false)
                putBoolean(P_SHIELD_HTTPS, shields.httpsUpgrade != false)
            }
        }.onFailure { e -> Log.error(TAG, "persistPrefs failed", e) }
    }
}
