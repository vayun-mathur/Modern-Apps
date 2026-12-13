package com.vayunmathur.madeveloper

import com.vayunmathur.madeveloper.data.FileLastGoodStore
import com.vayunmathur.madeveloper.data.GitHostRepository
import com.vayunmathur.madeveloper.data.HostFetchResponse
import com.vayunmathur.madeveloper.data.LastGoodEntry
import com.vayunmathur.madeveloper.data.LastGoodStore
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Last-good disk serving and conditional-GET caching in [GitHostRepository]. */
class GitHostLastGoodTest {

    private class MemoryStore : LastGoodStore {
        val entries = mutableMapOf<String, LastGoodEntry>()
        var writeCalls = 0
        var updateMetaCalls = 0

        override fun read(key: String): LastGoodEntry? = entries[key]

        override fun write(
            key: String,
            text: String,
            fetchedAtMillis: Long,
            etag: String?,
            lastModified: String?,
        ) {
            writeCalls++
            entries[key] = LastGoodEntry(text, fetchedAtMillis, etag, lastModified)
        }

        override fun updateMeta(
            key: String,
            fetchedAtMillis: Long,
            etag: String?,
            lastModified: String?,
        ) {
            updateMetaCalls++
            val existing = entries[key] ?: return
            entries[key] =
                existing.copy(
                    fetchedAtMillis = fetchedAtMillis,
                    etag = etag ?: existing.etag,
                    lastModified = lastModified ?: existing.lastModified,
                )
        }
    }

    private val reposJson = """[{"name":"Modern-Apps","defaultBranch":"main","headSha":"aabbccdd11223344","headSubject":"top","headTime":"2026-11-16T10:00:00Z"}]"""
    private val testsJson = """{"latest":{"id":"a","sha":"abc123","subject":"fix","status":"passed","failed":0,"tests":10},"history":[]}"""
    private val catalogJson = """{"packages":{"com.example.app":{"metadata":{"name":{"en-US":"Example"},"summary":{"en-US":"Demo"}},"versions":{"h1":{"file":{"name":"/a_1.apk","size":100},"manifest":{"versionCode":1,"versionName":"1.0"}}}}}}"""

    private fun fetcher(fail: () -> Boolean): suspend (String) -> String = { url ->
        if (fail()) throw IOException("HTTP 503 for $url")
        when {
            url.endsWith("/api/repos") -> reposJson
            url.contains("/tests.json") -> testsJson
            url.contains("index-v2.json") -> catalogJson
            else -> throw IOException("unexpected url: $url")
        }
    }

    @Test
    fun `repos tests and catalog serve last-good from disk on failure`() = runTest {
        var fail = false
        val store = MemoryStore()
        val repo = GitHostRepository(fetcher { fail }, store)
        assertFalse(repo.reposResult().stale)
        assertFalse(repo.testsResult().stale)
        assertFalse(repo.catalogResult().stale)
        assertEquals(setOf("repos", "tests", "catalog"), store.entries.keys)

        fail = true
        val repos = repo.reposResult()
        assertTrue(repos.stale)
        assertEquals("Modern-Apps", repos.value.single().name)
        assertTrue(repo.testsResult().stale)
        assertEquals("passed", repo.testsResult().value.latest?.status)
        val catalog = repo.catalogResult()
        assertTrue(catalog.stale)
        assertEquals("Example", catalog.value.single().name)
        // The plain APIs serve the same last-good values, not empty.
        assertEquals(1, repo.repos().size)
        assertEquals(1, repo.catalog().size)
    }

    @Test
    fun `failure with no last-good still throws`() = runTest {
        val repo = GitHostRepository(fetcher { true }, MemoryStore())
        assertFailsWith<IOException> { repo.reposResult() }
        assertFailsWith<IOException> { repo.catalogResult() }
    }

