package com.vayunmathur.appstore.util

import android.app.Application
import android.os.Looper
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppDatabase
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.DefaultRepos
import com.vayunmathur.appstore.data.FilteredPackageEntry
import com.vayunmathur.appstore.data.FilteredReason
import com.vayunmathur.appstore.data.FilteredRepoLookup
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.toEntity
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.formatFilteredReasonMessage
import com.vayunmathur.appstore.platform.loadDetail
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Deep-link routing and exact human-readable snackbar messages for filtered F-Droid and
 * IzzyOnDroid packages (GitHub issue #1013).
 */
@RunWith(RobolectricTestRunner::class)
class FilteredDeepLinkTest {
    private lateinit var app: Application
    private lateinit var db: AppDatabase
    private val collectedMessages = CopyOnWriteArrayList<AppMessages.Message>()
    private var collectorJob: Job? = null

    @BeforeTest
    fun setUp() {
        com.vayunmathur.appstore.data.FDroidRepository.downloadOverride = { url, _ ->
            throw java.io.IOException("offline test double for $url")
        }
        app = ApplicationProvider.getApplicationContext()
        db =
            Room
                .inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .setDriver(BundledSQLiteDriver())
                .allowMainThreadQueries()
                .build()
        collectedMessages.clear()
        collectorJob =
            CoroutineScope(Dispatchers.Unconfined).launch {
                AppMessages.messages.collect { collectedMessages.add(it) }
            }
    }

    @AfterTest
    fun tearDown() {
        collectorJob?.cancel()
        com.vayunmathur.appstore.data.FDroidRepository.downloadOverride = null
    }

    private fun offlinePlay() =
        object : com.vayunmathur.appstore.data.play.PlayRepository(app) {
            override suspend fun topCharts(): List<com.vayunmathur.appstore.data.play.PlayCluster> = emptyList()

            override suspend fun details(packageName: String): UnifiedApp? = null

            override suspend fun checkUpdates(packages: List<String>): List<UnifiedApp>? = null
        }

    private fun makeLookup(
        fdroidJson: String? = SAMPLE_FDROID_JSON,
        izzyJson: String? = SAMPLE_IZZY_JSON,
        onFetch: (AppSource) -> Unit = {},
    ): FilteredRepoLookup =
        FilteredRepoLookup(
            fetchJson = { source, _ ->
                onFetch(source)
                when (source) {
                    AppSource.FDROID -> fdroidJson
                    AppSource.IZZY -> izzyJson
                    else -> null
                }
            },
            clockMs = { FIXED_EPOCH_MS },
        )

    private fun pumpUntil(
        description: String,
        condition: () -> Boolean,
    ) {
        var steps = 0
        while (true) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(PUMP_STEP_MS, TimeUnit.MILLISECONDS)
            if (condition()) return
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(PARK_MS))
            if (++steps >= MAX_PUMP_STEPS) {
                throw AssertionError("timed out: $description")
            }
        }
    }

    @Test
    fun `formatFilteredReasonMessage matches exact human-readable wording for all four reasons`() {
        assertEquals(
            "Logseq is hidden from F-Droid: doesn't use reproducible builds",
            formatFilteredReasonMessage(
                app,
                FilteredPackageEntry("com.logseq.app", AppSource.FDROID, FilteredReason.NOT_REPRODUCIBLE, "Logseq"),
            ),
        )
        assertEquals(
            "Old App is hidden from F-Droid: targets API 34 (requires Android 15+)",
            formatFilteredReasonMessage(
                app,
                FilteredPackageEntry("org.example.old", AppSource.FDROID, FilteredReason.TARGET_SDK, "Old App", 34, 35),
            ),
        )
        assertEquals(
            "Legacy App is hidden from IzzyOnDroid: not reproducibly built and targets API 33 (requires Android 15+)",
            formatFilteredReasonMessage(
                app,
                FilteredPackageEntry(
                    "org.izzy.legacy",
                    AppSource.IZZY,
                    FilteredReason.NOT_REPRODUCIBLE_AND_TARGET_SDK,
                    "Legacy App",
                    33,
                    35,
                ),
            ),
        )
        assertEquals(
            "org.example.x86 is hidden from F-Droid: no compatible arm64 build",
            formatFilteredReasonMessage(
                app,
                FilteredPackageEntry("org.example.x86", AppSource.FDROID, FilteredReason.UNSUPPORTED_ABI, name = null),
            ),
        )
    }

    @Test
    fun `deep link to filtered fdroid package absent from catalog emits snackbar and pops detail`() {
        val vm = AppStoreViewModel(app, db, playOverride = offlinePlay(), filteredLookupOverride = makeLookup())
        var dismissed = false

        vm.loadDetail(
            packageName = "com.logseq.app",
            fromDeepLink = true,
            deepLinkSource = AppSource.FDROID.name,
            onFilteredMissing = { dismissed = true },
        )

        pumpUntil("filtered snackbar and dismiss") {
            dismissed && !vm.detail.value.isLoadingDetails
        }
        assertNull(vm.detail.value.app)
        assertTrue(
            collectedMessages.any {
                it.text == "Logseq is hidden from F-Droid: doesn't use reproducible builds" &&
                    it.duration == AppMessages.Duration.Long
            },
            "expected filtered snackbar, got: $collectedMessages",
        )
    }

    @Test
    fun `deep link to filtered izzy package absent from catalog shows target sdk reason and pops`() {
        val vm = AppStoreViewModel(app, db, playOverride = offlinePlay(), filteredLookupOverride = makeLookup())
        var dismissed = false

        vm.loadDetail(
            packageName = "org.izzy.legacy",
            fromDeepLink = true,
            deepLinkSource = AppSource.IZZY.name,
            onFilteredMissing = { dismissed = true },
        )

        pumpUntil("izzy filtered snackbar and dismiss") {
            dismissed && !vm.detail.value.isLoadingDetails
        }
        assertNull(vm.detail.value.app)
        assertTrue(
            collectedMessages.any {
                it.text ==
                    "Legacy App is hidden from IzzyOnDroid: not reproducibly built and targets API 33 (requires Android 15+)"
            },
            "expected izzy snackbar, got: $collectedMessages",
        )
    }

    @Test
    fun `explicit fdroid deep link to app present in another catalog repo opens detail and still shows snackbar`() {
        runBlocking {
            db.cachedAppDao().upsertAll(
                listOf(
                    UnifiedApp(
                        packageName = "com.other.hosted",
                        source = AppSource.MODERN_APPS,
                        name = "Other Hosted",
                        repoUrl = DefaultRepos.MODERN_APPS.url,
                    ).toEntity(),
                ),
            )
        }
        val vm = AppStoreViewModel(app, db, playOverride = offlinePlay(), filteredLookupOverride = makeLookup())
        var dismissed = false

        vm.loadDetail(
            packageName = "com.other.hosted",
            fromDeepLink = true,
            deepLinkSource = AppSource.FDROID.name,
            onFilteredMissing = { dismissed = true },
        )

        pumpUntil("detail loaded with fdroid filter snackbar") {
            vm.detail.value.app
                ?.packageName == "com.other.hosted" &&
                !vm.detail.value.isLoadingDetails
        }
        assertFalse(dismissed, "detail page should remain open when another source hosts the app")
        assertTrue(
            collectedMessages.any {
                it.text == "Other Hosted is hidden from F-Droid: targets API 34 (requires Android 15+)"
            },
            "expected snackbar explaining F-Droid omission, got: $collectedMessages",
        )
    }

    @Test
    fun `explicit fdroid deep link to app already in fdroid catalog skips filtered lookup`() {
        val fetches = AtomicInteger(0)
        val vm =
            AppStoreViewModel(
                app,
                db,
                playOverride = offlinePlay(),
                filteredLookupOverride = makeLookup { fetches.incrementAndGet() },
            )
        pumpUntil("init settled") { vm.hasLoaded.value && !vm.isSyncingFlow.value }
        collectedMessages.clear()
        runBlocking {
            db.cachedAppDao().upsertAll(
                listOf(
                    UnifiedApp(
                        packageName = "com.beemdevelopment.aegis",
                        source = AppSource.FDROID,
                        name = "Aegis",
                        repoUrl = DefaultRepos.FDROID.url,
                    ).toEntity(),
                ),
            )
        }

        vm.loadDetail(
            packageName = "com.beemdevelopment.aegis",
            fromDeepLink = true,
            deepLinkSource = AppSource.FDROID.name,
        )

        pumpUntil("fdroid detail loaded") {
            vm.detail.value.app
                ?.packageName == "com.beemdevelopment.aegis" &&
                !vm.detail.value.isLoadingDetails
        }
        assertEquals(0, fetches.get())
        assertTrue(collectedMessages.isEmpty(), "expected no snackbar, got: $collectedMessages")
    }

    @Test
    fun `market deep link to filtered package absent from catalog emits snackbar and pops`() {
        val vm = AppStoreViewModel(app, db, playOverride = offlinePlay(), filteredLookupOverride = makeLookup())
        var dismissed = false

        vm.loadDetail(
            packageName = "org.example.x86",
            fromDeepLink = true,
            deepLinkSource = null,
            onFilteredMissing = { dismissed = true },
        )

        pumpUntil("market filtered snackbar and dismiss") {
            dismissed && !vm.detail.value.isLoadingDetails
        }
        assertTrue(
            collectedMessages.any {
                it.text == "X86 Tool is hidden from F-Droid: no compatible arm64 build"
            },
            "expected unsupported_abi snackbar, got: $collectedMessages",
        )
    }

    @Test
    fun `offline filtered lookup falls back gracefully to play shell without crashing`() {
        val vm =
            AppStoreViewModel(
                app,
                db,
                playOverride = offlinePlay(),
                filteredLookupOverride = makeLookup(fdroidJson = null, izzyJson = null),
            )
        pumpUntil("init settled") { vm.hasLoaded.value && !vm.isSyncingFlow.value }
        collectedMessages.clear()
        var dismissed = false

        vm.loadDetail(
            packageName = "com.example.unlisted",
            fromDeepLink = true,
            deepLinkSource = AppSource.FDROID.name,
            onFilteredMissing = { dismissed = true },
        )

        pumpUntil("fallback shell loaded") {
            vm.detail.value.app
                ?.packageName == "com.example.unlisted" &&
                !vm.detail.value.isLoadingDetails
        }
        assertFalse(dismissed)
        assertEquals(
            AppSource.PROPRIETARY,
            vm.detail.value.app
                ?.source,
        )
        assertTrue(collectedMessages.isEmpty(), "expected no snackbar, got: $collectedMessages")
    }

    private companion object {
        const val FIXED_EPOCH_MS = 1_785_566_534_600L
        const val PUMP_STEP_MS = 200L
        const val PARK_MS = 50L
        const val MAX_PUMP_STEPS = 6_000

        val SAMPLE_FDROID_JSON =
            """
            {
              "schema": 1,
              "packages": {
                "com.logseq.app": {"reason": "not_reproducible", "name": "Logseq"},
                "com.other.hosted": {"reason": "target_sdk", "name": "Other Hosted", "targetSdk": 34, "minTargetSdk": 35},
                "org.example.x86": {"reason": "unsupported_abi", "name": "X86 Tool"}
              }
            }
            """.trimIndent()

        val SAMPLE_IZZY_JSON =
            """
            {
              "schema": 1,
              "packages": {
                "org.izzy.legacy": {"reason": "not_reproducible_and_target_sdk", "name": "Legacy App", "targetSdk": 33, "minTargetSdk": 35}
              }
            }
            """.trimIndent()
    }
}
