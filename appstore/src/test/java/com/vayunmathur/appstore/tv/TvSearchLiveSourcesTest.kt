package com.vayunmathur.appstore.tv
import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.toEntity
import com.vayunmathur.appstore.platform.TvStoreViewModel
import com.vayunmathur.testsupport.pumpUntil
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The TV search with Play and Accrescent enabled: the local catalogue
 * hit still leads, the network halves (unanswerable offline) merge in
 * as empty without erasing it, and no Play error is recorded.
 */
@RunWith(RobolectricTestRunner::class)
class TvSearchLiveSourcesTest {
    private lateinit var vm: TvStoreViewModel

    @BeforeTest
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        runBlocking {
            db.cachedAppDao().upsert(
                UnifiedApp(
                    packageName = "com.example.alpha",
                    source = AppSource.MODERN_APPS,
                    name = "Alpha",
                    summary = "the alpha app",
                    repoUrl = DefaultRepos.MODERN_APPS.url,
                ).toEntity(),
            )
        }
        val quietPlay =
            object : com.vayunmathur.appstore.data.play.PlayRepository(app) {
                override suspend fun search(query: String): List<UnifiedApp> = emptyList()

                override suspend fun topCharts(): List<com.vayunmathur.appstore.data.play.PlayCluster> = emptyList()

                override suspend fun checkUpdates(packages: List<String>): List<UnifiedApp>? = null
            }
        vm = TvStoreViewModel(app, db, playOverride = quietPlay)
        vm.enabledSourcesFlow.value =
            setOf(
                AppSource.MODERN_APPS,
                AppSource.PROPRIETARY,
                AppSource.ACCRESCENT,
            )
    }

    @Test
    fun `live sources enabled still surface the catalogue hit`() {
        vm.setSearch("alpha")
        pumpUntil("searched", stepMs = 400L) { vm.search.value.hasSearched }
        assertEquals(
            listOf("com.example.alpha"),
            vm.search.value.results
                .map { it.packageName },
        )
        assertTrue(
            vm.search.value.playError
                .isEmpty(),
            vm.search.value.playError,
        )
    }
}
