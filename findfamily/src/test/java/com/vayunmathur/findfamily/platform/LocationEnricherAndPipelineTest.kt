package com.vayunmathur.findfamily.platform

import android.app.Application
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.FFDatabase
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.domain.LocationProviderPolicy
import com.vayunmathur.findfamily.domain.WaypointMembershipPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val FIXED_TIME = Instant.parse("2026-12-10T12:00:00Z")

/**
 * Integration tests for the redesigned [LocationEnricher], [MapPageState] waypoint
 * reconciliation, and [LocationAcquisitionEngine] — including full regression
 * coverage for GitHub #1007 (self stuck at `"Unnamed Location"` and stale place
 * labels across waypoint create/rename/resize/delete).
 */
@RunWith(AndroidJUnit4::class)
class LocationEnricherAndPipelineTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: FFDatabase
    private lateinit var repo: FindFamilyRepository

    private val homeLat = 51.5
    private val homeLon = -0.12

    private fun northOf(meters: Double): Double = homeLat + meters / 111_195.0

    @BeforeTest
    fun setup() {
        LocationEnricher.clearGeocodeCacheForTesting()
        db = Room.inMemoryDatabaseBuilder(ctx, FFDatabase::class.java).allowMainThreadQueries().build()
        repo = FindFamilyRepository(ctx, db)
    }

    @AfterTest
    fun teardown() {
        LocationEnricher.clearGeocodeCacheForTesting()
        LocationProviderStatus.setUsingGpsFallback(false)
        db.close()
    }

    private fun user(
        id: Long,
        name: String,
        locationName: String = WaypointMembershipPolicy.UNNAMED_LOCATION,
        lastWaypointId: Long? = null,
    ): User =
        User(
            name = name,
            photo = null,
            locationName = locationName,
            sendingEnabled = true,
            requestStatus = RequestStatus.MUTUAL_CONNECTION,
            lastLocationChangeTime = FIXED_TIME,
            id = id,
            lastWaypointId = lastWaypointId,
        )

    private fun fix(
        userId: Long,
        lat: Double = homeLat,
        lon: Double = homeLon,
        acc: Float = 8f,
        at: Instant = FIXED_TIME,
    ): LocationValue =
        LocationValue(
            userid = userId,
            coord = Coord(lat, lon),
            speed = 0f,
            acc = acc,
            timestamp = at,
            battery = 85f,
            reportedAt = at,
            source = LocationSource.LIVE,
        )

    @Test
    fun selfEnrichmentResolvesSavedPlaceWithoutAnyPeerFixes() =
        runBlocking {
            // GitHub #1007: self starts at "Unnamed Location" with zero peers in the DB.
            val selfId = 101L
            repo.upsertUser(user(selfId, "Me"))
            val homeId = repo.waypointStore.upsert(Waypoint("Home", 200.0, Coord(homeLat, homeLon)))

            val enricher = LocationEnricher { _, _ -> "10 Downing St" }
            enricher.enrichSelf(repo, selfId, fix(selfId))

            val updated = repo.getUser(selfId)!!
            assertEquals("Home", updated.locationName)
            assertEquals(homeId, updated.lastWaypointId)
        }

    @Test
    fun waypointCreateAndRenameReconcileUsersAndPreserveDwell() =
        runBlocking {
            val selfId = 201L
            val peerId = 202L
            repo.upsertUser(user(selfId, "Me"))
            repo.upsertUser(user(peerId, "Alice"))
            val initialFixTime = Instant.fromEpochSeconds(FIXED_TIME.epochSeconds + 600)
            repo.upsertLocation(fix(selfId, at = initialFixTime))
            repo.upsertLocation(fix(peerId, at = initialFixTime))

            val enricher = LocationEnricher { _, _ -> "Baker St" }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val mapState =
                    MapPageState(
                        scope = scope,
                        repository = repo,
                        onWaypointsChanged = { enricher.reconcileAllUsers(repo) },
                    )
                mapState.setWaypointName("Home")
                mapState.setWaypointRange("200")
                mapState.setWaypointCoord(Coord(homeLat, homeLon))
                assertTrue(mapState.saveCurrentWaypoint(0L))
                var steps = 0
                while (
                    (repo.waypointStore.getAll().isEmpty() || repo.getUser(selfId)?.locationName != "Home") &&
                    steps++ < 200
                ) {
                    kotlinx.coroutines.delay(25)
                }
            } finally {
                scope.cancel()
            }

            val home = repo.waypointStore.getAll().single()
            assertEquals("Home", repo.getUser(selfId)?.locationName)
            assertEquals(home.id, repo.getUser(selfId)?.lastWaypointId)
            assertEquals("Home", repo.getUser(peerId)?.locationName)
            assertEquals(home.id, repo.getUser(peerId)?.lastWaypointId)
            val dwellBeforeRename = repo.getUser(selfId)!!.lastLocationChangeTime.epochSeconds

            repo.waypointStore.upsert(home.copy(name = "Apartment"))
            enricher.reconcileAllUsers(repo)
            assertEquals("Apartment", repo.getUser(selfId)?.locationName)
            assertEquals(home.id, repo.getUser(selfId)?.lastWaypointId)
            assertEquals(dwellBeforeRename, repo.getUser(selfId)?.lastLocationChangeTime?.epochSeconds)
            assertEquals("Apartment", repo.getUser(peerId)?.locationName)
        }

    @Test
    fun waypointMoveAndDeleteClearStalePlaceNames() =
        runBlocking {
            val selfId = 203L
            val peerId = 204L
            repo.upsertUser(user(selfId, "Me"))
            repo.upsertUser(user(peerId, "Alice"))
            repo.upsertLocation(fix(selfId))
            repo.upsertLocation(fix(peerId))
            val wpId = repo.waypointStore.upsert(Waypoint("Apartment", 200.0, Coord(homeLat, homeLon)))

            var geocodeCalls = 0
            val enricher =
                LocationEnricher { _, _ ->
                    geocodeCalls++
                    "Baker St"
                }
            enricher.reconcileAllUsers(repo)
            assertEquals("Apartment", repo.getUser(selfId)?.locationName)

            val saved = repo.waypointStore.get(wpId)
            repo.waypointStore.upsert(saved.copy(coord = Coord(homeLat + 1.0, homeLon)))
            enricher.reconcileAllUsers(repo)
            assertEquals("Baker St", repo.getUser(selfId)?.locationName)
            assertNull(repo.getUser(selfId)?.lastWaypointId)
            assertEquals("Baker St", repo.getUser(peerId)?.locationName)
            assertTrue(geocodeCalls >= 2)

            repo.waypointStore.upsert(saved.copy(coord = Coord(homeLat, homeLon)))
            enricher.reconcileAllUsers(repo)
            assertEquals("Apartment", repo.getUser(selfId)?.locationName)

            repo.waypointStore.delete(repo.waypointStore.get(wpId))
            enricher.reconcileAllUsers(repo, deletedWaypointName = "Apartment")
            assertEquals("Baker St", repo.getUser(selfId)?.locationName)
            assertNull(repo.getUser(selfId)?.lastWaypointId)
        }

    @Test
    fun geocodeIsThrottledWithinReuseRadiusAndRefreshedAfterMovement() =
        runBlocking {
            val selfId = 301L
            repo.upsertUser(user(selfId, "Me"))
            var geocodeCalls = 0
            val enricher =
                LocationEnricher { lat, _ ->
                    geocodeCalls++
                    if (lat > northOf(60.0)) "Second Ave" else "First Ave"
                }

            enricher.enrichSelf(repo, selfId, fix(selfId, lat = homeLat))
            assertEquals("First Ave", repo.getUser(selfId)?.locationName)
            assertEquals(1, geocodeCalls)

            // Fix 15 m away: reuses cached address without hitting Geocoder again.
            enricher.enrichSelf(repo, selfId, fix(selfId, lat = northOf(15.0)))
            assertEquals("First Ave", repo.getUser(selfId)?.locationName)
            assertEquals(1, geocodeCalls)

            // Fix 100 m away (>= 50 m threshold): queries Geocoder and updates address.
            enricher.enrichSelf(repo, selfId, fix(selfId, lat = northOf(100.0)))
            assertEquals("Second Ave", repo.getUser(selfId)?.locationName)
            assertEquals(2, geocodeCalls)
        }

    @Test
    fun engineReconcilesSingleNetworkListenerAndGpsNoLockAssistWithoutWatchdog() {
        val lm = ctx.getSystemService(LocationManager::class.java)
        shadowOf(lm).setLocationEnabled(true)
        shadowOf(lm).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(lm).setProviderEnabled(LocationManager.PASSIVE_PROVIDER, true)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var acceptedCount = 0
        val noopSensor =
            object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent?) = Unit

                override fun onAccuracyChanged(
                    sensor: Sensor?,
                    accuracy: Int,
                ) = Unit
            }
        val engine =
            LocationAcquisitionEngine(
                context = ctx,
                scope = scope,
                sensorListener = noopSensor,
                onAcceptedFix = { acceptedCount++ },
                onForcedFixDisplayable = {},
            )
        try {
            // Seed a fresh fix so start() does not kick off a forced fix.
            engine.lastKnownLocation =
                Location(LocationManager.GPS_PROVIDER).apply {
                    latitude = homeLat
                    longitude = homeLon
                    accuracy = 10f
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                }
            engine.start()
            assertFalse(engine.isMoving)
            assertEquals(LocationProviderPolicy.STILL_NETWORK_INTERVAL_MS, engine.lowPowerIntervalMs)
            assertFalse(LocationProviderStatus.usingGpsFallback.value)

            // Switching to moving switches the single network listener to active (lowPowerIntervalMs == 0).
            engine.startMovingNow()
            assertTrue(engine.isMoving)
            assertEquals(0L, engine.lowPowerIntervalMs)

            // After 60 s of network silence, tick() activates GPS assist cleanly without a watchdog loop.
            ShadowSystemClock.advanceBy(Duration.ofMillis(LocationProviderPolicy.NETWORK_NO_LOCK_TIMEOUT_MS + 1_000L))
            engine.tick()
            assertTrue(engine.isMoving)

            // Disabling network provider immediately flips usingGpsFallback on reconcile.
            shadowOf(lm).setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
            engine.reconcileProviders()
            assertTrue(LocationProviderStatus.usingGpsFallback.value)

            // Re-enabling network clears fallback.
            shadowOf(lm).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
            engine.reconcileProviders()
            assertFalse(LocationProviderStatus.usingGpsFallback.value)

            // Acceptable fix triggers onAcceptedFix callback.
            ShadowSystemClock.advanceBy(Duration.ofMillis(5_000L))
            val newer =
                Location(LocationManager.GPS_PROVIDER).apply {
                    latitude = homeLat
                    longitude = homeLon
                    accuracy = 5f
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                }
            engine.onLocationFix(newer)
            assertEquals(1, acceptedCount)
        } finally {
            engine.stop()
            scope.cancel()
        }
    }
}
