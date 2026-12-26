package com.vayunmathur.weather.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.WeatherCache
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.network.AirQualityCurrent
import com.vayunmathur.weather.network.AirQualityResponse
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Direct exercise of the real SQLCipher-backed [WeatherRepository] on
 * device (Robolectric has no AndroidKeyStore, so these delegates can only
 * run here). Uses fixed deterministic fixtures and clears all rows before
 * and after each test.
 */
@RunWith(AndroidJUnit4::class)
class DeviceRepositoryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        clearAllLocations(context)
    }

    @After
    fun tearDown() {
        clearAllLocations(context)
    }

    @Test
    fun repositoryCrudAndCache() =
        runBlocking {
            val repo = WeatherRepository.get(context)
            val id =
                repo.insertLocation(
                    SavedLocation(
                        name = TEST_MARKER,
                        country = "DE",
                        latitude = 52.5,
                        longitude = 13.4,
                        displayOrder = 99,
                    ),
                )
            assertTrue(id > 0)
            assertTrue(repo.getLocations().any { it.name == TEST_MARKER })
            assertTrue(repo.locations.first().any { it.name == TEST_MARKER })

            repo.updateCoordinates(id, 10.0, 20.0)
            repo.updateName(id, "$TEST_MARKER-renamed", "FR")
            var row = repo.getLocations().first { it.id == id }
            assertEquals("$TEST_MARKER-renamed", row.name)
            assertEquals("FR", row.country)
            assertEquals(10.0, row.latitude, 1e-9)

            repo.setOrder(id, 123)
            row = repo.getLocations().first { it.id == id }
            assertEquals(123, row.displayOrder)

            // Forecast + AirQuality cache round-trip with 4-decimal coordinate rounding.
            val air = AirQualityResponse(AirQualityCurrent(time = "2026-06-15T12:00", usAqi = 42, grassPollen = 15.0))
            repo.writeForecastCache(52.52006, 13.40495, ForecastResponse(52.52006, 13.40495), air, 4242L)
            val cache = repo.getCache(52.5201, 13.405)
            assertNotNull(cache)
            assertEquals(4242L, cache!!.fetchedAtEpochMs)
            assertNotNull("airQualityJson was not persisted", cache.airQualityJson)
            assertTrue("airQualityJson missing AQI 42", cache.airQualityJson!!.contains("42"))

            // Writing a null AirQuality preserves the previously cached AirQuality JSON.
            repo.writeForecastCache(52.52006, 13.40495, ForecastResponse(52.52006, 13.40495), null, 4243L)
            val updated = repo.getCache(52.5201, 13.405)
            assertNotNull(updated?.airQualityJson)
            assertEquals(4243L, updated!!.fetchedAtEpochMs)

            repo.upsertCache(WeatherCache(1.0, 2.0, "{}", null, 7L))
            assertEquals(7L, repo.getCache(1.0, 2.0)!!.fetchedAtEpochMs)

            // Current-device row replacement delegates.
            repo.replaceCurrentDeviceLocation(
                SavedLocation(name = TEST_MARKER, latitude = 1.0, longitude = 2.0, isCurrent = true),
            )
            val current = repo.getCurrentDeviceLocation()
            assertNotNull(current)
            assertEquals(TEST_MARKER, current!!.name)
            repo.deleteLocation(current)
            assertNull(repo.getCurrentDeviceLocation())
        }

    private companion object {
        private const val TEST_MARKER = "RepoTest-Fixed"
    }
}
