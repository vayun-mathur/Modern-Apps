package com.vayunmathur.appstore.data

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

/**
 * The variant repos carry the same packages as the catalog at (ideally) the
 * same versionCode. The one hard rule is that a variant may never be older
 * than the catalog row it replaces: a stale variant repo must degrade to
 * installing the base build, never to a downgrade.
 */
class VariantRepositoryTest {

    private fun app(packageName: String, versionCode: Long) = UnifiedApp(
        packageName = packageName,
        source = AppSource.MODERN_APPS,
        name = packageName,
        versionCode = versionCode,
    )

    @Test
    fun `picks the variant at the catalog version`() {
        val apps = mapOf("com.example" to app("com.example", 42))
        assertEquals(42L, VariantRepository.pickVariant(apps, "com.example", 42)?.versionCode)
    }

    @Test
    fun `picks a newer variant`() {
        val apps = mapOf("com.example" to app("com.example", 43))
        assertEquals(43L, VariantRepository.pickVariant(apps, "com.example", 42)?.versionCode)
    }

    @Test
    fun `rejects a stale variant`() {
        val apps = mapOf("com.example" to app("com.example", 41))
        assertNull(VariantRepository.pickVariant(apps, "com.example", 42))
    }

    @Test
    fun `absent package has no variant`() {
        assertNull(VariantRepository.pickVariant(emptyMap(), "com.example", 1))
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
