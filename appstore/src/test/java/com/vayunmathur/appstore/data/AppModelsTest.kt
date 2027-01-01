package com.vayunmathur.appstore.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Catalogue model rules: source precedence, per-package hero image choice,
 * the ranking view of a listing, and the fixed repo set.
 */
class AppModelsTest {
    // --- AppSource.priority ---

    @Test
    fun `own repo outranks every other source`() {
        assertTrue(AppSource.MODERN_APPS.priority < AppSource.WATCH_FACES.priority)
        assertTrue(AppSource.WATCH_FACES.priority < AppSource.ACCRESCENT.priority)
        assertTrue(AppSource.ACCRESCENT.priority < AppSource.FDROID.priority)
        assertTrue(AppSource.FDROID.priority < AppSource.IZZY.priority)
        assertTrue(AppSource.IZZY.priority < AppSource.PROPRIETARY.priority)
    }

    @Test
    fun `priority order matches the declared list`() {
        AppSource.PRIORITY.forEachIndexed { index, source ->
            assertEquals(index, source.priority)
        }
    }

    @Test
    fun `default install enables only the first-party sources`() {
        assertEquals(
            setOf(AppSource.MODERN_APPS, AppSource.PROPRIETARY, AppSource.WATCH_FACES),
            AppSource.DEFAULT_ENABLED,
        )
    }

    @Test
    fun `toggleable lists every source exactly once in priority order`() {
        assertEquals(AppSource.entries.toSet(), AppSource.TOGGLEABLE.toSet())
        assertEquals(AppSource.entries.size, AppSource.TOGGLEABLE.size)
        assertEquals(AppSource.PRIORITY, AppSource.TOGGLEABLE)
    }

    // --- UnifiedApp.heroImage ---

    private fun app(
        screenshots: List<String> = emptyList(),
        featureGraphic: String? = null,
    ) = UnifiedApp(
        packageName = "com.example.app",
        source = AppSource.FDROID,
        name = "Example",
        screenshots = screenshots,
        featureGraphic = featureGraphic,
    )

    @Test
    fun `hero image prefers the feature graphic over screenshots`() {
        assertEquals("https://x.org/hero.png", app(listOf("https://x.org/1.png"), "https://x.org/hero.png").heroImage)
    }

    @Test
    fun `hero image falls back to the first screenshot`() {
        assertEquals("https://x.org/1.png", app(listOf("https://x.org/1.png", "https://x.org/2.png")).heroImage)
    }

    @Test
    fun `hero image is null with no artwork at all`() {
        assertNull(app().heroImage)
    }

    // --- UnifiedApp.searchCandidate ---

    @Test
    fun `search candidate carries the ranking fields`() {
        val candidate =
            UnifiedApp(
                packageName = "com.example.app",
                source = AppSource.PROPRIETARY,
                name = "Example App",
                summary = "Does things",
                author = "Example Org",
                installs = 42L,
            ).searchCandidate()

        assertEquals("Example App", candidate.name)
        assertEquals("com.example.app", candidate.packageName)
        assertEquals("Example Org", candidate.author)
        assertEquals("Does things", candidate.summary)
        assertEquals(42L, candidate.popularity)
    }

    @Test
    fun `search candidate tolerates a missing author`() {
        val candidate =
            UnifiedApp(
                packageName = "com.example.app",
                source = AppSource.FDROID,
                name = "Example",
            ).searchCandidate()

        assertEquals("", candidate.author)
    }

    // --- DefaultRepos ---

    @Test
    fun `every repo pins a 64-hex fingerprint`() {
        val hex = Regex("[0-9a-f]{64}")
        for (repo in DefaultRepos.ALL) {
            assertTrue(hex.matches(repo.pinnedFingerprint), repo.displayName)
            assertTrue(repo.url.startsWith("https://"), repo.displayName)
        }
    }

    @Test
    fun `repo set covers the six offline sources`() {
        assertEquals(
            setOf(
                AppSource.FDROID,
                AppSource.MODERN_APPS,
                AppSource.PROPRIETARY,
                AppSource.IZZY,
                AppSource.ACCRESCENT,
                AppSource.WATCH_FACES,
            ),
            DefaultRepos.ALL.map { it.source }.toSet(),
        )
    }

    @Test
    fun `tv catalog repos source modern apps from fdroid-tv and exclude watch faces`() {
        assertEquals(DefaultRepos.ALL_TV, DefaultRepos.forCatalog(isTv = true))
        assertEquals(DefaultRepos.ALL, DefaultRepos.forCatalog(isTv = false))
        assertEquals(
            setOf(
                AppSource.FDROID,
                AppSource.MODERN_APPS,
                AppSource.PROPRIETARY,
                AppSource.IZZY,
                AppSource.ACCRESCENT,
            ),
            DefaultRepos.ALL_TV.map { it.source }.toSet(),
        )
        val tvModern = DefaultRepos.ALL_TV.single { it.source == AppSource.MODERN_APPS }
        assertEquals(DefaultRepos.TV_VARIANTS, tvModern)
        assertEquals("https://static.maproj.org/fdroid-tv/repo", tvModern.url)
        assertEquals(DefaultRepos.MODERN_APPS.pinnedFingerprint, tvModern.pinnedFingerprint)
        assertTrue(DefaultRepos.ALL_TV.none { it.source == AppSource.WATCH_FACES })
    }

