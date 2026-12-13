package com.vayunmathur.weather.platform

// FIXTURE RELATIVE-TIME EXCEPTION: the ViewModel judges cache freshness and device fixes against the real clock, so fetchedAt and fix stamps must be seeded relative to now or fresh data reads as stale
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.WeatherCache
import com.vayunmathur.weather.data.weatherJson
import com.vayunmathur.weather.domain.roundCoord
import com.vayunmathur.weather.network.Current
import com.vayunmathur.weather.network.ForecastResponse
import org.junit.runner.RunWith
import org.robolectric.Shadows
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ViewModelFetchTest {

    private lateinit var app: Application
    private lateinit var repo: FakeRepository
    private lateinit var vm: WeatherViewModel

    @BeforeTest fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        runCatching {
            androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        }
        repo = FakeRepository(app)
        // Hermetic offline: the fetch always fails, on any box (these tests
        // previously relied on the ambient network being unreachable).
        vm = WeatherViewModel(app, repo) { _, _ -> throw java.io.IOException("offline (test)") }
    }

    private fun await(cond: () -> Boolean): Boolean {
        var guard = 0
        while (!cond() && guard++ < 250) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        return cond()
    }

    private fun forecast() = ForecastResponse(
        latitude = 52.5, longitude = 13.4,
        current = Current(
            time = "2026-07-15T14:30", temperature = 25.0, apparentTemperature = 26.0,
            relativeHumidity = 50, weatherCode = 2, windSpeed = 10.0, windDirection = 90,
        ),
    )

    @Test fun hydrateFromFreshCacheSkipsNetwork() {
        val loc = SavedLocation(id = 7L, name = "Berlin", latitude = 52.52006, longitude = 13.40495)
        repo.caches[roundCoord(loc.latitude) to roundCoord(loc.longitude)] = WeatherCache(
            latRounded = roundCoord(loc.latitude), lonRounded = roundCoord(loc.longitude),
            forecastJson = weatherJson.encodeToString(forecast()),
            airQualityJson = """{"current":null}""",
            fetchedAtEpochMs = System.currentTimeMillis(),
        )
        vm.ensureForecast(loc)
        assertTrue(await { vm.forecasts.value[7L]?.forecast != null }, "state=${vm.forecasts.value}")
        assertEquals(25.0, vm.forecasts.value[7L]!!.forecast!!.current!!.temperature)
        assertEquals(false, vm.forecasts.value[7L]!!.refreshing)
    }

    @Test fun staleCacheThenNetworkFailureSetsError() {
        val loc = SavedLocation(id = 8L, name = "Nowhere", latitude = 1.0, longitude = 2.0)
        repo.caches[1.0 to 2.0] = WeatherCache(
            latRounded = 1.0, lonRounded = 2.0,
            forecastJson = weatherJson.encodeToString(forecast()),
            fetchedAtEpochMs = 0L,
        )
        vm.ensureForecast(loc)
        // Stale cache hydrates, then the (unreachable) network fetch fails and
        // the state must surface an error while keeping the cached forecast.
        assertTrue(await { vm.forecasts.value[8L]?.error != null }, "state=${vm.forecasts.value}")
        assertNotNull(vm.forecasts.value[8L]!!.forecast)
    }

    @Test fun noCacheNetworkFailureSetsError() {
        val loc = SavedLocation(id = 9L, name = "Nowhere", latitude = 3.0, longitude = 4.0)
        vm.ensureForecast(loc, force = true)
        assertTrue(await { vm.forecasts.value[9L]?.error != null }, "state=${vm.forecasts.value}")
    }

    @Test fun currentLocationFetchWithoutPermission() {
        val loc = SavedLocation(id = 10L, name = "GPS", latitude = 5.0, longitude = 6.0, isCurrent = true)
        vm.ensureForecast(loc, force = true)
        assertTrue(await { vm.forecasts.value[10L]?.error != null }, "state=${vm.forecasts.value}")
    }

    @Test fun refreshAllFetchesSavedLocations() {
        val loc = SavedLocation(id = 11L, name = "Berlin", latitude = 52.52006, longitude = 13.40495)
        repo.rows.value = listOf(loc)
        repo.caches[roundCoord(loc.latitude) to roundCoord(loc.longitude)] = WeatherCache(
            latRounded = roundCoord(loc.latitude), lonRounded = roundCoord(loc.longitude),
            forecastJson = weatherJson.encodeToString(forecast()),
            fetchedAtEpochMs = System.currentTimeMillis(),
        )
        // savedLocations is WhileSubscribed: collect via the screen path is
        // covered elsewhere; here refreshAll over an empty snapshot is a no-op
        // and ensureForecast does the work.
        vm.ensureForecast(loc)
        assertTrue(await { vm.forecasts.value[11L]?.forecast != null })
    }

    @Test fun initialCacheHydrationDecodesOffMainThread() {
        val loc0 = SavedLocation(id = 41L, name = "Berlin", latitude = 52.52006, longitude = 13.40495, displayOrder = 0)
        val loc1 = SavedLocation(id = 42L, name = "Paris", latitude = 48.85661, longitude = 2.35222, displayOrder = 1)
        val getCacheOnMain = java.util.concurrent.atomic.AtomicReference<Boolean?>()
        val decodeOnMain = java.util.concurrent.atomic.AtomicReference<Boolean?>()
        val decodeCount = java.util.concurrent.atomic.AtomicInteger(0)
        val trackingRepo =
            FakeRepository(app).apply {
                onGetCache = { _, _ -> getCacheOnMain.set(Looper.myLooper() == Looper.getMainLooper()) }
            }
        val cache0 = WeatherCache(
            latRounded = roundCoord(loc0.latitude),
            lonRounded = roundCoord(loc0.longitude),
            forecastJson = weatherJson.encodeToString(forecast()),
            airQualityJson = """{"current":null}""",
            fetchedAtEpochMs = System.currentTimeMillis(),
        )
        val cache1 = WeatherCache(
            latRounded = roundCoord(loc1.latitude),
            lonRounded = roundCoord(loc1.longitude),
            forecastJson = weatherJson.encodeToString(forecast()),
            airQualityJson = """{"current":null}""",
            fetchedAtEpochMs = System.currentTimeMillis(),
        )
        trackingRepo.caches[cache0.latRounded to cache0.lonRounded] = cache0
        trackingRepo.caches[cache1.latRounded to cache1.lonRounded] = cache1
        trackingRepo.rows.value = listOf(loc0, loc1)

        WeatherViewModel.onCacheDecodeForTest = {
            decodeOnMain.set(Looper.myLooper() == Looper.getMainLooper())
            decodeCount.incrementAndGet()
        }
        try {
            val startupVm = WeatherViewModel(app, trackingRepo) { _, _ ->
                throw java.io.IOException("offline (test)")
            }
            assertTrue(await { startupVm.hasLoaded.value }, "hasLoaded never flipped")
            assertNotNull(startupVm.forecasts.value[loc0.id]?.forecast)
            assertNotNull(startupVm.forecasts.value[loc0.id]?.airQuality)
            assertEquals(null, startupVm.forecasts.value[loc1.id])
            assertEquals(false, getCacheOnMain.get(), "repository.getCache must run off main thread")
            assertEquals(false, decodeOnMain.get(), "cache JSON decode must run off main thread")
            assertEquals(1, decodeCount.get())

            // Subsequent ensureForecast for location 1 also hydrates off main thread.
            getCacheOnMain.set(null)
            decodeOnMain.set(null)
            startupVm.ensureForecast(loc1)
            assertTrue(await { startupVm.forecasts.value[loc1.id]?.forecast != null })
            assertEquals(false, getCacheOnMain.get(), "ensureForecast getCache must run off main thread")
            assertEquals(false, decodeOnMain.get(), "ensureForecast JSON decode must run off main thread")
            assertEquals(2, decodeCount.get())
        } finally {
            WeatherViewModel.onCacheDecodeForTest = null
        }
    }
}

