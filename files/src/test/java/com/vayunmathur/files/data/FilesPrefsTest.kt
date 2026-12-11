package com.vayunmathur.files.data

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.files.platform.SortBy
import com.vayunmathur.files.platform.ViewMode
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class FilesPrefsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `prefs recover from wrong-type and unknown-enum corruption with documented defaults`() {
        val raw = ctx.getSharedPreferences("corrupt-files-prefs", Context.MODE_PRIVATE)
        raw.edit(commit = true) {
            clear()
            putInt(FilesPrefs.KEY_SORT_BY, 42)
            putString(FilesPrefs.KEY_SORT_ASCENDING, "not-a-boolean")
            putString(FilesPrefs.KEY_VIEW_MODE, "INVALID_MODE")
            putInt(FilesPrefs.KEY_SHOW_HIDDEN, 1)
            putString(FilesPrefs.KEY_HAS_PROMPTED_NOTIFICATIONS, "yes")
            putString(FilesPrefs.KEY_BOOKMARKS, "not-a-set")
        }

        val prefs = FilesPrefs(raw)
        assertEquals(SortBy.NAME, prefs.sortBy)
        assertTrue(prefs.sortAscending)
        assertEquals(ViewMode.LIST, prefs.viewMode)
        assertFalse(prefs.showHidden)
        assertFalse(prefs.hasPromptedNotifications)
        assertEquals(emptySet(), prefs.bookmarks)

        // Corrupt keys were removed so subsequent writes persist cleanly.
        prefs.sortBy = SortBy.DATE
        prefs.sortAscending = false
        prefs.viewMode = ViewMode.GRID
        prefs.showHidden = true
        prefs.hasPromptedNotifications = true
        prefs.addBookmark("/storage/emulated/0/Documents")
        assertEquals(SortBy.DATE, prefs.sortBy)
        assertFalse(prefs.sortAscending)
        assertEquals(ViewMode.GRID, prefs.viewMode)
        assertTrue(prefs.showHidden)
        assertTrue(prefs.hasPromptedNotifications)
        assertEquals(setOf("/storage/emulated/0/Documents"), prefs.bookmarks)
        prefs.removeBookmark("/storage/emulated/0/Documents")
        assertEquals(emptySet(), prefs.bookmarks)
    }
}
