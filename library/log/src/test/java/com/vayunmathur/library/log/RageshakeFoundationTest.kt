package com.vayunmathur.library.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.io.path.createTempDirectory

class RageshakeFoundationTest {
    @Test
    fun breadcrumbBufferTracksRoutesAndBoundsRing() {
        BreadcrumbBuffer.clearForTest()
        BreadcrumbBuffer.updateRouteStack(listOf("Home", "Detail"))
        BreadcrumbBuffer.updateRouteStack(listOf("Home", "Detail"))
        BreadcrumbBuffer.record("message", "Saved\nitem", nowMillis = 1_700_000_000_000L)
        assertEquals(listOf("Home", "Detail"), BreadcrumbBuffer.currentRouteStack())
        val text = BreadcrumbBuffer.snapshotText()
        assertTrue(text.contains("[nav] Home -> Detail"))
        assertTrue(text.contains("[message] Saved item"))
        assertEquals(2, BreadcrumbBuffer.snapshot().size)
    }

    @Test
    fun contributorsSanitizeNamesAndIsolateErrors() {
        RageshakeContributors.clearForTest()
        RageshakeContributors.register("wear/link state") { "connected=true" }
        RageshakeContributors.register("broken") { error("boom") }
        val collected = RageshakeContributors.collectAll()
        assertEquals("connected=true\n", collected["wear_link_state"])
        assertTrue(collected["broken"]?.contains("contributor_error") == true)
        RageshakeContributors.unregister("broken")
        assertEquals(setOf("wear_link_state"), RageshakeContributors.collectAll().keys)
    }

    @Test
    fun logBufferPersistsAndRotatesPreviousSession() {
        val dir = createTempDirectory("logbuf-test").toFile()
        try {
            LogBuffer.clearForTest()
            LogBuffer.record("I", "Tag", "hello session 1", null)
            LogBuffer.persistSnapshot(dir)
            LogBuffer.rotateSessionLogs(dir)
            val prev = LogBuffer.readPreviousSessionText(dir)
            assertTrue(prev.contains("hello session 1"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
