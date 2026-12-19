package com.vayunmathur.appstore.tv
import com.vayunmathur.appstore.platform.TvStoreViewModel

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.toEntity
import com.vayunmathur.testsupport.pumpUntil
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The TV two-wave search with every network source switched off: the
 * on-disk catalogue answers after the debounce, a query with no hits
 * settles as searched-but-empty, and clearing the query resets state.
 */
@RunWith(RobolectricTestRunner::class)
class TvSearchOpsTest {

    private lateinit var db: AppDatabase
    private lateinit var vm: TvStoreViewModel

    @BeforeTest
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        runBlocking {
            db.cachedAppDao().upsertAll(
                listOf(
                    UnifiedApp(
                        packageName = "com.example.alpha",
                        source = AppSource.MODERN_APPS,
                        name = "Alpha",
                        summary = "the alpha app",
                        repoUrl = DefaultRepos.MODERN_APPS.url,
                    ).toEntity(),
                    UnifiedApp(
                        packageName = "com.example.beta",
                        source = AppSource.MODERN_APPS,
                        name = "Beta",
                        repoUrl = DefaultRepos.MODERN_APPS.url,
                    ).toEntity(),
                ),
            )
        }
        // Not closed: the ViewModel scope keeps collecting DB flows; the
        // in-memory DB dies with the Robolectric sandbox.
        vm = TvStoreViewModel(app, db)
        // Wait for cold-start settings hydration before pinning enabled sources
        // to the offline MODERN_APPS catalogue (network sources off).
        pumpUntil("init loaded") { vm.hasLoaded.value }
        vm.enabledSourcesFlow.value = setOf(AppSource.MODERN_APPS)
    }

    @Test
    fun `a query finds the catalogue hit after the debounce`() {
        vm.setSearch("alpha")
        pumpUntil("results", stepMs = 400L) {
            vm.search.value.results.map { it.packageName } == listOf("com.example.alpha")
        }
        assertTrue(vm.search.value.hasSearched)
        assertEquals("alpha", vm.search.value.query)
    }

    @Test
    fun `a query with no hits settles as searched and empty`() {
        vm.setSearch("zzzznothing")
        pumpUntil("settled empty", stepMs = 400L) { vm.search.value.hasSearched && vm.search.value.results.isEmpty() }
        assertTrue(vm.search.value.results.isEmpty())
    }

    @Test
    fun `clearing the query resets the search state`() {
        vm.setSearch("alpha")
        pumpUntil("results", stepMs = 400L) { vm.search.value.results.isNotEmpty() }
        vm.setSearch("")
        pumpUntil("cleared", stepMs = 400L) {
            vm.search.value.results.isEmpty() && !vm.search.value.hasSearched &&
                vm.search.value.query.isEmpty()
        }
    }

    @Test
    fun `tv excludes watch faces from enabled sources and search results`() {
        assertTrue(AppSource.WATCH_FACES !in vm.enabledSourcesFlow.value)
        runBlocking {
            db.cachedAppDao().upsert(
                UnifiedApp(
                    packageName = "com.vayunmathur.watchface.classic",
                    source = AppSource.WATCH_FACES,
                    name = "Classic Watch Face",
                    repoUrl = DefaultRepos.WATCH_FACES.url,
                ).toEntity(),
            )
        }
        vm.enabledSourcesFlow.value = setOf(AppSource.MODERN_APPS, AppSource.WATCH_FACES)
        vm.setSearch("Classic")
        pumpUntil("watch face excluded", stepMs = 400L) { vm.search.value.hasSearched }
        assertTrue(vm.search.value.results.none { it.source == AppSource.WATCH_FACES })
    }
}
