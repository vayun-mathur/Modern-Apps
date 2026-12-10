package com.vayunmathur.code.platform
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import com.vayunmathur.code.data.FileFiles
import com.vayunmathur.code.domain.TextEncoding

internal const val AUTO_SAVE_DELAY_MS = 1500L

/** Debounced auto-save: writes the current tab a short idle period after the last edit. */
internal fun EditorViewModel.scheduleAutoSave() {
    autoSaveJob?.cancel()
    autoSaveJob = viewModelScope.launch {
        delay(AUTO_SAVE_DELAY_MS)
        val tab = activeTab ?: return@launch
        if (tab.isDirty) saveTab(tab)
    }
}

/** Encodes [tab] with its stored charset/BOM/line-ending and writes it, refreshing the snapshot. */
internal fun EditorViewModel.saveTab(tab: OpenTab) {
    val file = tab.file ?: return // external read-only tabs have no save target
    var textToSave = tab.value.text
    if (trimTrailingOnSave) textToSave = trimTrailingWhitespace(textToSave)
    if (finalNewlineOnSave) textToSave = ensureFinalNewline(textToSave)
    // Reflect the transformed text back into the buffer so the tab isn't left "dirty".
    if (textToSave != tab.value.text) {
        val sel = tab.value.selection
        val clamped = TextRange(
            sel.start.coerceAtMost(textToSave.length),
            sel.end.coerceAtMost(textToSave.length),
        )
        tab.value = TextFieldValue(textToSave, clamped)
    }
    val bytes = TextEncoding.encode(textToSave, tab.charset, tab.lineEnding, tab.hadBom)
    val seq = ++tab.saveSeq
    viewModelScope.launch {
        // NonCancellable: a save the user asked for (e.g. Save-all in the exit guard, right
        // before the Activity finishes and this scope is cancelled) must not be abandoned
        // mid-write. Serialized per tab so an older save can never overwrite a newer one.
        val snapshot = withContext(Dispatchers.IO + NonCancellable) {
            tab.saveMutex.withLock {
                if (seq < tab.saveSeq) return@withLock null
                runCatching {
                    FileFiles.writeBytes(file, bytes)
                    file.lastModified() to file.length()
                }.getOrNull()
            }
        }
        if (snapshot != null && seq == tab.saveSeq) {
            tab.savedText = textToSave
            tab.changedOnDisk = false
            tab.diskModified = snapshot.first
            tab.diskLength = snapshot.second
            if (gitIsRepo) refreshGit()
        }
    }
}

/**
 * Compares each open file-backed tab against its on-disk snapshot (called on ON_RESUME and after
 * git actions). A clean tab is silently reloaded; a dirty tab raises its "changed on disk" banner.
 */
fun EditorViewModel.checkExternalChanges() {
    if (tabs.isEmpty()) return
    viewModelScope.launch {
        for (tab in tabs.toList()) checkTab(tab)
    }
}

private suspend fun EditorViewModel.checkTab(tab: OpenTab) {
    val file = tab.file ?: return
    val snapshot = withContext(Dispatchers.IO) {
        if (file.exists()) file.lastModified() to file.length() else null
    } ?: return
    if (snapshot.first == tab.diskModified && snapshot.second == tab.diskLength) return
    if (tab.isDirty) tab.changedOnDisk = true else applyReload(tab)
}

/** Replaces [tab]'s buffer with the current disk contents and refreshes its snapshot. */
internal suspend fun EditorViewModel.applyReload(tab: OpenTab) {
    val file = tab.file ?: return
    // A failed read must not wipe the buffer: keep the current text and snapshot untouched.
    val loaded = loadFile(file) ?: return
    // The buffer is replaced wholesale: stale undo entries would resurrect the pre-reload
    // text (and, with auto-save on, overwrite the newer on-disk content), so drop them.
    val sel = tab.value.selection
    val newText = loaded.decoded.text
    tab.value = TextFieldValue(
        newText,
        TextRange(sel.start.coerceAtMost(newText.length), sel.end.coerceAtMost(newText.length)),
    )
    tab.clearHistory()
    tab.savedText = loaded.decoded.text
    tab.charset = loaded.decoded.charset
    tab.lineEnding = loaded.decoded.lineEnding
    tab.hadBom = loaded.decoded.hadBom
    tab.diskModified = loaded.modified
    tab.diskLength = loaded.length
    tab.changedOnDisk = false
    scheduleDiagnostics()
}
