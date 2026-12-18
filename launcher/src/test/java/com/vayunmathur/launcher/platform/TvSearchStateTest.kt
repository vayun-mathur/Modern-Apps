package com.vayunmathur.launcher.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvSearchStateTest {
    @Test
    fun `search filter matches installed TV apps case-insensitively`() {
        val apps =
            listOf(
                TvAppEntry("com.vayunmathur.youpipe", "YouPipe", leanback = true),
                TvAppEntry("com.vayunmathur.uniflix", "Uniflix", leanback = true),
                TvAppEntry("com.vayunmathur.home", "Home", leanback = true),
            )
        val state = TvHomeState(allInstalledApps = apps, showSearch = true, searchQuery = "you")
        assertTrue(state.showSearch)
        val matches = state.allInstalledApps.filter { it.label.contains(state.searchQuery, ignoreCase = true) }
        assertEquals(listOf("com.vayunmathur.youpipe"), matches.map { it.packageName })
        assertFalse(state.copy(showSearch = false, searchQuery = "").showSearch)
    }
}
