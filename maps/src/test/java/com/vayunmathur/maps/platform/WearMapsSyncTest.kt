package com.vayunmathur.maps.platform

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.maps.data.MapPreferences
import com.vayunmathur.maps.data.SavedPlace
import com.vayunmathur.maps.data.SavedPlaceStore
import com.vayunmathur.maps.domain.NavigationProgress
import com.vayunmathur.maps.sync.ConduitSyncTriggerHandler
import com.vayunmathur.maps.sync.ConduitSyncTriggerReceiver
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class WearMapsSyncTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        WearMapsSync.resetForTest()
    }

    @Test
    fun `start without location permission does not crash and still runs nav mirror`() = runBlocking {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(context as Application).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )

        WearMapsSync.start(context)
        assertTrue(WearMapsSync.isNavMirrorActiveForTest, "navigation mirror must still start")
        assertFalse(WearMapsSync.isLocationStartedForTest, "location must not start without permission")
        assertTrue(shadowOf(lm).requestLocationUpdateListeners.isEmpty())

        // Even when conduit connects, missing permission must not crash or register GPS.
        WearMapsSync.handleLinkState(context, WearLinkState.Connected("Watch"))
        assertFalse(WearMapsSync.isLocationStartedForTest)
        assertTrue(shadowOf(lm).requestLocationUpdateListeners.isEmpty())

        // Once permission is granted, retry starts location updates.
        shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        WearMapsSync.onLocationPermissionGranted(context)
        assertTrue(WearMapsSync.isLocationStartedForTest)
        assertTrue(shadowOf(lm).requestLocationUpdateListeners.isNotEmpty())
    }

    @Test
    fun `location starts only when conduit connects and stops on disconnect`() = runBlocking {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

        WearMapsSync.start(context)
        assertFalse(
            WearMapsSync.isLocationStartedForTest,
            "location must stay stopped while no watch is connected",
        )
        assertTrue(shadowOf(lm).requestLocationUpdateListeners.isEmpty())

        WearMapsSync.handleLinkState(context, WearLinkState.Connected("Watch"))
        assertTrue(WearMapsSync.isLocationStartedForTest)
        assertTrue(shadowOf(lm).requestLocationUpdateListeners.isNotEmpty())

        WearMapsSync.handleLinkState(context, WearLinkState.Unavailable)
        assertFalse(WearMapsSync.isLocationStartedForTest)
        assertTrue(
            shadowOf(lm).requestLocationUpdateListeners.isEmpty(),
            "GPS listeners must be removed when link drops",
        )
    }

    @Test
    fun `framework location startUpdates succeeds from background thread without Looper`() {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

        val failure = AtomicReference<Throwable?>(null)
        val manager = FrameworkLocationManager(context)
        val thread = Thread {
            try {
                manager.startUpdates(onUpdateReceived = { _, _, _ -> })
            } catch (t: Throwable) {
                failure.set(t)
            }
        }
        thread.start()
        thread.join(5_000L)
        manager.stop()
        assertNull(failure.get(), "startUpdates threw on non-looper thread: ${failure.get()}")
    }

    @Test
    fun `conduit sync trigger receiver is a no-op on watch form factor`() {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        val receiver = ConduitSyncTriggerReceiver()
        val intent = Intent(ConduitSync.ACTION).putExtra(
            ConduitSync.EXTRA_APP_ID,
            ConduitSyncTriggerHandler.APP_ID,
        )
        receiver.onReceive(context, intent)
        assertFalse(WearMapsSync.isNavMirrorActiveForTest, "watch must never start phone sync")
    }

    @Test
    fun `position throttle drops rapid compass jitter and passes interval heading and distance`() {
        val throttle = WearPositionThrottle()
        val origin = GeoPoint(0.0, 0.0)
        // First fix always publishes.
        assertTrue(throttle.shouldPublish(origin, 10, nowMs = 1_000L))
        throttle.recordPublished(origin, 10, nowMs = 1_000L)

        // 60 ms later (~16 Hz compass), 2 deg turn, 1 m jitter -> dropped.
        val jitter = GeoPoint(1.0 / 111_320.0, 0.0)
        assertFalse(throttle.shouldPublish(jitter, 12, nowMs = 1_060L))

        // Wrap-around small turn (359 -> 2 = 3 deg) -> dropped.
        throttle.recordPublished(origin, 359, nowMs = 2_000L)
        assertFalse(throttle.shouldPublish(origin, 2, nowMs = 2_200L))

        // Wrap-around >= 5 deg turn (359 -> 4 = 5 deg) -> allowed.
        assertTrue(throttle.shouldPublish(origin, 4, nowMs = 2_200L))

        // >= 5 m movement -> allowed.
        val moved6m = GeoPoint(6.0 / 111_320.0, 0.0)
        assertTrue(throttle.shouldPublish(moved6m, 359, nowMs = 2_200L))

        // >= 1.5 s elapsed -> allowed even with no movement/turn.
        assertTrue(throttle.shouldPublish(origin, 359, nowMs = 3_500L))
    }

    @Test
    fun `route publish decision preserves route during recalculating and clears on terminal states`() {
        val progress = NavigationProgress(
            snappedPosition = GeoPoint(0.0, 0.0),
            segmentIndex = 0,
            currentStepIndex = 0,
            distanceAlongRoute = 0.0,
            distanceRemaining = 1_000.0,
            distanceToNextManeuver = 200.0,
            fractionComplete = 0.0,
            etaEpochMs = 500_000L,
            courseOverGround = 0f,
            distanceOffRoute = 0.0,
        )
        val navigating = NavigationSessionManager.NavState.Navigating(progress)

        // Recalculating and Starting never wipe an active watch route.
        assertEquals(
            WearRoutePublishAction.SKIP,
            decideWearRouteAction(
                navState = NavigationSessionManager.NavState.Recalculating,
                hasRoute = true,
                routeWasActive = true,
                force = true,
                nowMs = 10_000L,
                lastRoutePublishMs = 5_000L,
            ),
        )
        assertEquals(
            WearRoutePublishAction.SKIP,
            decideWearRouteAction(
                navState = NavigationSessionManager.NavState.Starting,
                hasRoute = true,
                routeWasActive = true,
                force = false,
                nowMs = 10_000L,
                lastRoutePublishMs = 5_000L,
            ),
        )

        // Terminal states clear when route was active.
        for (terminal in listOf(
            NavigationSessionManager.NavState.Idle,
            NavigationSessionManager.NavState.Arrived,
            NavigationSessionManager.NavState.Failed("lost"),
        )) {
            assertEquals(
                WearRoutePublishAction.PUBLISH_CLEAR,
                decideWearRouteAction(
                    navState = terminal,
                    hasRoute = false,
                    routeWasActive = true,
                    force = false,
                    nowMs = 10_000L,
                    lastRoutePublishMs = 5_000L,
                ),
            )
        }

        // Navigating throttles within 5 s unless forced or route changed (lastRoutePublishMs == 0L).
        assertEquals(
            WearRoutePublishAction.SKIP,
            decideWearRouteAction(
                navState = navigating,
                hasRoute = true,
                routeWasActive = true,
                force = false,
                nowMs = 8_000L,
                lastRoutePublishMs = 5_000L,
            ),
        )
        assertEquals(
            WearRoutePublishAction.PUBLISH_ACTIVE,
            decideWearRouteAction(
                navState = navigating,
                hasRoute = true,
                routeWasActive = true,
                force = false,
                nowMs = 8_000L,
                lastRoutePublishMs = 0L,
            ),
        )
    }

    @Test
    fun `savedPlaceStore await helpers return empty without hanging and read persisted places`() = runBlocking {
        val ds = DataStoreUtils.getInstance(context)
        val store = SavedPlaceStore(ds)
        assertTrue(store.savedAwait().isEmpty())
        assertTrue(store.listsAwait().isEmpty())

        val place = SavedPlace("Cafe", 37.7749, -122.4194)
        store.setSaved(listOf(place))
        store.setLists(mapOf("Favs" to listOf(place)))
        assertEquals(listOf(place), store.savedAwait())
        assertEquals(mapOf("Favs" to listOf(place)), store.listsAwait())
    }

    @Test
    fun `triggerPush awaits bind without crashing when watch app is absent and falls back to persisted fix`() =
        runBlocking {
            val ds = DataStoreUtils.getInstance(context)
            ds.setDouble(MapPreferences.KEY_LAST_LAT, 37.7749)
            ds.setDouble(MapPreferences.KEY_LAST_LON, -122.4194)
            // Watch app is not installed under Robolectric, so awaitBound returns false cleanly
            // without throwing or hanging, and persistedLastFix resolves the stored coordinates.
            WearMapsSync.triggerPush(context, bindTimeoutMs = 100L)
            val fallback = WearMapsSync.persistedLastFix(context)
            assertEquals(37.7749, fallback?.latitude)
            assertEquals(-122.4194, fallback?.longitude)
        }
}
