package com.vayunmathur.appstore.tv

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
import com.vayunmathur.appstore.platform.TvStoreViewModel
import com.vayunmathur.testsupport.pumpUntil
import java.io.IOException
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * TV loadHome with Play and Accrescent enabled: the Accrescent row
 * comes from the cached Room mirror catalogue, and Play (unanswerable offline)
 * contributes no cluster or top-chart row, without blocking the rest.
 */
@RunWith(RobolectricTestRunner::class)
class TvLoadHomePlayAccrescentTest {

    private lateinit var vm: TvStoreViewModel

    @BeforeTest
    fun setUp() {
        FDroidRepository.downloadOverride = { url, _ ->
            throw IOException("offline test double for $url")
        }
        val app = ApplicationProvider.getApplicationContext<Application>()
        runBlocking {
            val settings = SettingsRepository(app, CoroutineScope(Dispatchers.IO))
            settings.setSourceEnabled(AppSource.PLAYSTORE, true)
            settings.setSourceEnabled(AppSource.ACCRESCENT, true)
            settings.setSourceEnabled(AppSource.MODERN_APPS, true)
            settings.setSourceEnabled(AppSource.FDROID, false)
            settings.setSourceEnabled(AppSource.IZZY, false)
            settings.setSourceEnabled(AppSource.PROPRIETARY, false)
        }
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        runBlocking {
            db.cachedAppDao().upsert(
                UnifiedApp(
                    packageName = "com.example.acc",
                    source = AppSource.ACCRESCENT,
                    name = "Acc App",
                    repoUrl = DefaultRepos.ACCRESCENT.url,
                    lastUpdated = 100L,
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
    fun `loadHome adds the accrescent row and no play row offline`() {
        vm.loadHome()
        pumpUntil("accrescent section") {
            vm.home.value.sections.any { it.id == "accrescent" }
        }
        val sections = vm.home.value.sections
        assertTrue(sections.none { it.source == AppSource.PLAYSTORE }, sections.toString())
        assertTrue(
            sections.first { it.id == "accrescent" }.apps.map { it.packageName } ==
                listOf("com.example.acc"),
        )
    }
}
