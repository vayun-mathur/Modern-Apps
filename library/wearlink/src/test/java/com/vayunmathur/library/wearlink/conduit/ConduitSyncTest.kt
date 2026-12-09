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
    fun `package manager discovered app receives trigger without prior registration`() {
        val sent = mutableListOf<Pair<String, String>>()
        val dispatcher =
            ConduitSyncDispatcher(
                send = { appId, pkg ->
                    sent.add(appId to pkg)
                    true
                },
                discover = { listOf("com.vayunmathur.contacts") },
            )
        val delivered = dispatcher.dispatchAll(emptyMap())
        assertEquals(listOf("contacts" to "com.vayunmathur.contacts"), sent)
        assertEquals(listOf("contacts"), delivered)
    }

    @Test
    fun `registered and discovered app dedupes to one send`() {
        val sent = mutableListOf<Pair<String, String>>()
        val dispatcher =
            ConduitSyncDispatcher(
                send = { appId, pkg ->
                    sent.add(appId to pkg)
                    true
                },
                discover = { listOf("com.vayunmathur.contacts", "com.vayunmathur.notes") },
            )
        val delivered =
            dispatcher.dispatchAll(mapOf("contacts" to "com.vayunmathur.contacts"))
        assertEquals(
            listOf(
                "contacts" to "com.vayunmathur.contacts",
                "notes" to "com.vayunmathur.notes",
            ),
            sent,
        )
        assertEquals(listOf("contacts", "notes"), delivered)
    }

    @Test
    fun `app uninstalled between discovery and send is tolerated`() {
        val sent = mutableListOf<Pair<String, String>>()
        val dispatcher =
            ConduitSyncDispatcher(
                send = { appId, pkg ->
                    if (pkg == "com.vayunmathur.contacts") throw RuntimeException("uninstalled")
                    sent.add(appId to pkg)
                    true
                },
                discover = { listOf("com.vayunmathur.contacts", "com.vayunmathur.notes") },
            )
        val delivered = dispatcher.dispatchAll(emptyMap())
        assertEquals(listOf("notes" to "com.vayunmathur.notes"), sent)
        assertEquals(listOf("notes"), delivered)
    }

    @Test
    fun `merge targets dedupes by package and lets registration name the appId`() {
        val merged =
            ConduitSync.mergeTargets(
                registered = mapOf("contacts" to "com.vayunmathur.contacts"),
                discoveredPackages =
                    listOf(
                        "com.vayunmathur.contacts",
                        "com.vayunmathur.notes",
                        "com.vayunmathur.watch",
                        "org.example.other",
                    ),
            )
        assertEquals(
            mapOf(
                "contacts" to "com.vayunmathur.contacts",
                "notes" to "com.vayunmathur.notes",
            ),
            merged,
        )
        assertEquals("contacts", ConduitSync.appIdForPackage("com.vayunmathur.contacts"))
        assertEquals("watch", ConduitSync.appIdForPackage("com.vayunmathur.watch"))
        assertEquals(null, ConduitSync.appIdForPackage("org.example.other"))
    }

    @Test
    fun `newly registered computes the diff against the previous set`() {
        assertEquals(setOf("notes"), ConduitSync.newlyRegistered(setOf("contacts"), setOf("contacts", "notes")))
        assertEquals(emptySet(), ConduitSync.newlyRegistered(setOf("contacts"), setOf("contacts")))
        assertEquals(setOf("contacts"), ConduitSync.newlyRegistered(emptySet(), setOf("contacts")))
    }

    @Test
    fun `merge targets skips sender package in registered map and keeps multiple appIds per package`() {
        val merged =
            ConduitSync.mergeTargets(
                registered =
                    mapOf(
                        "mediacontrols" to ConduitSync.SENDER_PACKAGE,
                        "watchfaces" to ConduitSync.SENDER_PACKAGE,
                        "suite_a" to "com.vayunmathur.suite",
                        "suite_b" to "com.vayunmathur.suite",
                    ),
                discoveredPackages =
                    listOf(
                        ConduitSync.SENDER_PACKAGE,
                        "com.vayunmathur.suite",
                        "com.vayunmathur.notes",
                    ),
            )
        assertEquals(
            mapOf(
                "suite_a" to "com.vayunmathur.suite",
                "suite_b" to "com.vayunmathur.suite",
                "notes" to "com.vayunmathur.notes",
            ),
            merged,
        )
    }
}