    @Test
    fun `file store round-trips payload and fetch time`() {
        val dir = Files.createTempDirectory("lastgood").toFile()
        try {
            val store = FileLastGoodStore(dir)
            store.write("repos", reposJson, 1234L)
            assertEquals(LastGoodEntry(reposJson, 1234L), store.read("repos"))
            assertEquals(null, store.read("missing"))
            assertTrue(File(dir, "repos.json").isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `unparseable live response does not overwrite good cached data`() = runTest {
        var broken = false
        val store = MemoryStore()
        val repo = GitHostRepository(
            fetcher = { url ->
                if (broken) "<html>502 bad gateway</html>"
                else if (url.endsWith("/api/repos")) reposJson
                else throw IOException("unexpected $url")
            },
            lastGood = store,
        )
        assertFalse(repo.reposResult().stale)
        broken = true
        val fallback = repo.reposResult()
        assertTrue(fallback.stale)
        assertEquals("Modern-Apps", fallback.value.single().name)
        assertEquals(reposJson, store.read("repos")?.text)
    }

    @Test
    fun `file store persists etag and last-modified while staying backward-compatible with legacy meta`() {
        val dir = Files.createTempDirectory("lastgood-etag").toFile()
        try {
            val store = FileLastGoodStore(dir)
            // Legacy meta file containing only a timestamp still reads cleanly.
            File(dir, "legacy.json").writeText(reposJson)
            File(dir, "legacy.meta").writeText("1234")
            assertEquals(LastGoodEntry(reposJson, 1234L, etag = null, lastModified = null), store.read("legacy"))

            // Writing with validators round-trips both ETag and Last-Modified.
            store.write("repos", reposJson, 5_000L, etag = "\"v1\"", lastModified = "Sun, 13 Dec 2026 20:00:00 GMT")
            assertEquals(
                LastGoodEntry(reposJson, 5_000L, etag = "\"v1\"", lastModified = "Sun, 13 Dec 2026 20:00:00 GMT"),
                store.read("repos"),
            )

            // updateMeta refreshes timestamp and preserves omitted validators without altering payload.
            store.updateMeta("repos", 9_000L, etag = "\"v2\"", lastModified = null)
            assertEquals(
                LastGoodEntry(reposJson, 9_000L, etag = "\"v2\"", lastModified = "Sun, 13 Dec 2026 20:00:00 GMT"),
                store.read("repos"),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `conditional get sends if-none-match and reuses cached payload as fresh on 304`() = runTest {
        val store = MemoryStore()
        val seenIfNoneMatch = mutableListOf<String?>()
        val seenIfModifiedSince = mutableListOf<String?>()
        var call = 0
        val repo =
            GitHostRepository(
                conditionalFetcher = { _, ifNoneMatch, ifModifiedSince ->
                    seenIfNoneMatch += ifNoneMatch
                    seenIfModifiedSince += ifModifiedSince
                    when (call++) {
                        0 ->
                            HostFetchResponse(
                                notModified = false,
                                body = reposJson,
                                etag = "\"etag-1\"",
                                lastModified = "Sun, 13 Dec 2026 20:00:00 GMT",
                            )
                        1 -> HostFetchResponse(notModified = true, etag = "\"etag-1\"")
                        else ->
                            HostFetchResponse(
                                notModified = false,
                                body =
                                    """[{"name":"MAOS","defaultBranch":"main","headSha":"11223344aabbccdd","headSubject":"new","headTime":"2026-11-17T10:00:00Z"}]""",
                                etag = "\"etag-2\"",
                            )
                    }
                },
                lastGood = store,
            )

        // First call: no cached entry, receives 200 + ETag.
        val initial = repo.reposResult()
        assertFalse(initial.stale)
        assertEquals("Modern-Apps", initial.value.single().name)
        assertEquals(listOf<String?>(null), seenIfNoneMatch)
        assertEquals("\"etag-1\"", store.read("repos")?.etag)

        // Force an older timestamp in cache so we can verify 304 refreshes it.
        store.entries["repos"] = store.entries["repos"]!!.copy(fetchedAtMillis = 1_000L)
        val writesBefore304 = store.writeCalls

        // Second call: sends If-None-Match + If-Modified-Since, receives 304.
        val revalidated = repo.reposResult()
        assertFalse(revalidated.stale)
        assertEquals("Modern-Apps", revalidated.value.single().name)
        assertTrue((revalidated.fetchedAtMillis ?: 0L) > 1_000L)
        assertEquals(writesBefore304, store.writeCalls, "304 should refresh metadata without rewriting payload")
        assertEquals(1, store.updateMetaCalls)
        assertTrue((store.read("repos")?.fetchedAtMillis ?: 0L) > 1_000L)
        assertEquals("\"etag-1\"", seenIfNoneMatch[1])
        assertEquals("Sun, 13 Dec 2026 20:00:00 GMT", seenIfModifiedSince[1])

        // Third call: server returns 200 with updated body and new ETag (clearing old Last-Modified).
        val updated = repo.reposResult()
        assertFalse(updated.stale)
        assertEquals("MAOS", updated.value.single().name)
        assertEquals("\"etag-2\"", store.read("repos")?.etag)
        assertNull(store.read("repos")?.lastModified)
    }

    @Test
    fun `304 against corrupt cached json refetches unconditionally and heals cache`() = runTest {
        val store = MemoryStore()
        store.write("repos", "<html>502 bad gateway</html>", 1_000L, etag = "\"bad-etag\"")
        val seenValidators = mutableListOf<String?>()
        val repo =
            GitHostRepository(
                conditionalFetcher = { _, ifNoneMatch, _ ->
                    seenValidators += ifNoneMatch
                    if (ifNoneMatch != null) {
                        HostFetchResponse(notModified = true, etag = ifNoneMatch)
                    } else {
                        HostFetchResponse(notModified = false, body = reposJson, etag = "\"good-etag\"")
                    }
                },
                lastGood = store,
            )

        val healed = repo.reposResult()
        assertFalse(healed.stale)
        assertEquals("Modern-Apps", healed.value.single().name)
        assertEquals(listOf("\"bad-etag\"", null), seenValidators)
        val persisted = assertNotNull(store.read("repos"))
        assertEquals(reposJson, persisted.text)
        assertEquals("\"good-etag\"", persisted.etag)
    }
}
