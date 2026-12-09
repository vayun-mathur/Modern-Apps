package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.data.UniflixDatabase
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.fakeHttpResponse
import com.vayunmathur.uniflix.data.uniflixTransport
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * M4 end-to-end: two overlapping single-addon refreshes of the same addon
 * never fetch concurrently, and `refreshing` outlives the first finisher.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AddonRefreshSerializationTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val repo get() = UniflixRepository.get(app)

    @BeforeTest fun setUp() {
        FakeAndroidKeyStore.install()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val db = Room.inMemoryDatabaseBuilder(app, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
        com.vayunmathur.library.util.databases[UniflixDatabase::class] = db
        UniflixRepository.resetInstanceForTest()
    }

    @AfterTest fun tearDown() { uniflixTransport = null }

    private fun await(timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (cond()) return
            Thread.sleep(20)
        }
        assertTrue(cond(), "condition not met")
    }

    @Test fun overlappingRefreshesOfOneAddonSerialize() = runBlocking {
        val id = repo.installAddon(
            AddonEntity(
                manifestUrl = "https://addons.example.com/one/manifest.json",
                baseUrl = "https://addons.example.com/one",
                addonId = "one", name = "One", version = "0.1",
            ),
        ).dbId
        val entity = repo.addonById(id)!!
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val fetches = AtomicInteger(0)
        uniflixTransport = { _ ->
            val now = inFlight.incrementAndGet()
            maxInFlight.updateAndGet { maxOf(it, now) }
            fetches.incrementAndGet()
            Thread.sleep(250)
            inFlight.decrementAndGet()
            fakeHttpResponse(
                200,
                """{"id":"one","name":"One","version":"2.0","resources":["stream"],"types":["movie"]}""",
            )
        }
        val vm = AddonsViewModel(app)
        val row = AddonRow(entity, isDefault = false)
        vm.refreshManifest(row)
        vm.refreshManifest(row)
        await { fetches.get() >= 1 && vm.refreshing }
        await { !vm.refreshing && fetches.get() == 2 }
        assertEquals(1, maxInFlight.get(), "same-addon refreshes must serialize")
        assertEquals("2.0", repo.addonById(id)?.version)
    }
}
