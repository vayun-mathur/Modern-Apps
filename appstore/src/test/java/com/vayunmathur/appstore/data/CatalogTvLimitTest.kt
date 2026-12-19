package com.vayunmathur.appstore.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Automatic TV limiting: whether catalogue results are limited to
 * TV-compatible apps depends only on the device being a TV, never on a
 * filter the user picks. The device signal is faked here; on a real device
 * it is the leanback feature set (DeviceAttributesProvider.isTv).
 */
@RunWith(RobolectricTestRunner::class)
class CatalogTvLimitTest {

    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope

    private fun entity(
        pkg: String,
        name: String = pkg,
        categories: List<String> = emptyList(),
        tvCompatible: Boolean? = null,
        requiredFeatures: List<String> = emptyList(),
    ) = UnifiedApp(
        packageName = pkg,
        source = AppSource.FDROID,
        name = name,
        categories = categories,
        tvCompatible = tvCompatible,
        requiredFeatures = requiredFeatures,
    ).toEntity()

    @BeforeTest
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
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

    private fun repo(isTv: Boolean): CatalogRepository {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        return CatalogRepository(ctx, db, scope) { isTv }
    }

    private suspend fun seed() {
        db.cachedAppDao().upsertAll(
            listOf(
                entity("com.example.tv", name = "TvApp", categories = listOf("TV", "Games"), tvCompatible = true),
                entity("com.example.phone", name = "PhoneApp", categories = listOf("Games"), tvCompatible = false),
                entity("com.example.unknown", name = "UnknownApp", categories = listOf("Tools")),
                entity(
                    "com.example.telephony", name = "TelephonyApp",
                    requiredFeatures = listOf("android.hardware.telephony"),
                ),
            )
        )
    }

    @Test
    fun `tv device gets only tv-compatible results`() = runTest {
        val tv = repo(isTv = true)
        seed()
        assertEquals(
            setOf("com.example.tv", "com.example.unknown"),
            tv.allBySource(AppSource.FDROID).map { it.packageName }.toSet(),
        )
        assertEquals(listOf("com.example.tv"), tv.byCategory("TV").map { it.packageName })
        assertEquals(setOf("com.example.tv"), tv.searchLocal("TvApp").map { it.packageName }.toSet())
        assertNull(tv.byPackage("com.example.phone"))
        assertEquals("com.example.tv", tv.byPackage("com.example.tv")?.packageName)
    }

    @Test
    fun `phone device gets all results`() = runTest {
        val phone = repo(isTv = false)
        seed()
        assertEquals(
            setOf("com.example.tv", "com.example.phone", "com.example.unknown", "com.example.telephony"),
            phone.allBySource(AppSource.FDROID).map { it.packageName }.toSet(),
        )
        assertEquals("com.example.phone", phone.byPackage("com.example.phone")?.packageName)
    }

    @Test
    fun `tv category is never offered as a filter on either device`() = runTest {
        seed()
        assertEquals(listOf("Games", "Tools"), repo(isTv = false).categories())
        assertEquals(listOf("Games", "Tools"), repo(isTv = true).categories())
    }

    @Test
    fun `modernApps flow is tv-limited only on a tv device`() = runTest {
        db.cachedAppDao().upsertAll(
            listOf(
                entity("com.example.tv", name = "TvApp", tvCompatible = true)
                    .copy(source = AppSource.MODERN_APPS.name, repoUrl = DefaultRepos.MODERN_APPS.url),
                entity("com.example.phone", name = "PhoneApp", tvCompatible = false)
                    .copy(source = AppSource.MODERN_APPS.name, repoUrl = DefaultRepos.MODERN_APPS.url),
            )
        )
        assertEquals(
            listOf("com.example.tv"),
            repo(isTv = true).modernApps.first { it.isNotEmpty() }.map { it.packageName },
        )
        assertEquals(
            setOf("com.example.tv", "com.example.phone"),
            repo(isTv = false).modernApps.first { it.isNotEmpty() }.map { it.packageName }.toSet(),
        )
    }

    @Test
    fun `tv sync uses fdroid-tv repo, prunes phone modern apps and watch faces, and never queries watch faces`() =
        runTest {
            val requestedUrls = mutableListOf<String>()
            FDroidRepository.downloadOverride = { url, _ ->
                requestedUrls += url
                throw java.io.IOException("offline test double for $url")
            }
            try {
                // Seed leftover phone MODERN_APPS and WATCH_FACES rows from an earlier build.
                db.cachedAppDao().upsertAll(
                    listOf(
                        entity("com.example.phoneonly", name = "Phone Modern", tvCompatible = true)
                            .copy(source = AppSource.MODERN_APPS.name, repoUrl = DefaultRepos.MODERN_APPS.url),
                        entity("com.vayunmathur.watchface.classic", name = "Classic Face", tvCompatible = null)
                            .copy(source = AppSource.WATCH_FACES.name, repoUrl = DefaultRepos.WATCH_FACES.url),
                    ),
                )
                val tv = repo(isTv = true)
                // Even before sync, TV catalog reads exclude WATCH_FACES.
                assertEquals(emptyList(), tv.searchLocal("Classic Face"))
                assertNull(tv.byPackage("com.vayunmathur.watchface.classic"))
                assertEquals(emptyList(), tv.allBySource(AppSource.WATCH_FACES))

                val steps = mutableListOf<SyncStep>()
                val report = tv.sync(setOf(AppSource.MODERN_APPS, AppSource.WATCH_FACES)) { steps += it }
                assertEquals(listOf(SyncStep.MODERN_APPS), steps)
                assertEquals(
                    listOf("${DefaultRepos.TV_VARIANTS.url}/entry.jar"),
                    requestedUrls,
                )
                assertEquals(true, AppSource.WATCH_FACES in report.skipped)
                assertEquals(
                    DefaultRepos.ALL_TV.mapTo(mutableSetOf()) { it.url },
                    db.repoDao().all().mapTo(mutableSetOf()) { it.url },
                )
                assertEquals(emptyList(), db.cachedAppDao().all())
            } finally {
                FDroidRepository.downloadOverride = null
            }
        }
}
