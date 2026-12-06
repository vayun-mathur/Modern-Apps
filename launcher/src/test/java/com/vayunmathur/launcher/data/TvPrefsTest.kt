package com.vayunmathur.launcher.data

import androidx.test.core.app.ApplicationProvider
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Tests for [TvPrefs]: row order round-trip through
 * DataStore, starting from [TvSettings] defaults.
 */
@RunWith(RobolectricTestRunner::class)
class TvPrefsTest {

    private fun prefs(): TvPrefs {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return TvPrefs(ctx)
    }

    @BeforeTest
    fun clearStore() {
        // DataStore persists per context file: wipe it so tests are independent.
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.getSharedPreferences("tvlauncher_config.preferences_pb", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        java.io.File(ctx.filesDir.parent, "datastore/tvlauncher_config.preferences_pb").delete()
    }

    @Test fun orderRoundTrip() = runTest {
        val p = prefs()
        p.saveOrder(listOf("com.example.a", "com.example.b"))
        assertEquals(listOf("com.example.a", "com.example.b"), p.settings.first().appOrder)
    }

    @Test fun focusAndDisplayRoundTrip() = runTest {
        val p = prefs()
        p.saveLastFocused("com.example.b")
        p.saveShowLabels(false)
        p.saveEditHintSeen()
        val s = p.settings.first()
        assertEquals("com.example.b", s.lastFocusedPackage)
        assertEquals(false, s.showLabels)
        assertEquals(true, s.editHintSeen)
    }

    @Test fun orderOverwrite() = runTest {
        val p = prefs()
        p.saveOrder(listOf("com.example.a"))
        p.saveOrder(listOf("com.example.b", "com.example.c"))
        assertEquals(listOf("com.example.b", "com.example.c"), p.settings.first().appOrder)
    }
}
