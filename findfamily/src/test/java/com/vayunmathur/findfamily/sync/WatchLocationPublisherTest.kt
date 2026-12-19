package com.vayunmathur.findfamily.sync

import android.Manifest
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Shadows

@RunWith(AndroidJUnit4::class)
class WatchLocationPublisherTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val ctx: Context get() = app
    private val fixedNow = 1_700_000_000_000L

    @BeforeTest
    fun setUp() {
        WatchLocationPublisher.resetForTest()
        WatchLocationPublisher.clock = { fixedNow }
        WatchLocationPublisher.activeFixTimeoutMs = 150L
    }

    @AfterTest
    fun tearDown() {
        WatchLocationPublisher.resetForTest()
    }

    @Test
    fun batteryPercentReturnsMinusOneWhenOutOfRange() {
        assertEquals(-1, WatchLocationPublisher.normalizeBatteryPercent(Int.MIN_VALUE))
        assertEquals(-1, WatchLocationPublisher.normalizeBatteryPercent(-1))
        assertEquals(-1, WatchLocationPublisher.normalizeBatteryPercent(101))
        assertEquals(0, WatchLocationPublisher.normalizeBatteryPercent(0))
        assertEquals(65, WatchLocationPublisher.normalizeBatteryPercent(65))
        assertEquals(100, WatchLocationPublisher.normalizeBatteryPercent(100))
    }

    @Test
    fun noLocationPermissionReturnsFalse() = runBlocking {
        Shadows.shadowOf(app).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        var published = 0
        WatchLocationPublisher.putDataOverride = { published++; true }
        assertFalse(WatchLocationPublisher.publishNowSuspend(ctx, force = true))
        assertEquals(0, published)
    }

    @Test
    fun coarseOnlyPermissionUsesNetworkProviderAndSkipsGps() = runBlocking {
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        val lm = ctx.getSystemService(LocationManager::class.java)
        val shadowLm = Shadows.shadowOf(lm)
        shadowLm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowLm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)

        val attempted = mutableListOf<String>()
        WatchLocationPublisher.singleFixOverride = { _, _, provider ->
            attempted.add(provider)
            Location(provider).apply {
                latitude = 37.7749
                longitude = -122.4194
                accuracy = 50f
                time = fixedNow
            }
        }
        val published = mutableListOf<WearWatchLocation>()
        WatchLocationPublisher.putDataOverride = { published.add(it); true }

        assertTrue(WatchLocationPublisher.publishNowSuspend(ctx, force = true))
        assertEquals(listOf(LocationManager.NETWORK_PROVIDER), attempted)
        assertEquals(1, published.size)
        assertEquals(377_749_000, published.single().latE7)
    }

    @Test
    fun fusedAndNetworkProvidersPreferredBeforeGpsWithFallback() = runBlocking {
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        val lm = ctx.getSystemService(LocationManager::class.java)
        val shadowLm = Shadows.shadowOf(lm)
        shadowLm.setProviderEnabled(LocationManager.FUSED_PROVIDER, true)
        shadowLm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        shadowLm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)

        val attempted = mutableListOf<String>()
        WatchLocationPublisher.singleFixOverride = { _, _, provider ->
            attempted.add(provider)
            if (provider == LocationManager.GPS_PROVIDER) {
                Location(provider).apply {
                    latitude = 40.7128
                    longitude = -74.0060
                    accuracy = 15f
                    time = fixedNow
                }
            } else {
                null
            }
        }
        val loc = WatchLocationPublisher.currentLocation(ctx, hasFine = true)
        assertNotNull(loc)
        assertEquals(
            listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER),
            attempted,
        )
        assertEquals(LocationManager.GPS_PROVIDER, loc.provider)
    }

    @Test
    fun passiveLastKnownLocationUsedWhenRecent() = runBlocking {
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        val lm = ctx.getSystemService(LocationManager::class.java)
        val shadowLm = Shadows.shadowOf(lm)
        val passiveFix = Location(LocationManager.PASSIVE_PROVIDER).apply {
            latitude = 37.5887
            longitude = -122.3601
            accuracy = 20f
            time = fixedNow - 60_000L
        }
        shadowLm.setLastKnownLocation(LocationManager.PASSIVE_PROVIDER, passiveFix)

        val loc = WatchLocationPublisher.currentLocation(ctx, hasFine = true)
        assertNotNull(loc)
        assertEquals(37.5887, loc.latitude, 1e-6)
    }

    @Test
    fun activeTimeoutFallsBackToLastKnownLocation() = runBlocking {
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        val lm = ctx.getSystemService(LocationManager::class.java)
        val shadowLm = Shadows.shadowOf(lm)
        shadowLm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowLm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        // Stale lastKnown (older than MIN_INTERVAL_MS so active fix is attempted first).
        val staleKnown = Location(LocationManager.NETWORK_PROVIDER).apply {
            latitude = 51.5074
            longitude = -0.1278
            accuracy = 40f
            time = fixedNow - 10 * 60_000L
        }
        shadowLm.setLastKnownLocation(LocationManager.NETWORK_PROVIDER, staleKnown)

        // Simulate active providers timing out.
        WatchLocationPublisher.singleFixOverride = { _, _, _ ->
            delay(500L)
            null
        }
        val loc = WatchLocationPublisher.currentLocation(ctx, hasFine = true)
        assertNotNull(loc)
        assertEquals(51.5074, loc.latitude, 1e-6)
    }

    @Test
    fun publishIncludesSpeedAndDedupesConcurrentForceWake() = runBlocking {
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        val lm = ctx.getSystemService(LocationManager::class.java)
        val shadowLm = Shadows.shadowOf(lm)
        shadowLm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        WatchLocationPublisher.singleFixOverride = { _, _, provider ->
            Location(provider).apply {
                latitude = 37.7749
                longitude = -122.4194
                accuracy = 8f
                speed = 4.2f
                time = fixedNow
            }
        }
        val published = mutableListOf<WearWatchLocation>()
        WatchLocationPublisher.putDataOverride = { published.add(it); true }

        assertTrue(WatchLocationPublisher.publishNowSuspend(ctx, force = true, dedupeRecentForce = true))
        assertEquals(1, published.size)
        assertEquals(4.2f, published.single().speedMps)

        // Second immediate forced wake within dedupe window is a no-op returning true.
        assertTrue(WatchLocationPublisher.publishNowSuspend(ctx, force = true, dedupeRecentForce = true))
        assertEquals(1, published.size)
    }
}
