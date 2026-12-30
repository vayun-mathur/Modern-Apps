package com.vayunmathur.appstore.util

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.FDroidRepository
import com.vayunmathur.appstore.data.SettingsRepository
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.play.AnonymousAuthRepository
import com.vayunmathur.appstore.data.play.PlayAuthData
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.toEntity
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.testsupport.pumpUntil
import java.io.IOException
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The phone update check's Accrescent mirror branch: with Accrescent enabled
 * and a cached mirror row for an installed package, the check attributes the
 * package to Accrescent, surfaces any newer version, and settles cleanly.
 */
@RunWith(RobolectricTestRunner::class)
class PhoneCheckAccrescentTest {

    private lateinit var vm: AppStoreViewModel
    private lateinit var ownPackage: String

    @BeforeTest
    fun setUp() {
        FDroidRepository.downloadOverride = { url, _ ->
            throw IOException("offline test double for $url")
        }
        val app = ApplicationProvider.getApplicationContext<Application>()
        ownPackage = app.packageName
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        val installedVc = app.packageManager.getPackageInfo(ownPackage, 0).longVersionCode
        runBlocking {
            db.cachedAppDao().upsert(
                UnifiedApp(
                    packageName = ownPackage,
                    source = AppSource.ACCRESCENT,
                    name = "This Store",
                    versionCode = installedVc + 10L,
                    repoUrl = DefaultRepos.ACCRESCENT.url,
                ).toEntity(),
            )
            val settings = SettingsRepository(app, CoroutineScope(Dispatchers.IO))
            settings.setSourceEnabled(AppSource.ACCRESCENT, true)
            settings.setSourceEnabled(AppSource.PLAYSTORE, true)
        }
        val offlinePlay = PlayRepository(
            app,
            object : AnonymousAuthRepository() {
                override suspend fun ensureAuthData(
                    deviceProps: Properties,
                    dispenserUrls: List<String>,
                ): Result<PlayAuthData> = Result.failure(IOException("offline test double"))
            },
        )
        vm = AppStoreViewModel(app, db, playOverride = offlinePlay)
    }

    @AfterTest
    fun tearDown() {
        FDroidRepository.downloadOverride = null
    }

    @Test
    fun `check with accrescent enabled surfaces mirror update and settles`() {
        vm.checkForUpdates()
        pumpUntil("check settled") {
            !vm.library.value.isChecking && vm.library.value.lastCheckedAt > 0L
        }
        val update = vm.updates.value.firstOrNull { it.packageName == ownPackage }
        assertTrue(update != null, "updates were ${vm.updates.value}")
        assertEquals(AppSource.ACCRESCENT, update.source)
    }
}