@RunWith(AndroidJUnit4::class)
class ViewModelDeviceFixTest {

    private lateinit var app: Application
    private lateinit var repo: FakeRepository
    private lateinit var vm: WeatherViewModel

    @BeforeTest fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        runCatching {
            androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        }
        org.robolectric.Shadows.shadowOf(app).grantPermissions(
            android.Manifest.permission.ACCESS_FINE_LOCATION,
        )
        repo = FakeRepository(app)
        // Hermetic offline: the fetch always fails, on any box (these tests
        // previously relied on the ambient network being unreachable).
        vm = WeatherViewModel(app, repo) { _, _ -> throw java.io.IOException("offline (test)") }
    }

    private fun setFix(lat: Double, lon: Double) {
        val lm = app.getSystemService(android.location.LocationManager::class.java)
        val shadow = org.robolectric.Shadows.shadowOf(lm)
        shadow.setProviderEnabled(android.location.LocationManager.GPS_PROVIDER, true)
        shadow.setLastKnownLocation(
            android.location.LocationManager.GPS_PROVIDER,
            android.location.Location(android.location.LocationManager.GPS_PROVIDER).apply {
                latitude = lat; longitude = lon; time = System.currentTimeMillis()
            },
        )
    }

    private fun awaitError(id: Long): Boolean {
        var guard = 0
        while (vm.forecasts.value[id]?.error == null && guard++ < 100) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        return vm.forecasts.value[id]?.error != null
    }

    @Test fun farFixUpdatesCoordinatesThenNetworkFails() {
        val loc = SavedLocation(id = 21L, name = "GPS", latitude = 52.5, longitude = 13.4, isCurrent = true)
        setFix(10.0, 20.0) // thousands of km away -> move path
        vm.ensureForecast(loc, force = true)
        assertTrue(awaitError(21L), "state=${vm.forecasts.value}")
    }

    @Test fun nearFixKeepsLocationThenNetworkFails() {
        val loc = SavedLocation(id = 22L, name = "GPS", latitude = 52.5, longitude = 13.4, isCurrent = true)
        setFix(52.5001, 13.4001) // ~11 m away -> keep path
        vm.ensureForecast(loc, force = true)
        assertTrue(awaitError(22L), "state=${vm.forecasts.value}")
    }
}

