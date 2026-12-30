package com.vayunmathur.appstore.util

import android.app.Application
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.FDroidRepository
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.toEntity
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.loadHome
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The phone ViewModel's Accrescent mirror path: when Accrescent is disabled
 * loadHome leaves its row empty; when enabled it fills from the Room mirror
 * cache and fails soft when offline with an empty cache.
 */
@RunWith(RobolectricTestRunner::class)
class AccrescentLoadTest {

    private lateinit var db: AppDatabase
    private lateinit var vm: AppStoreViewModel

    @BeforeTest
    fun setUp() {
        FDroidRepository.downloadOverride = { url, _ ->
            throw IOException("offline test double for $url")
        }
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        vm = AppStoreViewModel(app, db)
    }

    @AfterTest
    fun tearDown() {
        FDroidRepository.downloadOverride = null
    }

    @Test
    fun `loadHome with accrescent disabled leaves accrescent row empty`() = runBlocking {
        db.cachedAppDao().upsert(
            UnifiedApp(
                packageName = "app.accrescent.sample",
                source = AppSource.ACCRESCENT,
                name = "Accrescent Sample",
                repoUrl = DefaultRepos.ACCRESCENT.url,
                lastUpdated = 100L,
            ).toEntity(),
        )
        vm.loadHome(enabled = setOf(AppSource.MODERN_APPS))
        assertTrue(vm.accrescentAppsFlow.value.isEmpty())
    }

    @Test
    fun `loadHome with accrescent enabled loads cached mirror rows`() = runBlocking {
        db.cachedAppDao().upsert(
            UnifiedApp(
                packageName = "app.accrescent.sample",
                source = AppSource.ACCRESCENT,
                name = "Accrescent Sample",
                repoUrl = DefaultRepos.ACCRESCENT.url,
                lastUpdated = 100L,
            ).toEntity(),
        )
        vm.loadHome(enabled = setOf(AppSource.ACCRESCENT))
        assertEquals(
            listOf("app.accrescent.sample"),
            vm.accrescentAppsFlow.value.map { it.packageName },
        )
    }

    @Test
    fun `loadHome with accrescent enabled fails soft offline on an empty cache`() = runBlocking {
        vm.loadHome(enabled = setOf(AppSource.ACCRESCENT))
        assertTrue(vm.accrescentAppsFlow.value.isEmpty())
    }
}
