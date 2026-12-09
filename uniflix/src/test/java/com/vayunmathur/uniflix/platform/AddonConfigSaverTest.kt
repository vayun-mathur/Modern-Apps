package com.vayunmathur.uniflix.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/** Host wiring for plugin session saves: serialized merge into stored config. */
class AddonConfigSaverTest {

    /** In-memory stand-in for the encrypted Room config column. */
    private class Store(var config: String?) {
        var saves = 0
        fun saver(scope: kotlinx.coroutines.CoroutineScope, dbId: Long = 7L) = AddonConfigSaver(
            dbId = dbId,
            loadConfig = { config },
            saveConfig = { merged -> saves++; config = merged },
            scope = scope,
        )
    }

    @Test fun saveDuringResolvePersistsMergedConfig() = runTest {
        val store = Store("""{"username":"u","password":"p","cookie":"old"}""")
        val saver = store.saver(this)
        saver.save(mapOf("cookie" to "fresh", "deviceId" to "dev-1"))
        advanceUntilIdle()
        assertEquals(1, store.saves)
        val merged = store.config!!
        assertTrue(merged.contains("\"cookie\":\"fresh\""), merged)
        assertTrue(merged.contains("\"deviceId\":\"dev-1\""), merged)
        // Existing credentials survive a session-only save.
        assertTrue(merged.contains("\"username\":\"u\""), merged)
        assertTrue(merged.contains("\"password\":\"p\""), merged)
    }

    @Test fun blankKeysAreDropped() = runTest {
        val store = Store("""{}""")
        val saver = store.saver(this)
        saver.save(mapOf("" to "x", "  " to "y"))
        advanceUntilIdle()
        assertEquals(0, store.saves)
        saver.mergeNow(mapOf("" to "x", "token" to "t"))
        val merged = store.config!!
        assertTrue(merged.contains("\"token\":\"t\""), merged)
        assertTrue(!merged.contains("\"\""), merged)
    }

    @Test fun saveIsDroppedWhenAddonDeletedMidFlight() = runTest {
        val store = Store(null)
        val saver = store.saver(this)
        saver.save(mapOf("cookie" to "fresh"))
        advanceUntilIdle()
        assertEquals(0, store.saves)
        assertEquals(null, store.config)
        saver.mergeNow(mapOf("cookie" to "fresh"))
        assertEquals(0, store.saves)
    }

    @Test fun concurrentSavesMergeWithoutLosingKeys() = runTest {
        val store = Store("""{"username":"u"}""")
        val saver = store.saver(this)
        val first = async { saver.mergeNow(mapOf("cookie" to "c1")) }
        val second = async { saver.mergeNow(mapOf("accessToken" to "a1")) }
        listOf(first, second).awaitAll()
        val merged = store.config!!
        assertTrue(merged.contains("\"cookie\":\"c1\""), merged)
        assertTrue(merged.contains("\"accessToken\":\"a1\""), merged)
        assertTrue(merged.contains("\"username\":\"u\""), merged)
    }

    @Test fun saveReadsCurrentConfigNotCapturedSnapshot() = runTest {
        val store = Store("""{"cookie":"old"}""")
        val saver = store.saver(this)
        // Config changed after the provider/saver was built (e.g. re-login
        // in the manager); the save must merge into the fresh value.
        store.config = """{"cookie":"rotated","region":"EU"}"""
        saver.save(mapOf("accessToken" to "a1"))
        advanceUntilIdle()
        val merged = store.config!!
        assertTrue(merged.contains("\"cookie\":\"rotated\""), merged)
        assertTrue(merged.contains("\"region\":\"EU\""), merged)
        assertTrue(merged.contains("\"accessToken\":\"a1\""), merged)
    }

    @Test fun mergeConfigJsonDropsForbiddenAndOversizedEntries() {
        val merged = mergeConfigJson(
            """{"a":"1"}""",
            mapOf(
                "__proto__" to "polluted", "constructor" to "x",
                "k".repeat(129) to "too-long-key", "big" to "v".repeat(262_145),
                "ok" to "2",
            ),
        )
        assertTrue(!merged.contains("__proto__"), merged)
        assertTrue(!merged.contains("constructor"), merged)
        assertTrue(!merged.contains("too-long-key"), merged)
        assertTrue(!merged.contains("\"big\""), merged)
        assertTrue(merged.contains("\"ok\":\"2\""), merged)
        assertTrue(merged.contains("\"a\":\"1\""), merged)
    }

    @Test fun mergeConfigJsonSkipsBlankKeys() {
        val merged = mergeConfigJson("""{"a":"1"}""", mapOf("" to "x", "b" to "2"))
        assertTrue(merged.contains("\"a\":\"1\""), merged)
        assertTrue(merged.contains("\"b\":\"2\""), merged)
        assertTrue(!merged.contains("\"\""), merged)
    }

    @Test fun mergeConfigJsonBlankValueDeletesKey() {
        // Plugins emit "" to clear (revoked tokens; saveSession pads absent
        // fields with ""); storing "" would only inert-overwrite a value.
        val merged = mergeConfigJson(
            """{"accessToken":"old","refreshToken":"keep","cookie":"c"}""",
            mapOf("accessToken" to "", "cookie" to "  "),
        )
        assertTrue(!merged.contains("accessToken"), merged)
        assertTrue(!merged.contains("cookie"), merged)
        assertTrue(merged.contains("\"refreshToken\":\"keep\""), merged)
    }

    @Test fun queuedBlankSaveCannotClobberMergeNowToken() = runTest {
        val store = Store("""{"accessToken":"old","refreshToken":"old-refresh"}""")
        val saver = store.saver(this)
        // A padded mid-login save is queued first; the sign-in's final
        // merge is enqueued after it and must be the last writer.
        saver.save(mapOf("accessToken" to "", "refreshToken" to ""))
        saver.mergeNow(mapOf("accessToken" to "fresh"))
        advanceUntilIdle()
        val merged = store.config!!
        assertTrue(merged.contains("\"accessToken\":\"fresh\""), merged)
        // The queued blank ran (before mergeNow), so the stale refresh is gone.
        assertTrue(!merged.contains("refreshToken"), merged)
    }

    @Test fun queuedSaveCannotOverwriteMergeNow() = runTest {
        val store = Store("""{"accessToken":"old"}""")
        val saver = store.saver(this)
        saver.save(mapOf("accessToken" to "stale-queued"))
        saver.mergeNow(mapOf("accessToken" to "fresh"))
        advanceUntilIdle()
        val merged = store.config!!
        assertTrue(merged.contains("\"accessToken\":\"fresh\""), merged)
        assertTrue(!merged.contains("stale-queued"), merged)
    }

    @Test fun blankValueSaveDeletesStoredKey() = runTest {
        val store = Store("""{"accessToken":"old","username":"u"}""")
        val saver = store.saver(this)
        saver.save(mapOf("accessToken" to ""))
        advanceUntilIdle()
        val merged = store.config!!
        assertTrue(!merged.contains("accessToken"), merged)
        assertTrue(merged.contains("\"username\":\"u\""), merged)
    }
}
