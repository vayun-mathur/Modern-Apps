package com.vayunmathur.appstore.data.installer

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppProvider
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.VariantRepository
import com.vayunmathur.appstore.data.accrescent.AccrescentRepository
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.security.VerificationResult
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Form-factor variant resolution inside [InstallCoordinator]:
 * - Never silently falls back to the phone APK on fetch error or publish
 *   version skew across Spatial, TV, and Watch.
 * - On TV, resolves `Kind.TV` BEFORE `tvRefusal` so cached phone rows still
 *   resolve to their leanback build, and fails closed if absent or unreachable.
 * - On Spatial, uses the spatial APK when present (even across version skew),
 *   fails closed on fetch error, and allows the standard APK only when the
 *   verified spatial index cleanly omits the package.
 */
@RunWith(RobolectricTestRunner::class)
class InstallCoordinatorVariantResolutionTest {

    private lateinit var ctx: Context
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope

    private val fixedNow = 1_785_566_534_600L

    @BeforeTest
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        scope = CoroutineScope(Dispatchers.Unconfined)
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun coordinatorFor(
        kind: VariantRepository.Kind?,
        isTv: Boolean = kind == VariantRepository.Kind.TV,
        fetchIndex: suspend (VariantRepository.Kind) -> Map<String, UnifiedApp>?,
    ): Pair<InstallCoordinator, java.io.File> {
        val dir = Files.createTempDirectory("install-variant-test").toFile()
        val variants = VariantRepository(
            context = null,
            cacheDir = dir,
            fetchIndexOverride = fetchIndex,
            clockMs = { fixedNow },
        )
        val coordinator = InstallCoordinator(
            context = ctx,
            db = db,
            play = PlayRepository(ctx),
            accrescent = AccrescentRepository(ctx, db),
            scope = scope,
            variantRepository = variants,
            localKindOverride = { kind },
            isTvOverride = { isTv },
            ownSigningCertificates = { setOf("ab".repeat(32)) },
        )
        return coordinator to dir
    }

    @Test
    fun `spatial uses spatial build across version skew, falls back only on clean miss, and fails closed on error`() =
        runTest {
            val spatialNotes = UnifiedApp(
                packageName = "com.vayunmathur.notes",
                source = AppSource.MODERN_APPS,
                name = "Notes",
                versionCode = 99L,
                repoUrl = DefaultRepos.SPATIAL_VARIANTS.url,
                apkUrl = "${DefaultRepos.SPATIAL_VARIANTS.url}/notes-spatial-release.apk",
            )
            val phoneNotes = UnifiedApp(
                packageName = "com.vayunmathur.notes",
                source = AppSource.MODERN_APPS,
                name = "Notes",
                versionCode = 100L,
                repoUrl = DefaultRepos.MODERN_APPS.url,
                apkUrl = "${DefaultRepos.MODERN_APPS.url}/notes-release.apk",
            )
            val phoneOnlyApp = UnifiedApp(
                packageName = "com.vayunmathur.calculator",
                source = AppSource.MODERN_APPS,
                name = "Calculator",
                versionCode = 100L,
                repoUrl = DefaultRepos.MODERN_APPS.url,
                apkUrl = "${DefaultRepos.MODERN_APPS.url}/calculator-release.apk",
            )

            val (online, onlineDir) = coordinatorFor(VariantRepository.Kind.SPATIAL) {
                mapOf(spatialNotes.packageName to spatialNotes)
            }
            try {
                // Present in spatial repo (even lagging by 1 versionCode) -> spatial APK.
                assertEquals(spatialNotes, online.resolveVariant(phoneNotes))
                // Clean miss in verified spatial repo -> standard phone APK allowed.
                assertEquals(phoneOnlyApp, online.resolveVariant(phoneOnlyApp))
            } finally {
                onlineDir.deleteRecursively()
            }

            // Spatial repo unreachable -> install fails closed, never falls back to phone APK.
            val (offline, offlineDir) = coordinatorFor(VariantRepository.Kind.SPATIAL) { null }
            try {
                val outcome = offline.install(phoneNotes)
                assertFalse(outcome.started)
                val rejected = assertIs<VerificationResult.Rejected>(outcome.verification)
                assertTrue(rejected.reason.contains("spatial"), rejected.reason)
                assertIs<InstallStage.Failed>(offline.stages.value[phoneNotes.packageName])
            } finally {
                offlineDir.deleteRecursively()
            }
        }

