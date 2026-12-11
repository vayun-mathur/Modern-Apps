package com.vayunmathur.files.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.files.platform.SortBy
import com.vayunmathur.files.platform.ViewMode
import com.vayunmathur.library.log.Log

private const val TAG_PREFS = "FilesPrefs"
private const val PREFS_NAME = "files_prefs"

/**
 * Single preferences owner for `:files`, backed by `files_prefs.xml`.
 *
 * Every read guards against type/enum corruption (for example from a malformed backup or
 * older schema): a corrupt key is cleared and logged, and its documented default is returned
 * instead of throwing.
 */
class FilesPrefs(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    var sortBy: SortBy
        get() = readEnum(KEY_SORT_BY, SortBy.NAME, SortBy::valueOf)
        set(value) {
            prefs.edit { putString(KEY_SORT_BY, value.name) }
        }

    var sortAscending: Boolean
        get() = readBoolean(KEY_SORT_ASCENDING, true)
        set(value) {
            prefs.edit { putBoolean(KEY_SORT_ASCENDING, value) }
        }

    var viewMode: ViewMode
        get() = readEnum(KEY_VIEW_MODE, ViewMode.LIST, ViewMode::valueOf)
        set(value) {
            prefs.edit { putString(KEY_VIEW_MODE, value.name) }
        }

    var showHidden: Boolean
        get() = readBoolean(KEY_SHOW_HIDDEN, false)
        set(value) {
            prefs.edit { putBoolean(KEY_SHOW_HIDDEN, value) }
        }

    var hasPromptedNotifications: Boolean
        get() = readBoolean(KEY_HAS_PROMPTED_NOTIFICATIONS, false)
        set(value) {
            prefs.edit { putBoolean(KEY_HAS_PROMPTED_NOTIFICATIONS, value) }
        }

    val bookmarks: Set<String>
        get() =
            try {
                // Return a fresh copy so callers never mutate SharedPreferences' cached set.
                prefs.getStringSet(KEY_BOOKMARKS, emptySet())?.toSet().orEmpty()
            } catch (e: ClassCastException) {
                recoverCorruptKey(KEY_BOOKMARKS, e)
                emptySet()
            }

    fun addBookmark(path: String): Set<String> {
        val updated = bookmarks + path
        prefs.edit { putStringSet(KEY_BOOKMARKS, updated) }
        return updated
    }

    fun removeBookmark(path: String): Set<String> {
        val updated = bookmarks - path
        prefs.edit { putStringSet(KEY_BOOKMARKS, updated) }
        return updated
    }

    private fun readBoolean(
        key: String,
        default: Boolean,
    ): Boolean =
        try {
            prefs.getBoolean(key, default)
        } catch (e: ClassCastException) {
            recoverCorruptKey(key, e)
            default
        }

    private fun <E : Enum<E>> readEnum(
        key: String,
        default: E,
        parse: (String) -> E,
    ): E =
        try {
            val raw = prefs.getString(key, null)
            if (raw == null) default else parse(raw)
        } catch (e: ClassCastException) {
            recoverCorruptKey(key, e)
            default
        } catch (e: IllegalArgumentException) {
            recoverCorruptKey(key, e)
            default
        }

    private fun recoverCorruptKey(
        key: String,
        error: RuntimeException,
    ) {
        Log.status(TAG_PREFS, "Recovering corrupt preference key '$key'", error)
        prefs.edit { remove(key) }
    }

    internal companion object {
        const val KEY_SORT_BY = "sort_by"
        const val KEY_SORT_ASCENDING = "sort_ascending"
        const val KEY_VIEW_MODE = "view_mode"
        const val KEY_SHOW_HIDDEN = "show_hidden"
        const val KEY_HAS_PROMPTED_NOTIFICATIONS = "has_prompted_notifications"
        const val KEY_BOOKMARKS = "bookmarks"
    }
}
