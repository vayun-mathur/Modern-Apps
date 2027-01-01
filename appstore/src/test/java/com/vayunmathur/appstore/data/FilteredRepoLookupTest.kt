package com.vayunmathur.appstore.data

import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Pure JVM tests for [FilteredRepoLookup] JSON parsing, TTL caching, and graceful fallback. */
class FilteredRepoLookupTest {
    @Test
    fun `parseFilteredJson decodes all four filter reasons and skips unknown reasons`() {
        val raw =
            """
            {
              "schema": 1,
              "packages": {
                "com.logseq.app": {"reason": "not_reproducible", "name": "Logseq"},
                "org.example.old": {"reason": "target_sdk", "name": "Old App", "targetSdk": 34, "minTargetSdk": 35},
                "org.example.both": {"reason": "not_reproducible_and_target_sdk", "name": "Both", "targetSdk": 33, "minTargetSdk": 35},
                "org.example.x86": {"reason": "unsupported_abi", "name": "X86 Tool"},
                "org.example.future": {"reason": "future_gate", "name": "Future"}
              }
            }
            """.trimIndent()

        val parsed = FilteredRepoLookup.parseFilteredJson(raw, AppSource.FDROID)
        assertNotNull(parsed)
        assertEquals(4, parsed.size)
        assertEquals(
            FilteredPackageEntry("com.logseq.app", AppSource.FDROID, FilteredReason.NOT_REPRODUCIBLE, "Logseq"),
            parsed["com.logseq.app"],
        )
        assertEquals(
            FilteredPackageEntry("org.example.old", AppSource.FDROID, FilteredReason.TARGET_SDK, "Old App", 34, 35),
            parsed["org.example.old"],
        )
        assertEquals(
            FilteredPackageEntry(
                "org.example.both",
                AppSource.FDROID,
                FilteredReason.NOT_REPRODUCIBLE_AND_TARGET_SDK,
                "Both",
                33,
                35,
            ),
            parsed["org.example.both"],
        )
        assertEquals(
            FilteredPackageEntry("org.example.x86", AppSource.FDROID, FilteredReason.UNSUPPORTED_ABI, "X86 Tool"),
            parsed["org.example.x86"],
        )
        assertNull(parsed["org.example.future"])
    }

    @Test
    fun `parseFilteredJson returns null on malformed json or unsupported schema`() {
        assertNull(FilteredRepoLookup.parseFilteredJson("{not valid json", AppSource.FDROID))
        assertNull(FilteredRepoLookup.parseFilteredJson("""{"schema":2,"packages":{}}""", AppSource.FDROID))
        assertNull(FilteredRepoLookup.parseFilteredJson("""{"packages":{}}""", AppSource.IZZY))
    }

    @Test
    fun `lookup caches per repo within TTL and refreshes after expiry`() =
        runBlocking {
            var nowMs = FIXED_EPOCH_MS
            var fetchCount = 0
            val lookup =
                FilteredRepoLookup(
                    fetchJson = { source, url ->
                        fetchCount++
                        assertEquals(AppSource.FDROID, source)
                        assertEquals("https://static.maproj.org/mirrors/fdroid/repo/filtered.json", url)
                        if (fetchCount == 1) {
                            """{"schema":1,"packages":{"com.logseq.app":{"reason":"not_reproducible","name":"Logseq"}}}"""
                        } else {
                            """{"schema":1,"packages":{"com.logseq.app":{"reason":"target_sdk","name":"Logseq","targetSdk":34,"minTargetSdk":35}}}"""
                        }
                    },
                    clockMs = { nowMs },
                    cacheTtlMs = 60_000L,
                )

            val first = lookup.lookup("com.logseq.app", AppSource.FDROID)
            assertEquals(FilteredReason.NOT_REPRODUCIBLE, first?.reason)
            assertEquals(1, fetchCount)

            // Within TTL -> served from memory without re-fetching.
            nowMs += 30_000L
            val second = lookup.lookup("com.logseq.app", AppSource.FDROID)
            assertEquals(FilteredReason.NOT_REPRODUCIBLE, second?.reason)
            assertEquals(1, fetchCount)

            // Past TTL -> fetches fresh sidecar.
            nowMs += 30_001L
            val third = lookup.lookup("com.logseq.app", AppSource.FDROID)
            assertEquals(FilteredReason.TARGET_SDK, third?.reason)
            assertEquals(2, fetchCount)
        }

    @Test
    fun `lookup falls back from fdroid to izzy when preferred source is null and survives offline or 404`() =
        runBlocking {
            val fetchedSources = mutableListOf<AppSource>()
            val lookup =
                FilteredRepoLookup(
                    fetchJson = { source, _ ->
                        fetchedSources.add(source)
                        when (source) {
                            AppSource.FDROID -> throw IOException("offline")
                            AppSource.IZZY ->
                                """{"schema":1,"packages":{"org.izzy.old":{"reason":"target_sdk","name":"Izzy Old","targetSdk":34,"minTargetSdk":35}}}"""
                            else -> null
                        }
                    },
                    clockMs = { FIXED_EPOCH_MS },
                )

            val entry = lookup.lookup("org.izzy.old", preferredSource = null)
            assertEquals(AppSource.IZZY, entry?.source)
            assertEquals(FilteredReason.TARGET_SDK, entry?.reason)
            assertEquals(34, entry?.targetSdk)
            assertEquals(listOf(AppSource.FDROID, AppSource.IZZY), fetchedSources)

            // Preferred FDROID only checks FDROID (returns null on offline/404, no Izzy fallback).
            assertNull(lookup.lookup("org.izzy.old", preferredSource = AppSource.FDROID))
            // Unsupported repo returns null without hitting network.
            assertNull(lookup.lookupInRepo("org.izzy.old", AppSource.PROPRIETARY))
        }

    private companion object {
        const val FIXED_EPOCH_MS = 1_785_566_534_600L
    }
}