    @Test
    fun `tv resolves cached phone row before tvRefusal and fails closed when tv variant is missing or unreachable`() =
        runTest {
            val tvApp = UnifiedApp(
                packageName = "com.vayunmathur.notes",
                source = AppSource.MODERN_APPS,
                name = "Notes",
                versionCode = 99L,
                repoUrl = DefaultRepos.TV_VARIANTS.url,
                apkUrl = null, // triggers no-download refusal AFTER resolveVariant + tvRefusal pass
                requiredFeatures = listOf(AppProvider.FEATURE_LEANBACK),
                tvCompatible = true,
            )
            val stalePhoneRow = UnifiedApp(
                packageName = "com.vayunmathur.notes",
                source = AppSource.MODERN_APPS,
                name = "Notes",
                versionCode = 100L,
                repoUrl = DefaultRepos.MODERN_APPS.url,
                apkUrl = "${DefaultRepos.MODERN_APPS.url}/notes-release.apk",
                tvCompatible = false,
            )

            val (tvOnline, onlineDir) = coordinatorFor(VariantRepository.Kind.TV) {
                mapOf(tvApp.packageName to tvApp)
            }
            try {
                // resolveVariant swaps stale phone row for TV build BEFORE tvRefusal runs:
                // refusal reason is "no download" (from tvApp), NOT "not marked TV-compatible".
                val resolvedOutcome = tvOnline.install(stalePhoneRow)
                assertFalse(resolvedOutcome.started)
                val resolvedVerdict = assertIs<VerificationResult.Rejected>(resolvedOutcome.verification)
                assertTrue(resolvedVerdict.reason.contains("no download"), resolvedVerdict.reason)

                // Missing from fdroid-tv/repo -> fails closed (never falls back to phone APK).
                val missingPhoneRow = stalePhoneRow.copy(
                    packageName = "com.vayunmathur.phoneonly",
                    tvCompatible = true,
                )
                val missingOutcome = tvOnline.install(missingPhoneRow)
                assertFalse(missingOutcome.started)
                val missingVerdict = assertIs<VerificationResult.Rejected>(missingOutcome.verification)
                assertTrue(missingVerdict.reason.contains("no TV version"), missingVerdict.reason)
                assertIs<InstallStage.Failed>(tvOnline.stages.value[missingPhoneRow.packageName])
            } finally {
                onlineDir.deleteRecursively()
            }

            // Already synced from DefaultRepos.TV_VARIANTS -> passes straight through without fetching.
            var fetchCount = 0
            val (tvDirect, directDir) = coordinatorFor(VariantRepository.Kind.TV) {
                fetchCount++
                null
            }
            try {
                assertEquals(tvApp, tvDirect.resolveVariant(tvApp))
                assertEquals(0, fetchCount)

                // Unreachable fdroid-tv/repo for a non-TV row -> fails closed.
                val offlineOutcome = tvDirect.install(stalePhoneRow)
                assertFalse(offlineOutcome.started)
                val offlineVerdict = assertIs<VerificationResult.Rejected>(offlineOutcome.verification)
                assertTrue(offlineVerdict.reason.contains("TV app repository"), offlineVerdict.reason)
                assertEquals(1, fetchCount)
            } finally {
                directDir.deleteRecursively()
            }
        }

    @Test
    fun `watch local install fails closed when watch variant is absent or unreachable`() = runTest {
        val phoneRow = UnifiedApp(
            packageName = "com.vayunmathur.calculator",
            source = AppSource.MODERN_APPS,
            name = "Calculator",
            versionCode = 10L,
            repoUrl = DefaultRepos.MODERN_APPS.url,
            apkUrl = "${DefaultRepos.MODERN_APPS.url}/calculator-release.apk",
        )
        val (absent, absentDir) = coordinatorFor(VariantRepository.Kind.WATCH) { emptyMap() }
        try {
            val outcome = absent.install(phoneRow)
            assertFalse(outcome.started)
            val rejected = assertIs<VerificationResult.Rejected>(outcome.verification)
            assertTrue(rejected.reason.contains("no watch version"), rejected.reason)
        } finally {
            absentDir.deleteRecursively()
        }

        val (offline, offlineDir) = coordinatorFor(VariantRepository.Kind.WATCH) { null }
        try {
            val outcome = offline.install(phoneRow)
            assertFalse(outcome.started)
            val rejected = assertIs<VerificationResult.Rejected>(outcome.verification)
            assertTrue(rejected.reason.contains("watch app repository"), rejected.reason)
        } finally {
            offlineDir.deleteRecursively()
        }
    }
}
