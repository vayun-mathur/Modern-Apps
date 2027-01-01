package com.vayunmathur.appstore.util

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.FDroidRepository
import com.vayunmathur.appstore.data.SettingsRepository
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.toEntity
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.SourceFilter
import com.vayunmathur.appstore.platform.TvSection
import com.vayunmathur.appstore.platform.TvStoreViewModel
import com.vayunmathur.appstore.platform.loadBrowse
import com.vayunmathur.appstore.platform.loadDetail
import com.vayunmathur.appstore.platform.refreshInstalled
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** W5: phone + TV ViewModel Accrescent paths backed by the F-Droid v2 mirror Room cache. */
@RunWith(RobolectricTestRunner::class)
class AccrescentVmOpsW5Test {
    private lateinit var db: AppDatabase
    private lateinit var ownPackage: String

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun seedAccrescentMirrorRows() =
        runBlocking {
            db.cachedAppDao().upsertAll(
                listOf(
                    UnifiedApp(
                        packageName = "app.alpha",
                        source = AppSource.ACCRESCENT,
                        name = "Alpha",
                        summary = "Alpha summary",
                        iconUrl = "https://static.maproj.org/mirrors/accrescent/repo/icons/alpha.png",
                        versionName = "9.9",
                        versionCode = 999_999L,
                        apkUrl = "https://static.maproj.org/mirrors/accrescent/repo/alpha.apk",
                        expectedSigners = listOf("cd".repeat(32)),
                        repoUrl = DefaultRepos.ACCRESCENT.url,
                        lastUpdated = 300L,
                    ).toEntity(),
                    UnifiedApp(
                        packageName = "app.beta",
                        source = AppSource.ACCRESCENT,
                        name = "Beta",
                        summary = "Beta summary",
                        iconUrl = "https://static.maproj.org/mirrors/accrescent/repo/icons/beta.png",
                        versionName = "2.0",
                        versionCode = 200L,
                        apkUrl = "https://static.maproj.org/mirrors/accrescent/repo/beta.apk",
                        expectedSigners = listOf("ef".repeat(32)),
                        repoUrl = DefaultRepos.ACCRESCENT.url,
                        lastUpdated = 200L,
                    ).toEntity(),
                    UnifiedApp(
                        packageName = ownPackage,
                        source = AppSource.ACCRESCENT,
                        name = "This Store",
                        summary = "Store summary",
                        versionName = "9.9",
                        versionCode = 999_999_999L,
                        apkUrl = "https://static.maproj.org/mirrors/accrescent/repo/store.apk",
                        expectedSigners = listOf("ab".repeat(32)),
                        repoUrl = DefaultRepos.ACCRESCENT.url,
                        lastUpdated = 100L,
                    ).toEntity(),
                ),
            )
        }

    @BeforeTest
    fun setUp() {
        FDroidRepository.downloadOverride = { url, _ ->
            throw IOException("offline test double for $url")
        }
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ownPackage = ctx.packageName
        db =
            Room
                .inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        seedAccrescentMirrorRows()
    }

    @AfterTest
    fun tearDown() {
        FDroidRepository.downloadOverride = null
    }

