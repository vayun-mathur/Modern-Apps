package com.vayunmathur.appstore.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
