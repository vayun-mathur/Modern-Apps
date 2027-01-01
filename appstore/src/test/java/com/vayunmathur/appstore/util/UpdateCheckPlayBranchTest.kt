package com.vayunmathur.appstore.util
import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.toEntity
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.testsupport.pumpUntil
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The Play half of a manual update check, with Play switched on in
 * persisted settings: Play cannot dispense a session offline, so the
 * lookup answers null and the previous Play rows are kept (here:
 * none) instead of being wiped — while the catalogue half still
 * answers and the check settles.
 */
@RunWith(RobolectricTestRunner::class)
class UpdateCheckPlayBranchTest {
    private lateinit var db: AppDatabase
    private lateinit var vm: AppStoreViewModel
    private lateinit var ownPackage: String

    @BeforeTest
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ownPackage = app.packageName
        db =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        runBlocking {
            db.cachedAppDao().upsert(
                UnifiedApp(
                    packageName = ownPackage,
                    source = AppSource.MODERN_APPS,
                    name = "This Store",
                    versionCode = 99_999_999L,
                    repoUrl = DefaultRepos.MODERN_APPS.url,
                ).toEntity(),
            )
        }
        // Not closed: the ViewModel scope keeps collecting DB flows; the
        // in-memory DB dies with the Robolectric sandbox.
        val offlinePlay =
            object : com.vayunmathur.appstore.data.play.PlayRepository(app) {
                override suspend fun checkUpdates(packages: List<String>): List<UnifiedApp>? = null
            }
        vm = AppStoreViewModel(app, db, playOverride = offlinePlay)
        editSettings {
            vm.settings.setSourceEnabled(AppSource.PROPRIETARY, true)
            vm.settings.setSourceEnabled(AppSource.ACCRESCENT, false)
        }
    }

    // Pumped looper waits (see AccrescentVmOpsW5Test.enableAccrescent):
    // parking or sleep-polling this thread can wait forever on work
    // queued in the paused main looper under CI CPU contention.
    private fun editSettings(block: suspend () -> Unit) {
        val done = CompletableDeferred<Unit>()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                block()
                done.complete(Unit)
            } catch (e: Throwable) {
                done.completeExceptionally(e)
            }
        }
        pumpUntil("settings edit", stepMs = 400L) { done.isCompleted }
        done.getCompletionExceptionOrNull()?.let { throw it }
    }

    @Test
    fun `check with play enabled keeps play rows when play cannot answer`() {
        vm.checkForUpdates()
        pumpUntil("check settled", stepMs = 400L) {
            !vm.library.value.isChecking && vm.library.value.lastCheckedAt > 0L
        }
        assertTrue(vm.playUpdatesFlow.value.isEmpty())
        val all = vm.library.value.updates + vm.library.value.foreignUpdates
        assertTrue(
            all.any { it.packageName == ownPackage },
            "catalogue update missing from $all",
        )
    }
}
