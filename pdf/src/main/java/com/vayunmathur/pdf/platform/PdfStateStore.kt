package com.vayunmathur.pdf.platform

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import com.vayunmathur.library.log.Log

/** Singleton holding per-document viewer page state with corruption recovery. */
object PdfStateStore {
    private const val TAG = "PdfStateStore"
    private const val PREFS_NAME = "pdf_viewer_state"
    private const val MAX_STORED_ENTRIES = 500
    private const val LAST_SEGMENT_LIMIT = 20
    private const val HASH_RADIX = 16

    private fun safeKey(uri: Uri): String {
        val uriStr = uri.toString()
        val hash = uriStr.hashCode().toString(HASH_RADIX)
        val last = uri.lastPathSegment?.take(LAST_SEGMENT_LIMIT)?.replace(Regex("[^a-zA-Z0-9_]"), "_") ?: "doc"
        return "safe_page_${last}_$hash"
    }

    private fun openPrefs(context: Context): SharedPreferences? =
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.onFailure { err ->
            Log.status(TAG, "Failed to open viewer preferences; falling back to defaults", err)
        }.getOrNull()

    // --- Safe (Rust) viewer: remember the first-visible page per document. ---

    /** Preloads the viewer state preferences file on a background thread. */
    fun warmUp(context: Context) {
        runCatching {
            openPrefs(context)?.all
        }.onFailure { err ->
            Log.status(TAG, "Failed to preload viewer preferences", err)
        }
    }

    fun saveSafePage(
        context: Context,
        uri: Uri,
        page: Int,
    ) {
        val prefs = openPrefs(context) ?: return
        val key = safeKey(uri)
        val clamped = page.coerceAtLeast(0)
        runCatching {
            val allKeys = prefs.all.keys
            prefs.edit {
                if (allKeys.size >= MAX_STORED_ENTRIES && key !in allKeys) {
                    val excess = allKeys.size - MAX_STORED_ENTRIES + 1
                    allKeys.take(excess).forEach { remove(it) }
                }
                putInt(key, clamped)
            }
        }.onFailure { err ->
            Log.status(TAG, "Failed to persist viewer page for $key; clearing corrupted prefs", err)
            runCatching { prefs.edit { clear() } }
        }
    }

    fun restoreSafePage(
        context: Context,
        uri: Uri,
    ): Int {
        val prefs = openPrefs(context) ?: return 0
        val key = safeKey(uri)
        return try {
            prefs.getInt(key, 0).coerceAtLeast(0)
        } catch (e: ClassCastException) {
            Log.status(TAG, "Corrupted page entry for $key; resetting to 0", e)
            runCatching { prefs.edit { remove(key) } }
            0
        }
    }
}
