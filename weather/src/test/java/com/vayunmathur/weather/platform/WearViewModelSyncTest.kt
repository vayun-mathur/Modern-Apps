package com.vayunmathur.weather.platform

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.sync.WearWeatherSync
import org.junit.runner.RunWith
import org.robolectric.Shadows
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WearViewModelSyncTest {
    private lateinit var app: Application
    private lateinit var repo: FakeRepository
    private lateinit var vm: WeatherViewModel
    private val syncCalls = AtomicInteger(0)

    @BeforeTest
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        runCatching {
            androidx.work.WorkManager.initialize(
                app,
                androidx.work.Configuration.Builder().build(),
            )
        }
        syncCalls.set(0)
        WearWeatherSync.onRefreshRequestedForTest = { syncCalls.incrementAndGet() }
        repo = FakeRepository(app)
        vm = WeatherViewModel(app, repo)
    }

    @AfterTest
    fun tearDown() {
        WearWeatherSync.onRefreshRequestedForTest = null
    }

    private fun awaitAtLeast(target: Int) {
        var guard = 0
        while (syncCalls.get() < target && guard++ < 200) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(15)
        }
        assertTrue(syncCalls.get() >= target, "expected >= $target wear sync triggers, got ${syncCalls.get()}")
    }

    @Test
    fun deleteReorderAndSetCurrentLocationTriggerWearSync() {
        val first = SavedLocation(id = 1L, name = "Berlin", country = "DE", latitude = 52.5, longitude = 13.4, displayOrder = 0)
        val second = SavedLocation(id = 2L, name = "Paris", country = "FR", latitude = 48.8, longitude = 2.3, displayOrder = 1)
        repo.rows.value = listOf(first, second)

        vm.reorderLocations(listOf(second, first))
        awaitAtLeast(1)

        val afterReorder = syncCalls.get()
        vm.deleteLocation(first)
        awaitAtLeast(afterReorder + 1)

        val afterDelete = syncCalls.get()
        vm.setCurrentLocation("Here", 37.77, -122.42)
        awaitAtLeast(afterDelete + 1)
    }
}
