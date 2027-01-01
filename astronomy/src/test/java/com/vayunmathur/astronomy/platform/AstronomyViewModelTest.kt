package com.vayunmathur.astronomy.platform

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.astronomy.domain.engine.RaDec
import com.vayunmathur.library.sensor.DeviceOrientation
import com.vayunmathur.testsupport.awaitWithMainIdle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class, kotlin.time.ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class AstronomyViewModelTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val createdViewModels = mutableListOf<AstronomyViewModel>()

    private fun createVm(handle: SavedStateHandle = SavedStateHandle()): AstronomyViewModel =
        AstronomyViewModel(app, handle).also { createdViewModels += it }

    @BeforeTest fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @AfterTest fun tearDown() {
        createdViewModels.forEach { it.viewModelScope.cancel() }
        createdViewModels.clear()
        Dispatchers.resetMain()
    }

    private fun await(
        desc: String,
        cond: () -> Boolean,
    ) = awaitWithMainIdle(desc) { cond() }

    @Test fun `catalog loads and visible sky computes for a manual location`() {
        val vm = createVm()
        await("catalog ready") { vm.catalogReady.value }
        assertTrue(vm.catalog.stars.isNotEmpty())
        vm.setManualLocation(37.0, -122.0)
        assertEquals(37.0, vm.observer.value?.latDeg)
        await("visible sky") {
            vm.visibleSky.value.stars
                .isNotEmpty()
        }
        val sky = vm.visibleSky.value
        assertNotNull(sky.sun)
        assertNotNull(sky.moon)
        assertTrue(sky.planets.isNotEmpty())
        assertTrue(sky.deepSky.isNotEmpty())
    }

    @Test fun `settings setters clamp and persist state`() {
        val vm = createVm()
        vm.setFov(500f)
        assertEquals(120f, vm.fovDeg.value)
        vm.setFov(1f)
        assertEquals(10f, vm.fovDeg.value)
        vm.setFov(70f)
        assertEquals(70f, vm.fovDeg.value)
        vm.setShowGrid(true)
        assertTrue(vm.showGrid.value)
        vm.setShowDeepSky(false)
        assertEquals(false, vm.showDeepSky.value)
        vm.setShowPlanets(false)
        assertEquals(false, vm.showPlanets.value)
        vm.setShowSatellites(false)
        assertEquals(false, vm.showSatellites.value)
        vm.setShowSatellites(true)
        assertEquals(true, vm.showSatellites.value)
        vm.setNightMode(true)
        assertTrue(vm.nightMode.value)
        vm.setShowBelowHorizon(false)
        assertEquals(false, vm.showBelowHorizon.value)
        vm.setMagLimit(4.5f)
        assertEquals(4.5f, vm.magLimit.value)
        vm.setShowConstellations(ConstellationMode.OFF)
        assertEquals(ConstellationMode.OFF, vm.constellationMode.value)
        vm.setDevicePointing(false)
        assertTrue(vm.viewCenter.value is CenterOption.Manual)
        vm.setDevicePointing(true)
        assertTrue(vm.viewCenter.value is CenterOption.DevicePointing)
        vm.enableAr(true)
        assertTrue(vm.isArMode.value)
    }

    private fun orientation(
        pointingAzDeg: Double = 90.0,
        pointingAltDeg: Double = 30.0,
        viewRotationDeg: Double = 0.0,
    ) = DeviceOrientation(
        azimuthTrueDeg = pointingAzDeg,
        azimuthMagDeg = pointingAzDeg,
        pitchDeg = 0.0,
        rollDeg = 0.0,
        accuracy = 3,
        pointingAzTrueDeg = pointingAzDeg,
        pointingAltDeg = pointingAltDeg,
        viewRotationDeg = viewRotationDeg,
    )

    @Test fun `zoom only while device pointing keeps tracking and changes fov`() {
        val vm = createVm()
        assertTrue(vm.viewCenter.value is CenterOption.DevicePointing)
        // The zoom entry point (pinch while tracking, Settings slider):
        // field of view changes, the center keeps following the device.
        vm.setFov(35f)
        assertTrue(vm.viewCenter.value is CenterOption.DevicePointing)
        assertEquals(35f, vm.fovDeg.value)
        vm.setFov(30f)
        assertTrue(vm.viewCenter.value is CenterOption.DevicePointing)
        assertEquals(30f, vm.fovDeg.value)
        // Zoom clamps like every other path, still without swapping mode.
        vm.setFov(500f)
        assertTrue(vm.viewCenter.value is CenterOption.DevicePointing)
        assertEquals(120f, vm.fovDeg.value)
    }

    @Test fun `zoom in manual mode keeps the manual center and changes fov`() {
        val vm = createVm()
        vm.setView(centerAzRad = 1.0, centerAltRad = 0.5, fovDeg = 70f)
        assertTrue(vm.viewCenter.value is CenterOption.Manual)
        vm.setFov(25f)
        val manual = vm.viewCenter.value as CenterOption.Manual
        assertEquals(1.0, manual.azRad)
        assertEquals(0.5, manual.altRad)
        assertEquals(25f, vm.fovDeg.value)
        // A later pan/pinch view update in manual mode is unchanged:
        // both center and fov apply, still manual.
        vm.setView(centerAzRad = 1.2, centerAltRad = 0.4, fovDeg = 20f)
        val moved = vm.viewCenter.value as CenterOption.Manual
        assertEquals(1.2, moved.azRad)
        assertEquals(20f, vm.fovDeg.value)
    }

    @Test fun `reengagement after pan takeover survives zoom before and after`() {
        val vm = createVm()
        val anchor = orientation()
        vm.onOrientationSample(anchor)
        // Zoom before the takeover: still tracking, no anchor taken.
        vm.setFov(35f)
        assertTrue(vm.viewCenter.value is CenterOption.DevicePointing)
        // Pan takes manual control at the anchor orientation.
        vm.setView(centerAzRad = 1.0, centerAltRad = 0.5, fovDeg = 35f)
        assertTrue(vm.viewCenter.value is CenterOption.Manual)
        // Zoom after the takeover: manual view and center unchanged.
        vm.setFov(50f)
        assertTrue(vm.viewCenter.value is CenterOption.Manual)
        assertEquals(50f, vm.fovDeg.value)
        // A small rotation from the anchor leaves the manual view alone.
        vm.onOrientationSample(orientation(pointingAzDeg = 90.0 + 44.0))
        assertTrue(vm.viewCenter.value is CenterOption.Manual)
        // At 45 degrees or more tracking re-engages; the zoom is kept.
        vm.onOrientationSample(orientation(pointingAzDeg = 90.0 + 50.0))
        assertTrue(vm.viewCenter.value is CenterOption.DevicePointing)
        assertEquals(50f, vm.fovDeg.value)
    }

    @Test fun `manual pan takes the view off sensor tracking`() {
        val vm = createVm()
        assertTrue(vm.viewCenter.value is CenterOption.DevicePointing)
        vm.setView(centerAzRad = 1.0, centerAltRad = 0.5, fovDeg = 25f)
        val manual = vm.viewCenter.value as CenterOption.Manual
        assertEquals(1.0, manual.azRad)
        assertEquals(0.5, manual.altRad)
        assertEquals(25f, vm.fovDeg.value)
        // The gesture path clamps the field of view like every other path.
        vm.setView(centerAzRad = 1.0, centerAltRad = 0.5, fovDeg = 1f)
        assertEquals(10f, vm.fovDeg.value)
        vm.setView(centerAzRad = 1.0, centerAltRad = 0.5, fovDeg = 500f)
        assertEquals(120f, vm.fovDeg.value)
    }

    @Test fun `selection computes trajectory and rise-set, clear resets`() {
        val vm = createVm()
        await("catalog") { vm.catalogReady.value }
        vm.setManualLocation(37.0, -122.0)
        vm.selectObject("SUN")
        assertEquals("SUN", vm.selectedObjectId.value)
        await("trajectory") { vm.trajectory.value.isNotEmpty() }
        assertEquals(97, vm.trajectory.value.size)
        await("riseSet") { vm.riseSet.value != null }
        vm.clearSelection()
        assertNull(vm.selectedObjectId.value)
        assertTrue(vm.trajectory.value.isEmpty())
        assertNull(vm.riseSet.value)
    }

    @Test fun `search finds planets deep sky and stars, blank is empty`() {
        val vm = createVm()
        await("catalog") { vm.catalogReady.value }
        assertTrue(vm.search("").isEmpty())
        assertTrue(vm.search("   ").isEmpty())
        val mars = vm.search("Mars")
        assertTrue(mars.any { it.id == "PLANET_MARS" }, "got $mars")
        val trimmedMars = vm.search("  Mars  ")
        assertTrue(trimmedMars.any { it.id == "PLANET_MARS" }, "got $trimmedMars")
        val m31 = vm.search("M31")
        assertTrue(m31.isNotEmpty())
        assertTrue(vm.search("ISS").any { it.id == "SAT_25544" })
        assertTrue(vm.search("25544").any { it.id == "SAT_25544" })
        assertTrue(vm.search("Hubble").any { it.id == "SAT_20580" })
        assertTrue(vm.search("satellite").any { it.id.startsWith("SAT_") })
        assertTrue(vm.search("zzzz-no-match").none { it.id.startsWith("STAR_") && it.title.contains("zzzz") })
        // RaDec providers resolve known and unknown ids without crashing
        assertNotNull(vm.getRaDecProvider("SUN")(2460000.5))
        assertEquals(RaDec(0.0, 0.0), vm.getRaDecProvider("STAR_999999")(2460000.5))
        assertEquals(RaDec(0.0, 0.0), vm.getRaDecProvider("nope")(2460000.5))
    }

    @Test fun `magnitude limit change recomputes the sky while time is paused`() {
        val vm = createVm()
        await("catalog ready") { vm.catalogReady.value }
        vm.setManualLocation(37.0, -122.0)
        // Pause time so the one-second live ticker cannot mask a missing
        // recompute: only a magLimit-driven emission can change the sky now.
        vm.setTime(Instant.fromEpochMilliseconds(1_700_000_000_000), live = false)
        await("visible sky") {
            vm.visibleSky.value.stars
                .isNotEmpty()
        }
        val before = vm.visibleSky.value.stars.size
        vm.setMagLimit(1.0f)
        await("sky filtered by new mag limit") {
            val stars = vm.visibleSky.value.stars
            stars.size < before && stars.all { it.star.mag <= 1.0 }
        }
    }

    @Test fun `rise-set recomputes when the observer moves`() {
        val vm = createVm()
        await("catalog ready") { vm.catalogReady.value }
        vm.setManualLocation(37.0, -122.0)
        vm.selectObject("SUN")
        await("riseSet") { vm.riseSet.value?.riseJd != null }
        val firstRise = vm.riseSet.value!!.riseJd
        // Sydney sunrise is many hours away from San Francisco's; a stale
        // rise-set would keep returning the first value forever.
        vm.setManualLocation(-33.86, 151.21)
        await("riseSet for new location") {
            val rise = vm.riseSet.value?.riseJd
            rise != null && rise != firstRise
        }
    }

    @Test fun `manual location outside valid ranges is rejected`() {
        val vm = createVm()
        vm.setManualLocation(37.0, -122.0)
        vm.setManualLocation(999.0, 0.0)
        assertEquals(37.0, vm.observer.value?.latDeg)
        vm.setManualLocation(0.0, -999.0)
        assertEquals(-122.0, vm.observer.value?.lonDeg)
        // Boundary values are valid observer locations.
        vm.setManualLocation(90.0, 180.0)
        assertEquals(90.0, vm.observer.value?.latDeg)
        assertEquals(180.0, vm.observer.value?.lonDeg)
    }

    @Test fun `time scrubbing leaves live mode and live-now restores it`() {
        val vm = createVm()
        val fixed = Instant.fromEpochMilliseconds(1_700_000_000_000)
        vm.setTime(fixed, live = false)
        assertEquals(fixed, vm.simTime.value)
        assertEquals(false, vm.isLive.value)
        vm.setLiveNow()
        assertTrue(vm.isLive.value)
    }

    @Test fun `catalog repository loads built-in fallback and is idempotent`() =
        runBlocking {
            val repo =
                com.vayunmathur.astronomy.data
                    .CatalogRepository(app)
            repo.loadAll()
            val stars = repo.stars.size
            assertTrue(stars > 0)
            assertTrue(repo.constellations.isNotEmpty())
            assertTrue(repo.deepSky.isNotEmpty())
            assertTrue(repo.satellites.size >= 40, "expected bundled satellite catalog, got ${repo.satellites.size}")
            assertNotNull(repo.earth)
            repo.loadAll()
            assertEquals(stars, repo.stars.size)
        }

    @Test fun `lifecycle resume retries sensor registration that failed at start`() {
        val vm = createVm()
        // No sensors in the Robolectric environment at init: the first
        // start() must not latch as running.
        assertEquals(false, vm.orientationMgr.isRunning.value)
        val sensorManager =
            app.getSystemService(android.content.Context.SENSOR_SERVICE) as android.hardware.SensorManager
        val rv =
            org.robolectric.shadows.SensorBuilder
                .newBuilder()
                .setType(android.hardware.Sensor.TYPE_ROTATION_VECTOR)
                .setName("test-rv")
                .build()
        org.robolectric.Shadows
            .shadowOf(sensorManager)
            .addSensor(rv)
        vm.onLifecycleResume()
        assertEquals(true, vm.orientationMgr.isRunning.value)
        val event =
            org.robolectric.shadows.SensorEventBuilder
                .newBuilder(rv, floatArrayOf(0f, 0f, 0f, 1f))
                .build()
        vm.orientationMgr.onSensorChanged(event)
        await("orientation after resume retry") { vm.deviceOrientation.value != null }
    }

    @Test fun `manual view taken with no sensor sample reengages on first sample`() {
        val vm = createVm()
        // Sensors delivered nothing, so the pan captures a null anchor.
        vm.setView(centerAzRad = 1.0, centerAltRad = 0.5, fovDeg = 70f)
        assertTrue(vm.viewCenter.value is CenterOption.Manual)
        vm.onOrientationSample(orientation())
        assertTrue(vm.viewCenter.value is CenterOption.DevicePointing)
    }

    @Test fun `view center and rotation resolution`() {
        assertEquals(
            0.0 to 45.0 * Math.PI / 180.0,
            resolveViewCenter(CenterOption.DevicePointing, null).let {
                it.first to
                    it.second
            },
        )
        val manual = resolveViewCenter(CenterOption.Manual(1.0, 2.0), null)
        assertEquals(1.0 to 2.0, manual.first to manual.second)
        assertEquals(0.0, resolveViewRotation(CenterOption.Manual(1.0, 2.0), null))
        assertEquals(0.0, resolveViewRotation(CenterOption.DevicePointing, null))
    }

    @Test fun `lifecycle pause stops sensors and resume restarts them`() {
        val sensorManager =
            app.getSystemService(android.content.Context.SENSOR_SERVICE) as android.hardware.SensorManager
        val rv =
            org.robolectric.shadows.SensorBuilder
                .newBuilder()
                .setType(android.hardware.Sensor.TYPE_ROTATION_VECTOR)
                .setName("test-rv-pause")
                .build()
        org.robolectric.Shadows
            .shadowOf(sensorManager)
            .addSensor(rv)
        val vm = createVm()
        assertEquals(true, vm.orientationMgr.isRunning.value)
        vm.onLifecyclePause()
        assertEquals(false, vm.orientationMgr.isRunning.value)
        vm.onLifecycleResume()
        assertEquals(true, vm.orientationMgr.isRunning.value)
    }

    @Test fun `saved state handle restores selected object time and ar mode`() {
        val handle = SavedStateHandle()
        val first = createVm(handle)
        val fixedTime = Instant.fromEpochMilliseconds(1_710_000_000_000L)
        first.selectObject("PLANET_MARS")
        first.setTime(fixedTime, live = false)
        first.enableAr(true)

        val restored = createVm(handle)
        assertEquals("PLANET_MARS", restored.selectedObjectId.value)
        assertEquals(false, restored.isLive.value)
        assertEquals(fixedTime, restored.simTime.value)
        assertEquals(true, restored.isArMode.value)
    }

    @Test fun `prefs sanitization recovers from corrupt and out-of-range values`() {
        val sanitized =
            AstronomyPrefs.sanitizeSnapshot(
                constModeRaw = "NOT_A_REAL_MODE",
                showGrid = true,
                showDeepSky = false,
                showPlanets = true,
                magLimitRaw = Double.NaN,
                nightMode = true,
                showBelowHorizon = true,
                fovRaw = Double.POSITIVE_INFINITY,
                latRaw = 999.0,
                lonRaw = -122.0,
            )
        assertEquals(ConstellationMode.LINES, sanitized.constellationMode)
        assertEquals(AstronomyPrefs.DEFAULT_MAG_LIMIT, sanitized.magLimit)
        assertEquals(70f, sanitized.fovDeg)
        assertNull(sanitized.latDeg)
        assertNull(sanitized.lonDeg)

        val clamped =
            AstronomyPrefs.sanitizeSnapshot(
                constModeRaw = ConstellationMode.LINES_AND_ART.name,
                showGrid = false,
                showDeepSky = true,
                showPlanets = false,
                magLimitRaw = 42.0,
                nightMode = false,
                showBelowHorizon = true,
                fovRaw = 2.0,
                latRaw = 37.5,
                lonRaw = -122.4,
            )
        assertEquals(ConstellationMode.LINES_AND_ART, clamped.constellationMode)
        assertEquals(AstronomyPrefs.MAX_MAG_LIMIT, clamped.magLimit)
        assertEquals(10f, clamped.fovDeg)
        assertEquals(37.5, clamped.latDeg)
        assertEquals(-122.4, clamped.lonDeg)
        assertEquals(true, clamped.showSatellites)
    }

    @Test fun `selecting a satellite computes sky arc trajectory and clears cleanly`() {
        val vm = createVm()
        await("catalog") { vm.catalogReady.value }
        vm.setManualLocation(37.7749, -122.4194)
        vm.selectObject("SAT_25544")
        await("satellite trajectory") { vm.trajectory.value.size == 61 }
        await("satellite passes") { vm.satellitePasses.value != null }
        assertNull(vm.riseSet.value)
        vm.clearSelection()
        assertNull(vm.satellitePasses.value)
        assertTrue(vm.trajectory.value.isEmpty())
    }
}
