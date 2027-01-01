package com.vayunmathur.appstore.tv

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.FDroidRepository
import com.vayunmathur.appstore.data.SettingsRepository
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.play.PlayCluster
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.toEntity
import com.vayunmathur.appstore.platform.TvStoreViewModel
import com.vayunmathur.testsupport.pumpUntil
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * TV cold-start contract: [TvStoreViewModel.hasLoaded] flips true as soon as
 * local state (enabled sources, Room rows, installed packages) hydrates —
 * never blocked on `play.restore()`, `refreshPlayInstalledPackages()`, or
 * first-run offline repo network sync.
 */
@RunWith(RobolectricTestRunner::class)
class TvStartupNonBlockingTest {
    private lateinit var vm: TvStoreViewModel
    private lateinit var playGate: CompletableDeferred<Unit>

    @BeforeTest
    fun setUp() {
        FDroidRepository.downloadOverride = { url, _ ->
            throw IOException("offline test double for $url")
        }
        playGate = CompletableDeferred()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val setupScope = CoroutineScope(Dispatchers.IO)
        try {
            runBlocking(Dispatchers.IO) {
                val settings = SettingsRepository(app, setupScope)
                settings.setSourceEnabled(AppSource.MODERN_APPS, true)
                settings.setSourceEnabled(AppSource.PROPRIETARY, true)
                settings.setSourceEnabled(AppSource.FDROID, false)
                settings.setSourceEnabled(AppSource.IZZY, false)
                settings.setSourceEnabled(AppSource.ACCRESCENT, false)
            }
        } finally {
            setupScope.cancel()
        }
        val db =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        runBlocking {
            db.cachedAppDao().upsert(
                UnifiedApp(
                    packageName = "com.example.seed",
                    source = AppSource.MODERN_APPS,
                    name = "Seed App",
                    categories = listOf("Tools"),
                    repoUrl = DefaultRepos.MODERN_APPS.url,
                ).toEntity().copy(lastUpdated = 300L),
            )
        }
        val blockingPlay =
            object : PlayRepository(app) {
                override suspend fun topCharts(): List<PlayCluster> {
                    playGate.await()
                    return emptyList()
                }

                override suspend fun checkUpdates(packages: List<String>): List<UnifiedApp>? {
                    playGate.await()
                    return null
                }
            }
        vm = TvStoreViewModel(app, db, playOverride = blockingPlay)
    }

    @AfterTest
    fun tearDown() {
        playGate.complete(Unit)
        if (::vm.isInitialized) vm.viewModelScope.cancel()
        FDroidRepository.downloadOverride = null
    }

    @Test
    fun `hasLoaded flips true with cached rows before Play network restore completes`() {
        pumpUntil("hasLoaded with local rows") {
            vm.hasLoaded.value &&
                vm.home.value.sections
                    .any { it.id == "modern-recent" }
        }
        assertTrue(vm.hasLoaded.value)
        assertTrue(vm.hasLoadedLibrary.value)
        assertFalse(
            playGate.isCompleted,
            "hasLoaded must flip true while Play network calls are still blocked",
        )

        // Releasing the blocked Play call lets the post-startup loading indicator settle.
        playGate.complete(Unit)
        pumpUntil("post-startup network pass settled") { !vm.home.value.isLoading }
    }
}