    private fun enableAccrescent(settings: SettingsRepository) {
        val done = CompletableDeferred<Unit>()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                settings.setSourceEnabled(AppSource.ACCRESCENT, true)
                done.complete(Unit)
            } catch (e: Throwable) {
                done.completeExceptionally(e)
            }
        }
        pumpUntil("accrescent source enabled") { done.isCompleted }
        done.getCompletionExceptionOrNull()?.let { throw it }
    }

    private fun await(
        description: String,
        condition: () -> Boolean,
    ) {
        pumpUntil(description, condition)
    }

    private fun pumpUntil(
        description: String,
        condition: () -> Boolean,
    ) {
        var steps = 0
        while (true) {
            Shadows
                .shadowOf(Looper.getMainLooper())
                .idleFor(PUMP_STEP_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (condition()) break
            java.util.concurrent.locks.LockSupport.parkNanos(
                java.util.concurrent.TimeUnit.MILLISECONDS
                    .toNanos(PARK_MS),
            )
            if (++steps >= MAX_PUMP_STEPS) {
                throw AssertionError("timed out (step-bounded): $description after $MAX_PUMP_STEPS pumps")
            }
        }
    }

    private companion object {
        const val PUMP_STEP_MS = 100L
        const val PARK_MS = 50L
        const val MAX_PUMP_STEPS = 6_000
    }

    @Test
    fun phoneVmAccrescentSearchSelectAndUpdateCheck() {
        val vm = AppStoreViewModel(app, db)
        enableAccrescent(vm.settings)
        seedAccrescentMirrorRows()
        vm.setSearch("alpha")
        await("accrescent search") {
            vm.search.value.results
                .any { it.packageName == "app.alpha" }
        }
        vm.loadDetail("app.alpha")
        await("accrescent detail") {
            vm.detail.value.app
                ?.versionCode == 999_999L
        }
        assertEquals(
            999_999L,
            vm.detail.value.app
                ?.versionCode,
        )

        vm.checkForUpdates()
        await("update check settles") { !vm.isCheckingUpdatesFlow.value }
        assertTrue(
            vm.library.value.updates
                .any { it.packageName == ownPackage } ||
                vm.updates.value.any { it.packageName == ownPackage },
            "expected an Accrescent update for $ownPackage, library=${vm.library.value}",
        )
        vm.updateAll()
        await("updateAll settles") { !vm.isCheckingUpdatesFlow.value }
    }

    @Test
    fun tvVmAccrescentSearchSelectAndUpdateCheck() {
        val vm = TvStoreViewModel(app, db)
        vm.enabledSourcesFlow.value = setOf(AppSource.ACCRESCENT, AppSource.MODERN_APPS)
        enableAccrescent(vm.settings)
        seedAccrescentMirrorRows()
        vm.setSearch("beta")
        await("tv accrescent search") {
            vm.search.value.results
                .any { it.packageName == "app.beta" }
        }
        vm.loadDetail("app.alpha")
        await("tv detail") {
            vm.detail.value.app
                ?.packageName == "app.alpha"
        }
        vm.checkForUpdates()
        await("tv update check settles") { !vm.isCheckingUpdatesFlow.value }
        vm.loadHome()
        await("tv home settles") { !vm.isLoadingFlow.value }
    }

    @Test
    fun phoneVmInstallAccrescentAppAttemptsDownloadAndSettles() {
        val vm = AppStoreViewModel(app, db)
        enableAccrescent(vm.settings)
        seedAccrescentMirrorRows()
        val alpha =
            UnifiedApp(
                packageName = "app.alpha",
                source = AppSource.ACCRESCENT,
                name = "Alpha",
                versionCode = 999_999L,
                apkUrl = "http://127.0.0.1:1/base.apk",
            )
        vm.loadDetail(alpha.packageName)
        await("detail") {
            vm.detail.value.app
                ?.packageName == "app.alpha"
        }
        vm.install(alpha)
        await("install settles") {
            val stage = vm.detail.value.stage
            stage == null || stage.toString().contains("Fail", ignoreCase = true)
        }
    }

    @Test
    fun phoneVmHomeBrowseAndPackageSelection() {
        val vm = AppStoreViewModel(app, db)
        enableAccrescent(vm.settings)
        seedAccrescentMirrorRows()
        vm.refresh()
        await("home sections from accrescent") {
            vm.home.value.sections
                .flatMap { it.apps }
                .any { it.packageName == "app.alpha" }
        }
        vm.loadBrowse("accrescent")
        await("browse") {
            vm.browse.value.apps
                .any { it.packageName == "app.alpha" }
        }
        assertEquals("accrescent", vm.browse.value.sectionId)

        vm.loadDetail("app.alpha")
        await("package detail") {
            vm.detail.value.app
                ?.packageName == "app.alpha"
        }
        vm.refreshInstalled()
        vm.refreshUpdateCheckStatus()
        vm.setSearchFilter(SourceFilter.ACCRESCENT)
        vm.setSearch("alpha")
        await("filtered search") {
            vm.search.value.results
                .any { it.packageName == "app.alpha" }
        }
    }

    @Test
    fun tvVmLibraryBrowseInstallAndSourceToggles() {
        val vm = TvStoreViewModel(app, db)
        vm.enabledSourcesFlow.value = setOf(AppSource.ACCRESCENT, AppSource.MODERN_APPS)
        enableAccrescent(vm.settings)
        seedAccrescentMirrorRows()
        vm.loadHome()
        await("tv home for browse") { !vm.isLoadingFlow.value }
        vm.home.value.categories
            .firstOrNull()
            ?.let { vm.selectCategory(it) }
        vm.selectCategory(null)
        val section =
            vm.home.value.sections
                .firstOrNull { it.id == "accrescent" }
                ?: TvSection(
                    id = "accrescent",
                    title = "On Accrescent",
                    source = AppSource.ACCRESCENT,
                    apps = listOf(UnifiedApp(packageName = "app.alpha", source = AppSource.ACCRESCENT, name = "Alpha")),
                )
        if (vm.home.value.sections
                .none { it.id == section.id }
        ) {
            vm.sectionsFlow.value = listOf(section)
        }
        vm.loadBrowse(section.id)
        await("tv browse settles") { !vm.browse.value.isLoading }
        assertTrue(
            vm.browse.value.apps
                .any { it.packageName == "app.alpha" },
            "browse=${vm.browse.value}",
        )
        assertEquals(section.id, vm.browse.value.sectionId)

        val alpha =
            UnifiedApp(
                packageName = "app.alpha",
                source = AppSource.ACCRESCENT,
                name = "Alpha",
                versionCode = 999_999L,
                apkUrl = "http://127.0.0.1:1/base.apk",
            )
        vm.loadDetail(alpha.packageName)
        await("tv detail for install") {
            vm.detail.value.app
                ?.packageName == "app.alpha"
        }
        vm.install(alpha)
        await("tv install settles") {
            val stage = vm.detail.value.stage
            stage == null || stage.toString().contains("Fail", ignoreCase = true)
        }
        vm.dismissInstallFailure("app.alpha")

        vm.openApp(ownPackage)
        vm.openInBrowser("https://example.org/alpha")
        vm.openInPlayStore("app.alpha")
        vm.setSourceEnabled(AppSource.PROPRIETARY, true)
        vm.setSourceEnabled(AppSource.PROPRIETARY, false)
        vm.setAutoInstallUpdates(true)
        vm.setAutoInstallUpdates(false)
        vm.setSearchFilter(SourceFilter.ACCRESCENT)
        vm.setSearch("beta")
        await("tv filtered search") {
            vm.search.value.results
                .any { it.packageName == "app.beta" }
        }
        await("tv library settles") {
            vm.library.value.apps
                .any { it.packageName == ownPackage } ||
                !vm.isLoadingFlow.value
        }
    }
}
