package com.vayunmathur.library.wearlink.conduit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConduitSyncTest {
    @Test
    fun `trigger matches only the contract action and the app's own appId`() {
        assertTrue(ConduitSync.isTrigger(ConduitSync.ACTION, "contacts", "contacts"))
        assertFalse(ConduitSync.isTrigger(ConduitSync.ACTION, "notes", "contacts"))
        assertFalse(ConduitSync.isTrigger(ConduitSync.ACTION, "", "contacts"))
        assertFalse(ConduitSync.isTrigger("com.example.OTHER", "contacts", "contacts"))
        assertFalse(ConduitSync.isTrigger(null, "contacts", "contacts"))
    }

    @Test
    fun `default package is derived from the appId`() {
        assertEquals("com.vayunmathur.contacts", ConduitSync.defaultPackage("contacts"))
    }

    @Test
    fun `dispatch goes only to registered apps and tolerates absent ones`() {
        val sent = mutableListOf<Pair<String, String>>()
        val dispatcher =
            ConduitSyncDispatcher { appId, pkg ->
                if (pkg == "com.vayunmathur.gone") throw RuntimeException("absent")
                if (pkg == "com.vayunmathur.uninstalled") return@ConduitSyncDispatcher false
                sent.add(appId to pkg)
                true
            }
        val delivered =
            dispatcher.dispatchAll(
                mapOf(
                    "contacts" to "com.vayunmathur.contacts",
                    "gone" to "com.vayunmathur.gone",
                    "uninstalled" to "com.vayunmathur.uninstalled",
                ),
            )
        assertEquals(listOf("contacts" to "com.vayunmathur.contacts"), sent)
        assertEquals(listOf("contacts"), delivered)
    }

    @Test
    fun `newly registered computes the diff against the previous set`() {
        assertEquals(setOf("notes"), ConduitSync.newlyRegistered(setOf("contacts"), setOf("contacts", "notes")))
        assertEquals(emptySet(), ConduitSync.newlyRegistered(setOf("contacts"), setOf("contacts")))
        assertEquals(setOf("contacts"), ConduitSync.newlyRegistered(emptySet(), setOf("contacts")))
    }
}
