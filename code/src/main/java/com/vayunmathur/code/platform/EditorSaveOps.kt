package com.vayunmathur.code.platform

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.viewModelScope
import com.vayunmathur.code.R
import com.vayunmathur.code.data.FileFiles
import com.vayunmathur.code.domain.TextEncoding
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

private const val SAVE_OPS_TAG = "EditorSaveOps"
internal const val AUTO_SAVE_DELAY_MS = 1500L

private sealed interface SaveOutcome {
    data object Superseded : SaveOutcome

    data object Failed : SaveOutcome

    data class Saved(
        val modified: Long,
        val length: Long,
    ) : SaveOutcome
}

/** Debounced auto-save: writes the current tab a short idle period after the last edit. */
internal fun EditorViewModel.scheduleAutoSave() {
    autoSaveJob?.cancel()
    autoSaveJob =
        viewModelScope.launch {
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
        val clamped =
            TextRange(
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
        val outcome =
            withContext(Dispatchers.IO + NonCancellable) {
                tab.saveMutex.withLock {
                    if (seq < tab.saveSeq) return@withLock SaveOutcome.Superseded
                    try {
                        FileFiles.writeBytes(file, bytes)
                        SaveOutcome.Saved(file.lastModified(), file.length())
                    } catch (e: IOException) {
                        Log.error(SAVE_OPS_TAG, "Failed saving '${tab.name}'", e)
                        SaveOutcome.Failed
                    } catch (e: SecurityException) {
                        Log.error(SAVE_OPS_TAG, "Permission denied saving '${tab.name}'", e)
                        SaveOutcome.Failed
                    }
                }
            }
        when (outcome) {
            is SaveOutcome.Saved -> {
                if (seq == tab.saveSeq) {
                    tab.savedText = textToSave
                    tab.changedOnDisk = false
                    tab.diskModified = outcome.modified
                    tab.diskLength = outcome.length
                    if (gitIsRepo) refreshGit()
                }
            }
            SaveOutcome.Failed -> AppMessages.show(context.getString(R.string.error_save_file, tab.name))
            SaveOutcome.Superseded -> Unit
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
    val snapshot =
        withContext(Dispatchers.IO) {
            if (file.exists()) file.lastModified() to file.length() else null
        } ?: return
    if (snapshot.first == tab.diskModified && snapshot.second == tab.diskLength) return
    if (tab.isDirty) tab.changedOnDisk = true else applyReload(tab)
}

/** Replaces [tab]'s buffer with the current disk contents and refreshes its snapshot. */
internal suspend fun EditorViewModel.applyReload(
    tab: OpenTab,
    reportFailure: Boolean = false,
) {
    val file = tab.file ?: return
    // A failed read must not wipe the buffer: keep the current text and snapshot untouched.
    val loaded = loadFile(file)
    if (loaded == null) {
        if (reportFailure) {
            AppMessages.show(context.getString(R.string.error_open_file, tab.name))
        }
        return
    }
    // The buffer is replaced wholesale: stale undo entries would resurrect the pre-reload
    // text (and, with auto-save on, overwrite the newer on-disk content), so drop them.
    val sel = tab.value.selection
    val newText = loaded.decoded.text
    tab.value =
        TextFieldValue(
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
