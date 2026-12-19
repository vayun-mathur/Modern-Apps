package com.vayunmathur.appstore.data

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

/**
 * Variant repository lookup, target-ABI override, and persisted package-set cache.
 */
class VariantRepositoryTest {

    private fun app(packageName: String, versionCode: Long) = UnifiedApp(
        packageName = packageName,
        source = AppSource.MODERN_APPS,
        name = packageName,
        versionCode = versionCode,
    )

    @Test
    fun `lookup returns Found even across publish version skew, Absent on miss, and Unavailable on error`() =
        runBlocking {
            val dir = Files.createTempDirectory("variant-repo-lookup").toFile()
            try {
                val fixedNow = 1_785_566_534_600L
                val repo = VariantRepository(
                    context = null,
                    cacheDir = dir,
                    fetchIndexOverride = { kind ->
                        when (kind) {
                            VariantRepository.Kind.WATCH -> mapOf("com.example" to app("com.example", 41))
                            VariantRepository.Kind.SPATIAL -> null
                            VariantRepository.Kind.TV -> emptyMap()
                        }
                    },
                    clockMs = { fixedNow },
                )

                val found = repo.lookup("com.example", VariantRepository.Kind.WATCH)
                assertEquals(VariantRepository.LookupResult.Found(app("com.example", 41)), found)
                assertEquals(
                    VariantRepository.LookupResult.Absent,
                    repo.lookup("com.example.missing", VariantRepository.Kind.WATCH),
                )
                assertEquals(
                    VariantRepository.LookupResult.Absent,
                    repo.lookup("com.example", VariantRepository.Kind.TV),
                )
                assertEquals(
                    VariantRepository.LookupResult.Unavailable,
                    repo.lookup("com.example", VariantRepository.Kind.SPATIAL),
                )
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    fun `watch variant fetch targets watch ABIs while spatial and tv use host ABIs`() {
        assertEquals(
            listOf("armeabi-v7a", "arm64-v8a"),
            VariantRepository.targetAbisFor(VariantRepository.Kind.WATCH),
        )
        assertNull(VariantRepository.targetAbisFor(VariantRepository.Kind.SPATIAL))
        assertNull(VariantRepository.targetAbisFor(VariantRepository.Kind.TV))
    }

    @Test
    fun `persists verified watch variant packages for offline reuse and returns null when never fetched`() = runBlocking {
        val dir = Files.createTempDirectory("variant-repo-cache").toFile()
        try {
            val fixedNow = 1_785_566_534_600L
            // Never fetched + offline -> null (fail closed).
            val coldOffline = VariantRepository(
                context = null,
                cacheDir = dir,
                fetchIndexOverride = { null },
                clockMs = { fixedNow },
            )
            assertNull(coldOffline.cachedVariantPackages(VariantRepository.Kind.WATCH))
            assertNull(coldOffline.variantPackages(VariantRepository.Kind.WATCH))

            // Online fetch persists the verified package set.
            val online = VariantRepository(
                context = null,
                cacheDir = dir,
                fetchIndexOverride = {
                    mapOf(
                        "com.vayunmathur.notes" to app("com.vayunmathur.notes", 10L),
                        "com.vayunmathur.clock" to app("com.vayunmathur.clock", 10L),
                    )
                },
                clockMs = { fixedNow },
            )
            val fetched = online.variantPackages(VariantRepository.Kind.WATCH)
            assertEquals(setOf("com.vayunmathur.notes", "com.vayunmathur.clock"), fetched)

            // Fresh process starting offline reads the persisted set from disk.
            val restartedOffline = VariantRepository(
                context = null,
                cacheDir = dir,
                fetchIndexOverride = { null },
                clockMs = { fixedNow + 10_000L },
            )
            assertEquals(
                setOf("com.vayunmathur.notes", "com.vayunmathur.clock"),
                restartedOffline.cachedVariantPackages(VariantRepository.Kind.WATCH),
            )
            assertEquals(
                setOf("com.vayunmathur.notes", "com.vayunmathur.clock"),
                restartedOffline.variantPackages(VariantRepository.Kind.WATCH),
            )
        } finally {
            dir.deleteRecursively()
        }
    }
}
