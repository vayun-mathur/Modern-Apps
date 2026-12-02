package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.appstore.AppHitData
import com.vayunmathur.library.intents.appstore.AppUpdatesData
import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import com.vayunmathur.openassistant.domain.ToolRisk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Host-side caps and read-only classification of the AppStore tools:
 * summaries are truncated on this side too, and no install/update/uninstall
 * tool may ever be registered for the appstore.
 */
class AppStoreToolsTest {

    @Test
    fun appStoreToolsAreReadOnlyAndInstallFree() {
        val appStore = ASSISTANT_TOOL_SPECS.filter { it.name.startsWith("appstore_") }
        assertEquals(setOf("appstore_search_apps", "appstore_get_updates"), appStore.map { it.name }.toSet())
        for (spec in appStore) {
            assertEquals(ToolRisk.READ, spec.risk, spec.name)
        }
        val forbidden = listOf("install", "uninstall", "download", "purchase", "checkout")
        for (spec in appStore) {
            for (word in forbidden) {
                assertTrue(word !in spec.name, spec.name)
            }
        }
    }

    @Test
    fun searchSummaryCapsHitsAndSummaryLength() {
        val hits = (1..15).map { AppHitData("com.example.$it", "App$it", "x".repeat(300)) }
        val lines = summarizeAppStoreApps(hits).lines()
        assertEquals(10, lines.size)
        assertTrue(lines.all { it.length <= "App10: ".length + 120 }, lines.first())
        assertEquals("No apps found", summarizeAppStoreApps(emptyList()))
    }

    @Test
    fun updatesSummaryShowsFullCountAndAtMostTenNames() {
        val updates = AppUpdatesData(count = 15, names = (1..15).map { "Upd$it" })
        val text = summarizeAppStoreUpdates(updates)
        assertTrue(text.startsWith("15 app update(s) available:"), text)
        assertTrue("Upd10" in text, text)
        assertTrue("Upd11" !in text, text)
        assertEquals("No app updates available", summarizeAppStoreUpdates(AppUpdatesData()))
    }
}
