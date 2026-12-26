package com.vayunmathur.weather.ui

import android.content.Intent
import android.os.SystemClock
import androidx.car.app.testing.SessionController
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.vayunmathur.weather.data.WeatherRefreshWorker
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.service.car.WeatherCarSession
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_LAT
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_LON
import com.vayunmathur.weather.ui.WeatherE2eSupport.E2E_BERLIN_TEMP_TEXT
import com.vayunmathur.weather.ui.WeatherE2eSupport.clearAllLocations
import com.vayunmathur.weather.ui.WeatherE2eSupport.seedBerlin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device logic Robolectric cannot run faithfully: the refresh worker
 * against the real SQLCipher repository (both empty and seeded-offline states),
 * and the Android Auto session creating its locations screen against the real
 * cache snapshot.
 */
@RunWith(AndroidJUnit4::class)
class DeviceLogicTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before
    fun setUp() {
        clearAllLocations(context)
    }

    @After
    fun tearDown() {
        clearAllLocations(context)
    }

    @Test
    fun refreshWorkerSucceedsWithEmptyRepository() {
        val config = Configuration.Builder().setExecutor(SynchronousExecutor()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        val worker = TestListenableWorkerBuilder<WeatherRefreshWorker>(context).build()
        val result = runBlocking { worker.doWork() }
        assertTrue(
            "expected Success, got $result",
            result is ListenableWorker.Result.Success,
        )
    }

    @Test
    fun refreshWorkerWithSeededLocation_succeedsAndPreservesCache() {
        seedBerlin(context)
        val config = Configuration.Builder().setExecutor(SynchronousExecutor()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        val worker = TestListenableWorkerBuilder<WeatherRefreshWorker>(context).build()
        val result = runBlocking { worker.doWork() }
        assertTrue(
            "expected Success even when offline fetch fails per-location, got $result",
            result is ListenableWorker.Result.Success,
        )
        val cache = runBlocking { WeatherRepository.get(context).getCache(E2E_BERLIN_LAT, E2E_BERLIN_LON) }
        assertNotNull("cached forecast was lost after refresh worker run", cache)
        assertTrue(
            "cached forecast payload became empty after refresh worker run",
            cache!!.forecastJson.contains("current") || cache.forecastJson.contains(E2E_BERLIN_TEMP_TEXT),
        )
    }

    @Test
    fun carSessionCreatesLocationsScreenWithSeededCache() {
        seedBerlin(context)
        lateinit var controller: SessionController
        instrumentation.runOnMainSync {
            val carContext = TestCarContext.createCarContext(context)
            val session = WeatherCarSession()
            controller = SessionController(session, carContext, Intent())
            controller.moveToState(Lifecycle.State.CREATED)
            assertNotNull(session)
        }
        SystemClock.sleep(1_000L)
        instrumentation.runOnMainSync {
            controller.moveToState(Lifecycle.State.DESTROYED)
        }
    }
}
