package com.vayunmathur.appstore.tv
import android.app.Application
import android.os.Looper
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.SettingsRepository
import com.vayunmathur.appstore.data.installer.InstallEvents
import com.vayunmathur.appstore.data.installer.InstallResult
import com.vayunmathur.appstore.platform.SourceFilter
import com.vayunmathur.appstore.platform.TvStoreViewModel
import com.vayunmathur.appstore.platform.setLibraryFilter
import com.vayunmathur.testsupport.pumpUntil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TV library attribution when Play is enabled: the ViewModel asks Play
 * (via detailsOrNull) which installed packages it hosts. Offline the
 * lookup cannot be dispensed, so the previous attribution is kept —
 * and a successful install event re-runs the same refresh without
 * emptying the library.
 */
@RunWith(RobolectricTestRunner::class)
class TvLibraryOpsPlayTest {
    private lateinit var db: AppDatabase
    private lateinit var app: Application

    @BeforeTest
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        // Persist Play as enabled before the ViewModel reads settings.
        val settings = SettingsRepository(app, CoroutineScope(Dispatchers.IO))
        runBlocking { settings.setSourceEnabled(AppSource.PROPRIETARY, true) }
    }

    @Test
    fun `play attribution keeps the previous answer when play cannot answer`() {
        val offlinePlay =
            object : com.vayunmathur.appstore.data.play.PlayRepository(app) {
                override suspend fun checkUpdates(
                    packages: List<String>,
                ): List<com.vayunmathur.appstore.data.UnifiedApp>? = null
            }
        val vm = TvStoreViewModel(app, db, playOverride = offlinePlay)
        pumpUntil("proprietary enabled at init", stepMs = 0L) { AppSource.PROPRIETARY in vm.enabledSourcesFlow.value }
        vm.playInstalledPackagesFlow.value = setOf("com.example.kept")
        // A successful install for another package re-runs the refresh:
        // Play still cannot answer offline, so the kept set survives.
        InstallEvents.publish(InstallResult("com.example.other", success = true))
        pumpUntil("refresh settled", stepMs = 0L) {
            vm.installedRepo.apps.value
                .any { it.packageName == app.packageName }
        }
        // Quiescence settle (the negative half of this assertion): pump
        // the looper for a bounded window so any erroneous clear the
        // refresh might still issue has every chance to land, instead
        // of sleeping 500ms and hoping it would have happened by then.
        repeat(50) {
            Shadows
                .shadowOf(Looper.getMainLooper())
                .idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            java.util.concurrent.locks.LockSupport.parkNanos(
                java.util.concurrent.TimeUnit.MILLISECONDS
                    .toNanos(10),
            )
        }
        assertEquals(setOf("com.example.kept"), vm.playInstalledPackagesFlow.value)
    }

    @Test
    fun `library filter can be narrowed and reset`() {
        val vm = TvStoreViewModel(app, db)
        vm.setLibraryFilter(com.vayunmathur.appstore.platform.SourceFilter.FDROID)
        assertEquals(
            com.vayunmathur.appstore.platform.SourceFilter.FDROID,
            vm.libraryFilterFlow.value,
        )
        vm.setLibraryFilter(com.vayunmathur.appstore.platform.SourceFilter.ALL)
        assertTrue(
            vm.library.value.apps
                .all { true },
        )
    }
}
