package com.vayunmathur.appstore.tv

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.FDroidRepository
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.play.AnonymousAuthRepository
import com.vayunmathur.appstore.data.play.PlayAuthData
import com.vayunmathur.appstore.data.play.PlayRepository
import com.vayunmathur.appstore.data.toEntity
import com.vayunmathur.appstore.platform.TvStoreViewModel
import com.vayunmathur.testsupport.pumpUntil
import java.io.IOException
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * The TV update check with Play and Accrescent enabled: Play is asked
 * only about packages the catalogue does not list and keeps its
 * previous rows when it cannot answer (offline), Accrescent reads its
 * cached mirror rows, and the check settles with a timestamp instead of wedging.
 */
@RunWith(RobolectricTestRunner::class)
class TvCheckBranchesTest {

    private lateinit var db: AppDatabase
    private lateinit var vm: TvStoreViewModel
    private lateinit var ownPackage: String

    @BeforeTest
    fun setUp() {
        FDroidRepository.downloadOverride = { url, _ ->
            throw IOException("offline test double for $url")
        }
        val app = ApplicationProvider.getApplicationContext<Application>()
        ownPackage = app.packageName
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        runBlocking {
            db.cachedAppDao().upsert(
                UnifiedApp(
                    packageName = ownPackage,
                    source = AppSource.ACCRESCENT,
                    name = "This Store",
                    versionCode = 1L,
                    repoUrl = DefaultRepos.ACCRESCENT.url,
                ).toEntity(),
            )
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
        vm = TvStoreViewModel(app, db, playOverride = offlinePlay)
        vm.enabledSourcesFlow.value = setOf(
            AppSource.PLAYSTORE, AppSource.ACCRESCENT, AppSource.MODERN_APPS,
        )
    }

    @AfterTest
    fun tearDown() {
        FDroidRepository.downloadOverride = null
    }

    @Test
    fun `check with play and accrescent enabled settles and keeps previous play rows`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val playOnlyPkg = "com.example.playonly"
        val playPkgInfo = PackageInfo().apply {
            packageName = playOnlyPkg
            applicationInfo = ApplicationInfo().apply {
                packageName = playOnlyPkg
                name = "Play Only"
            }
            longVersionCode = 1L
        }
        Shadows.shadowOf(app.packageManager).installPackage(playPkgInfo)
        val previous = UnifiedApp(playOnlyPkg, AppSource.PLAYSTORE, "Previous Play Row")
        vm.playUpdatesFlow.value = listOf(previous)
        vm.checkForUpdates()
        pumpUntil("check settled") {
            !vm.updatesUi.value.isChecking && vm.updatesUi.value.lastCheckedAt > 0L
        }
        assertTrue(
            vm.playUpdatesFlow.value.contains(previous),
            "play rows were ${vm.playUpdatesFlow.value}",
        )
        assertTrue(vm.catalogUpdatesFlow.value.none { it.packageName == ownPackage })
    }
}
