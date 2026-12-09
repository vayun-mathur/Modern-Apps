package com.vayunmathur.launcher.data

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.launcher.domain.WearAppViewMode
import com.vayunmathur.library.wearlink.launcher.WearFavorite
import com.vayunmathur.library.wearlink.launcher.WearFavoritesSnapshot
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WearLauncherStoreTest {

    private lateinit var tempDir: File
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "wear-store-test-io")
    }
    private val ioDispatcher = ioExecutor.asCoroutineDispatcher()

    @Before
    fun setUp() {
        tempDir = File(
            ApplicationProvider.getApplicationContext<Context>().cacheDir,
            "wear-store-test",
        ).apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        ioExecutor.shutdownNow()
        tempDir.deleteRecursively()
    }

    @Test
    fun `snapshots persist atomically off main thread and reject older generatedAtMillis`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val published = mutableListOf<Pair<Long, Int>>()
        val store = WearLauncherStore(
            context = ctx,
            filesDir = tempDir,
            ioDispatcher = ioDispatcher,
            publishState = { snap, count -> published += snap.generatedAtMillis to count },
            installedCountLoader = { 17 },
        )
        store.awaitLoaded()

        val newer = WearFavoritesSnapshot(
            generatedAtMillis = 2_000L,
            favorites = listOf(WearFavorite("com.example.a", ".A", "Alpha", 0)),
        )
        assertTrue(store.setSnapshot(newer, installedCount = 12))
        assertEquals(newer, store.snapshot.value)
        assertEquals(listOf(2_000L to 12), published)

        // Older snapshot must be ignored: state unchanged, no extra publish.
        val stale = WearFavoritesSnapshot(
            generatedAtMillis = 1_000L,
            favorites = listOf(WearFavorite("com.example.old", ".Old", "Old", 0)),
        )
        assertFalse(store.setSnapshot(stale, installedCount = 9))
        assertEquals(newer, store.snapshot.value)
        assertEquals(listOf(2_000L to 12), published)

        store.awaitPendingWrites()
        val leftovers = tempDir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue(leftovers.isEmpty(), "atomic write left temp files behind: $leftovers")

        // Reload in a fresh store instance.
        val reloaded = WearLauncherStore(
            context = ctx,
            filesDir = tempDir,
            ioDispatcher = ioDispatcher,
            publishState = { _, _ -> },
            installedCountLoader = { 17 },
        )
        reloaded.awaitLoaded()
        assertEquals(newer, reloaded.snapshot.value)
    }

    @Test
    fun `prefs and recents persist off main thread and reload cleanly`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val ranOnMain = AtomicBoolean(false)
        val trackingExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(
                {
                    if (Looper.myLooper() == Looper.getMainLooper()) ranOnMain.set(true)
                    r.run()
                },
                "wear-store-off-main",
            )
        }
        val dispatcher = trackingExecutor.asCoroutineDispatcher()
        try {
            val store = WearLauncherStore(
                context = ctx,
                filesDir = tempDir,
                ioDispatcher = dispatcher,
                publishState = { _, _ -> },
            )
            store.awaitLoaded()
            store.setAppViewMode(WearAppViewMode.LIST)
            store.setThemedIcons(true)
            store.recordLaunch("com.example.notes")
            store.awaitPendingWrites()
            assertFalse(ranOnMain.get(), "disk writes must run off the Main thread")

            val reloaded = WearLauncherStore(
                context = ctx,
                filesDir = tempDir,
                ioDispatcher = dispatcher,
                publishState = { _, _ -> },
            )
            reloaded.awaitLoaded()
            assertEquals(WearAppViewMode.LIST, reloaded.prefs.value.appViewOverride())
            assertTrue(reloaded.prefs.value.themedIcons)
            assertEquals(listOf("com.example.notes"), reloaded.recents.value.map { it.packageName })
        } finally {
            trackingExecutor.shutdownNow()
        }
    }

    @Test
    fun `publishWatchState without explicit count loads real installed count`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val publishedCounts = mutableListOf<Int>()
        val store = WearLauncherStore(
            context = ctx,
            filesDir = tempDir,
            ioDispatcher = ioDispatcher,
            publishState = { _, count -> publishedCounts += count },
            installedCountLoader = { 23 },
        )
        store.publishWatchState()
        store.awaitPendingWrites()
        assertEquals(listOf(23), publishedCounts)
    }
}