    @Test
    fun `own repos and mirrors are served from static bucket with first-party trust and pin`() {
        assertEquals("https://static.maproj.org/fdroid/repo", DefaultRepos.MODERN_APPS.url)
        assertEquals("https://static.maproj.org/proprietary/repo", DefaultRepos.PROPRIETARY.url)
        assertEquals("https://static.maproj.org/watchfaces/repo", DefaultRepos.WATCH_FACES.url)
        assertEquals("https://static.maproj.org/mirrors/fdroid/repo", DefaultRepos.FDROID.url)
        assertEquals("https://static.maproj.org/mirrors/izzy/repo", DefaultRepos.IZZY.url)
        assertEquals("https://static.maproj.org/mirrors/accrescent/repo", DefaultRepos.ACCRESCENT.url)
        val allRepos =
            DefaultRepos.ALL +
                listOf(
                    DefaultRepos.WATCH_VARIANTS,
                    DefaultRepos.SPATIAL_VARIANTS,
                    DefaultRepos.TV_VARIANTS,
                )
        for (repo in allRepos) {
            assertEquals(DefaultRepos.FIRST_PARTY_FINGERPRINT, repo.pinnedFingerprint, repo.displayName)
            assertFalse(repo.useSystemTrust, repo.displayName)
        }
        // The pre-static addresses stay named so stored state keyed by them
        // can be pruned; neither is a current repo any more.
        assertEquals("https://maproj.org/fdroid/repo", DefaultRepos.LEGACY_MODERN_APPS_ORIGIN_URL)
        assertEquals("https://maproj.org/proprietary/repo", DefaultRepos.LEGACY_PROPRIETARY_ORIGIN_URL)
        val urls = DefaultRepos.ALL.mapTo(mutableSetOf()) { it.url }
        assertTrue(DefaultRepos.LEGACY_MODERN_APPS_ORIGIN_URL !in urls)
        assertTrue(DefaultRepos.LEGACY_PROPRIETARY_ORIGIN_URL !in urls)
    }

    @Test
    fun `only pre-filtered mirror repos tag listings reproducible`() {
        assertTrue(DefaultRepos.FDROID.preFilteredReproducible)
        assertTrue(DefaultRepos.IZZY.preFilteredReproducible)
        assertFalse(DefaultRepos.ACCRESCENT.preFilteredReproducible)
        assertFalse(DefaultRepos.MODERN_APPS.preFilteredReproducible)
        assertFalse(DefaultRepos.PROPRIETARY.preFilteredReproducible)
        assertFalse(DefaultRepos.WATCH_FACES.preFilteredReproducible)
    }

    @Test
    fun `descriptor converts to an enabled entity`() {
        val entity = DefaultRepos.FDROID.toEntity()

        assertEquals(DefaultRepos.FDROID.url, entity.url)
        assertEquals(DefaultRepos.FDROID.displayName, entity.name)
        assertTrue(entity.enabled)
        assertEquals(DefaultRepos.FDROID.pinnedFingerprint, entity.fingerprint)
    }

    // --- SyncReport ---

    @Test
    fun `a clean full sync reports no failure`() {
        val report =
            SyncReport(
                fdroidCount = 10,
                modernCount = 5,
                proprietaryCount = 2,
                izzyCount = 3,
                accrescentCount = 4,
                watchFacesCount = 34,
            )

        assertFalse(report.anyFailed)
        assertFalse(report.allSkipped)
    }

    @Test
    fun `a failed source counts unless it was skipped`() {
        val failed =
            SyncReport(
                fdroidCount = null,
                modernCount = 5,
                proprietaryCount = 2,
                izzyCount = 3,
                accrescentCount = 4,
                watchFacesCount = 34,
            )
        assertTrue(failed.anyFailed)

        val skipped = failed.copy(skipped = setOf(AppSource.FDROID))
        assertFalse(skipped.anyFailed)
    }

    @Test
    fun `all sources off reads as entirely skipped`() {
        val report =
            SyncReport(
                skipped =
                    setOf(
                        AppSource.MODERN_APPS,
                        AppSource.PROPRIETARY,
                        AppSource.ACCRESCENT,
                        AppSource.FDROID,
                        AppSource.IZZY,
                        AppSource.WATCH_FACES,
                    ),
            )

        assertTrue(report.allSkipped)
        assertFalse(report.anyFailed)
    }

    @Test
    fun `a partial skip leaves the rest reportable`() {
        val report =
            SyncReport(
                fdroidCount = 10,
                modernCount = 5,
                proprietaryCount = 2,
                accrescentCount = 4,
                watchFacesCount = 34,
                skipped = setOf(AppSource.IZZY),
            )

        assertFalse(report.allSkipped)
        // izzyCount is null but skipped, so no failure; every other source answered.
        assertFalse(report.anyFailed)
    }
}
