package com.vayunmathur.appstore.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchCatalogFilterTest {

    private fun listing(
        pkg: String,
        name: String,
        source: AppSource,
        versionCode: Long = 10L,
        sizeBytes: Long = 2_000_000L,
        requiredFeatures: List<String> = emptyList(),
        apkUrl: String? = "https://static.maproj.org/$pkg.apk",
    ) = UnifiedApp(
        packageName = pkg,
        source = source,
        name = name,
        versionName = "1.0",
        versionCode = versionCode,
        sizeBytes = sizeBytes,
        apkUrl = apkUrl,
        requiredFeatures = requiredFeatures,
    )

    @Test
    fun `proprietary healthcare apps and phone-only modern apps are excluded from watch catalog`() {
        val notesPhone = listing("com.vayunmathur.notes", "Notes", AppSource.MODERN_APPS, sizeBytes = 8_000_000L)
        val notesWatch = listing("com.vayunmathur.notes", "Notes", AppSource.MODERN_APPS, sizeBytes = 6_000_000L)
            .copy(apkUrl = "https://static.maproj.org/fdroid-watch/repo/notes-watch-release.apk")
        val calcPhone = listing("com.vayunmathur.calculator", "Calculator", AppSource.MODERN_APPS)
        val healthPhone = listing("com.vayunmathur.health", "Health", AppSource.MODERN_APPS)
        val myChart = listing("epic.mychart.android", "MyChart", AppSource.PROPRIETARY)
        val kaiser = listing("org.kp.m", "Kaiser Permanente", AppSource.PROPRIETARY)
        val aetna = listing("com.aetna.aetnahealth", "Aetna Health", AppSource.PROPRIETARY)
        val fdroidPhone = listing("com.beemdevelopment.aegis", "Aegis", AppSource.FDROID)
        val fdroidWatch = listing(
            "org.example.wearcompanion",
            "Wear Companion",
            AppSource.FDROID,
            requiredFeatures = listOf(AppProvider.FEATURE_WATCH),
        )

        val watchVariants = mapOf(notesWatch.packageName to notesWatch)
        val filtered = WatchCatalogFilter.filterCatalog(
            apps = listOf(notesPhone, calcPhone, healthPhone, myChart, kaiser, aetna, fdroidPhone, fdroidWatch),
            watchVariants = watchVariants,
            watchVariantPackages = watchVariants.keys,
        )

        assertNotNull(filtered)
        assertEquals(
            listOf("com.vayunmathur.notes", "org.example.wearcompanion"),
            filtered.map { it.packageName },
        )
        // Modern Apps rows carry the real watch-variant APK metadata.
        assertEquals(6_000_000L, filtered.first().sizeBytes)
        assertEquals(notesWatch.apkUrl, filtered.first().apkUrl)
    }

    @Test
    fun `offline persisted watch-variant set still excludes non-watch apps`() {
        val clock = listing("com.vayunmathur.clock", "Clock", AppSource.MODERN_APPS)
        val web = listing("com.vayunmathur.web", "Web", AppSource.MODERN_APPS)
        val mayo = listing("com.mayoclinic.patient", "Mayo Clinic", AppSource.PROPRIETARY)

        val filtered = WatchCatalogFilter.filterCatalog(
            apps = listOf(clock, web, mayo),
            watchVariants = null,
            watchVariantPackages = setOf("com.vayunmathur.clock"),
        )

        assertNotNull(filtered)
        assertEquals(listOf("com.vayunmathur.clock"), filtered.map { it.packageName })
    }

    @Test
    fun `unknown watch-variant set fails closed and defers catalog publishing`() {
        val notes = listing("com.vayunmathur.notes", "Notes", AppSource.MODERN_APPS)
        val calc = listing("com.vayunmathur.calculator", "Calculator", AppSource.MODERN_APPS)

        assertNull(
            WatchCatalogFilter.filterCatalog(
                apps = listOf(notes, calc),
                watchVariants = null,
                watchVariantPackages = null,
            ),
        )
    }

    @Test
    fun `hasWatchVariant and eligibility enforce watch-build requirement across sources`() {
        val known = setOf("com.vayunmathur.maps")
        val maps = listing("com.vayunmathur.maps", "Maps", AppSource.MODERN_APPS)
        val calc = listing("com.vayunmathur.calculator", "Calculator", AppSource.MODERN_APPS)
        val myChart = listing("epic.mychart.android", "MyChart", AppSource.PROPRIETARY)
        val face = listing("com.vayunmathur.watchface.classic", "Classic", AppSource.WATCH_FACES)
        val wearThirdParty = listing(
            "org.example.watchtool",
            "Watch Tool",
            AppSource.IZZY,
            requiredFeatures = listOf("android.hardware.type.watch"),
        )

        assertTrue(WatchCatalogFilter.hasWatchVariant(maps, known))
        assertNull(WatchCatalogFilter.eligibility(maps, known))

        assertFalse(WatchCatalogFilter.hasWatchVariant(calc, known))
        assertEquals(WatchCatalogFilter.NO_WATCH_VARIANT_REASON, WatchCatalogFilter.eligibility(calc, known))

        assertFalse(WatchCatalogFilter.hasWatchVariant(myChart, known))
        assertEquals(WatchCatalogFilter.NO_WATCH_VARIANT_REASON, WatchCatalogFilter.eligibility(myChart, known))

        assertTrue(WatchCatalogFilter.hasWatchVariant(face, known))
        assertNull(WatchCatalogFilter.eligibility(face, known))

        assertTrue(WatchCatalogFilter.hasWatchVariant(wearThirdParty, known))
        assertNull(WatchCatalogFilter.eligibility(wearThirdParty, known))
    }
}