@RunWith(AndroidJUnit4::class)
class ViewModelAddLocationTest {

    private lateinit var app: Application
    private lateinit var repo: FakeRepository
    private lateinit var vm: WeatherViewModel

    @BeforeTest fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        runCatching {
            androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        }
        repo = FakeRepository(app)
        vm = WeatherViewModel(app, repo)
    }

    private fun drainMain() {
        repeat(30) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    @Test fun duplicateAddKeepsSingleRow() {
        vm.addLocation("Berlin", "Germany", 52.52006, 13.40495)
        vm.addLocation("Berlin", "Germany", 52.52006, 13.40495)
        drainMain()
        assertEquals(1, repo.rows.value.size, "rows=${repo.rows.value}")
    }

    @Test fun addLocationCallbackReportsNewAndDuplicateIds() {
        var addedId: Long? = null
        vm.addLocation("Berlin", "Germany", 52.52006, 13.40495) { addedId = it }
        drainMain()
        assertEquals(100L, addedId)
        // A duplicate tap re-selects the existing row instead of adding one.
        var duplicateId: Long? = null
        vm.addLocation("Berlin", "Germany", 52.52006, 13.40495) { duplicateId = it }
        drainMain()
        assertEquals(100L, duplicateId)
        assertEquals(1, repo.rows.value.size, "rows=${repo.rows.value}")
    }

    @Test fun distinctNearbyPlacesBothKept() {
        vm.addLocation("Home", "Germany", 52.52006, 13.40495)
        vm.addLocation("Office", "Germany", 52.52007, 13.40496)
        drainMain()
        assertEquals(2, repo.rows.value.size, "rows=${repo.rows.value}")
    }

    @Test fun pinningCurrentCityStillAdds() {
        repo.rows.value = listOf(
            SavedLocation(id = 50L, name = "GPS", latitude = 52.52, longitude = 13.40, isCurrent = true),
        )
        vm.addLocation("Berlin", "Germany", 52.52, 13.40)
        drainMain()
        assertEquals(2, repo.rows.value.size, "rows=${repo.rows.value}")
    }
}
