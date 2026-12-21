package com.vayunmathur.findfamily.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Pure JVM tests for [FixPolicy], [LocationProviderPolicy], [WaypointMembershipPolicy], and [PublishCadencePolicy]. */
class LocationPoliciesTest {
    private val baseTime = Instant.parse("2026-12-10T12:00:00Z")
    private val homeLat = 51.5
    private val homeLon = -0.12

    private fun northOf(meters: Double): Double = homeLat + meters / 111_195.0

    // ------------------------------------------------------------------
    // FixPolicy
    // ------------------------------------------------------------------

    @Test
    fun fixPolicyValidatesCoordinatesAndAccuracy() {
        assertTrue(FixPolicy.isAcceptableFix(51.5, -0.12, 15.0))
        assertTrue(FixPolicy.isAcceptableFix(-90.0, 180.0, 100.0))
        assertFalse(FixPolicy.isAcceptableFix(90.1, 0.0, 5.0))
        assertFalse(FixPolicy.isAcceptableFix(0.0, -180.1, 5.0))
        assertFalse(FixPolicy.isAcceptableFix(Double.NaN, 0.0, 5.0))
        assertFalse(FixPolicy.isAcceptableFix(0.0, Double.POSITIVE_INFINITY, 5.0))
        assertFalse(FixPolicy.isAcceptableFix(51.5, -0.12, null))
        assertFalse(FixPolicy.isAcceptableFix(51.5, -0.12, -1.0))
        assertFalse(FixPolicy.isAcceptableFix(51.5, -0.12, 100.1))
        assertFalse(FixPolicy.isAcceptableFix(51.5, -0.12, Double.NaN))
    }

    @Test
    fun fixPolicySelectionHonoursAgeAccuracyAndDisplacement() {
        val held = FixCandidate(homeLat, homeLon, accuracyMeters = 8.0, elapsedRealtimeNanos = 10_000_000_000L)
        assertTrue(FixPolicy.shouldAcceptFix(held, null))

        // Older or equal monotonic timestamp is rejected even with sharper accuracy.
        val older = FixCandidate(homeLat, homeLon, accuracyMeters = 2.0, elapsedRealtimeNanos = 9_000_000_000L)
        val sameTs = held.copy(accuracyMeters = 2.0)
        assertFalse(FixPolicy.shouldAcceptFix(older, held))
        assertFalse(FixPolicy.shouldAcceptFix(sameTs, held))

        // Fresh coarse jitter at the same spot (within 2 * (8 + 40) = 96 m) is rejected.
        val jitter =
            FixCandidate(
                latitude = northOf(45.0),
                longitude = homeLon,
                accuracyMeters = 40.0,
                elapsedRealtimeNanos = held.elapsedRealtimeNanos + 30_000_000_000L,
            )
        assertFalse(FixPolicy.shouldAcceptFix(jitter, held))

        // Equal or better accuracy replaces immediately.
        val sharper =
            FixCandidate(
                latitude = homeLat,
                longitude = homeLon,
                accuracyMeters = 8.0,
                elapsedRealtimeNanos = held.elapsedRealtimeNanos + 1_000_000_000L,
            )
        assertTrue(FixPolicy.shouldAcceptFix(sharper, held))

        // Stale held fix (> 2 min) is replaced by a coarser usable fix.
        val afterMaxAge =
            FixCandidate(
                latitude = homeLat,
                longitude = homeLon,
                accuracyMeters = 45.0,
                elapsedRealtimeNanos = held.elapsedRealtimeNanos + FixPolicy.FIX_MAX_AGE_NANOS + 1L,
            )
        assertTrue(FixPolicy.shouldAcceptFix(afterMaxAge, held))

        // Provably displaced usable fix (250 m > 2 * (8 + 30) = 76 m) replaces even inside 2 min.
        val movedIndoors =
            FixCandidate(
                latitude = northOf(250.0),
                longitude = homeLon,
                accuracyMeters = 30.0,
                elapsedRealtimeNanos = held.elapsedRealtimeNanos + 20_000_000_000L,
            )
        assertTrue(FixPolicy.shouldAcceptFix(movedIndoors, held))
    }

    @Test
    fun fixPolicyMeasuredAtDerivesMonotonicAgeAndClampsNegativeAge() {
        val nowNanos = 500_000_000_000L
        val twoMinAgoNanos = nowNanos - 2.minutes.inWholeNanoseconds
        assertEquals(baseTime - 2.minutes, FixPolicy.measuredAt(twoMinAgoNanos, nowNanos, baseTime))
        // Future monotonic timestamp clamps age to 0 rather than producing a future instant.
        assertEquals(baseTime, FixPolicy.measuredAt(nowNanos + 10_000_000_000L, nowNanos, baseTime))
    }

    // ------------------------------------------------------------------
    // LocationProviderPolicy
    // ------------------------------------------------------------------

    @Test
    fun providerPolicyPlansMovingStillPowerSaveAndFallback() {
        val stillNormal =
            LocationProviderPolicy.plan(
                ProviderPlanInput(
                    isMoving = false,
                    powerSave = false,
                    hasNetwork = true,
                    hasGps = true,
                    gpsAssistRequested = false,
                ),
            )
        assertEquals(
            ProviderRequest(
                LocationProviderPolicy.STILL_NETWORK_INTERVAL_MS,
                LocationProviderPolicy.STILL_NETWORK_MIN_DISTANCE_METERS,
            ),
            stillNormal.network,
        )
        assertNull(stillNormal.gps)
        assertFalse(stillNormal.usingGpsFallback)

        val movingPowerSaveAssist =
            LocationProviderPolicy.plan(
                ProviderPlanInput(
                    isMoving = true,
                    powerSave = true,
                    hasNetwork = true,
                    hasGps = true,
                    gpsAssistRequested = true,
                ),
            )
        assertEquals(
            ProviderRequest(LocationProviderPolicy.ACTIVE_NETWORK_INTERVAL_POWER_SAVE_MS, 0f),
            movingPowerSaveAssist.network,
        )
        assertEquals(
            ProviderRequest(LocationProviderPolicy.GPS_INTERVAL_POWER_SAVE_MS, 0f),
            movingPowerSaveAssist.gps,
        )
        assertFalse(movingPowerSaveAssist.usingGpsFallback)

        val gpsOnlyFallback =
            LocationProviderPolicy.plan(
                ProviderPlanInput(
                    isMoving = true,
                    powerSave = false,
                    hasNetwork = false,
                    hasGps = true,
                    gpsAssistRequested = false,
                ),
            )
        assertNull(gpsOnlyFallback.network)
        assertEquals(ProviderRequest(LocationProviderPolicy.GPS_INTERVAL_MS, 0f), gpsOnlyFallback.gps)
        assertTrue(gpsOnlyFallback.usingGpsFallback)
    }

    @Test
    fun providerPolicyGpsAssistTriggersOnCoarseFixOrNetworkSilence() {
        val timeout = LocationProviderPolicy.NETWORK_NO_LOCK_TIMEOUT_MS
        // Fresh request, no fix yet, under timeout: no assist.
        assertFalse(
            LocationProviderPolicy.shouldAssistWithGps(
                GpsAssistState(
                    isMoving = true,
                    hasNetwork = true,
                    lastNetworkFixElapsedMs = 0L,
                    networkRequestElapsedMs = 1_000L,
                    lastNetworkFixAccuracyMeters = null,
                    nowElapsedMs = 1_000L + timeout - 1L,
                ),
            ),
        )
        // Silent at timeout: assist turns on.
        assertTrue(
            LocationProviderPolicy.shouldAssistWithGps(
                GpsAssistState(
                    isMoving = true,
                    hasNetwork = true,
                    lastNetworkFixElapsedMs = 0L,
                    networkRequestElapsedMs = 1_000L,
                    lastNetworkFixAccuracyMeters = null,
                    nowElapsedMs = 1_000L + timeout,
                ),
            ),
        )
        // Coarse network fix (> 100 m): assist turns on immediately.
        assertTrue(
            LocationProviderPolicy.shouldAssistWithGps(
                GpsAssistState(
                    isMoving = true,
                    hasNetwork = true,
                    lastNetworkFixElapsedMs = 5_000L,
                    networkRequestElapsedMs = 1_000L,
                    lastNetworkFixAccuracyMeters = 250.0,
                    nowElapsedMs = 6_000L,
                ),
            ),
        )
        // Accurate recent network fix: assist stays off.
        assertFalse(
            LocationProviderPolicy.shouldAssistWithGps(
                GpsAssistState(
                    isMoving = true,
                    hasNetwork = true,
                    lastNetworkFixElapsedMs = 5_000L,
                    networkRequestElapsedMs = 1_000L,
                    lastNetworkFixAccuracyMeters = 25.0,
                    nowElapsedMs = 10_000L,
                ),
            ),
        )
    }

    // ------------------------------------------------------------------
    // WaypointMembershipPolicy
    // ------------------------------------------------------------------

    @Test
    fun waypointPolicyResolvesSpecificityHysteresisAndCoarseRename() {
        val outer = WaypointZone(1L, "Neighborhood", homeLat, homeLon, rangeMeters = 1_000.0)
        val inner = WaypointZone(2L, "Home", homeLat, homeLon, rangeMeters = 100.0)

        // Overlapping zones pick the most specific (smallest range).
        val insideBoth =
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId = null,
                fixLat = homeLat,
                fixLon = homeLon,
                fixAccuracyMeters = 10.0,
                zones = listOf(outer, inner),
            )
        assertEquals(MembershipResolution(2L, "Home"), insideBoth)

        // Hysteresis keeps previous zone while distance - accuracy < 1.2 * range.
        // Home range = 100 m -> exit margin = 120 m; at 115 m with 10 m acc: 115 - 10 = 105 < 120.
        val edgeStillIn =
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId = 2L,
                fixLat = northOf(115.0),
                fixLon = homeLon,
                fixAccuracyMeters = 10.0,
                zones = listOf(inner),
            )
        assertEquals(MembershipResolution(2L, "Home"), edgeStillIn)

        // Past hysteresis (150 - 10 = 140 >= 120): exited.
        val exited =
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId = 2L,
                fixLat = northOf(150.0),
                fixLon = homeLon,
                fixAccuracyMeters = 10.0,
                zones = listOf(inner),
            )
        assertEquals(MembershipResolution(null, null), exited)

        // Coarse fix (> 100 m) preserves existing zone AND reflects a rename, or clears if deleted.
        val renamed = inner.copy(name = "Apartment")
        val coarseRenamed =
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId = 2L,
                fixLat = northOf(5_000.0),
                fixLon = homeLon,
                fixAccuracyMeters = 300.0,
                zones = listOf(renamed),
            )
        assertEquals(MembershipResolution(2L, "Apartment"), coarseRenamed)

        val coarseDeleted =
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId = 2L,
                fixLat = northOf(5_000.0),
                fixLon = homeLon,
                fixAccuracyMeters = 300.0,
                zones = emptyList(),
            )
        assertEquals(MembershipResolution(null, null), coarseDeleted)
    }

    @Test
    fun waypointPolicyGeocodeThrottleAndDwellPreservation() {
        // Inside a waypoint: never geocode.
        assertFalse(
            WaypointMembershipPolicy.shouldGeocode(
                GeocodeCheckInput("Home", "Unnamed Location", null, null, homeLat, homeLon),
            ),
        )
        // Outside waypoint with placeholder name: always geocode.
        assertTrue(
            WaypointMembershipPolicy.shouldGeocode(
                GeocodeCheckInput(null, WaypointMembershipPolicy.UNNAMED_LOCATION, homeLat, homeLon, homeLat, homeLon),
            ),
        )
        // Outside waypoint with cached address within 50 m: skip geocode.
        assertFalse(
            WaypointMembershipPolicy.shouldGeocode(
                GeocodeCheckInput(null, "Main St", homeLat, homeLon, northOf(20.0), homeLon),
            ),
        )
        // Moved >= 50 m: geocode again.
        assertTrue(
            WaypointMembershipPolicy.shouldGeocode(
                GeocodeCheckInput(null, "Main St", homeLat, homeLon, northOf(75.0), homeLon),
            ),
        )

        // Renaming the same waypoint preserves previous dwell timestamp.
        assertEquals(
            1_000L,
            WaypointMembershipPolicy.nextLocationChangeEpochSec(
                LocationChangeTimeInput(
                    previousWaypointId = 2L,
                    currentWaypointId = 2L,
                    previousLocationName = "Home",
                    newLocationName = "Apartment",
                    previousChangeEpochSec = 1_000L,
                    fixTimestampEpochSec = 9_999L,
                ),
            ),
        )
        // Entering a new waypoint stamps the fix's timestamp.
        assertEquals(
            9_999L,
            WaypointMembershipPolicy.nextLocationChangeEpochSec(
                LocationChangeTimeInput(
                    previousWaypointId = null,
                    currentWaypointId = 2L,
                    previousLocationName = WaypointMembershipPolicy.UNNAMED_LOCATION,
                    newLocationName = "Home",
                    previousChangeEpochSec = 1_000L,
                    fixTimestampEpochSec = 9_999L,
                ),
            ),
        )
    }

    @Test
    fun waypointPolicyAlertsRespectSelfSilentModeAndSightings() {
        assertEquals(
            EntryExitEvent.None,
            WaypointMembershipPolicy.entryExitEvent(
                EntryExitInput(
                    isSelf = true,
                    previousWaypointId = null,
                    currentWaypointId = 1L,
                    currentWaypointName = "Home",
                    previousWaypointName = null,
                    notifyTransitions = true,
                ),
            ),
        )
        assertEquals(
            EntryExitEvent.None,
            WaypointMembershipPolicy.entryExitEvent(
                EntryExitInput(
                    isSelf = false,
                    previousWaypointId = null,
                    currentWaypointId = 1L,
                    currentWaypointName = "Home",
                    previousWaypointName = null,
                    notifyTransitions = false,
                ),
            ),
        )
        assertEquals(
            EntryExitEvent.Entered("Home"),
            WaypointMembershipPolicy.entryExitEvent(
                EntryExitInput(
                    isSelf = false,
                    previousWaypointId = null,
                    currentWaypointId = 1L,
                    currentWaypointName = "Home",
                    previousWaypointName = null,
                    notifyTransitions = true,
                ),
            ),
        )
        assertTrue(WaypointMembershipPolicy.shouldNotifyLowBattery(false, false, 15f, 80f))
        assertFalse(WaypointMembershipPolicy.shouldNotifyLowBattery(false, false, 14f, 15f))
        assertFalse(WaypointMembershipPolicy.shouldNotifyLowBattery(true, false, 10f, 80f))
        assertFalse(WaypointMembershipPolicy.shouldNotifyLowBattery(false, true, 0f, 80f))
    }

    // ------------------------------------------------------------------
    // PublishCadencePolicy
    // ------------------------------------------------------------------

    @Test
    fun publishCadenceDeduplicatesIdleStationaryTicksAndPublishesOnChanges() {
        val t0 = 100_000L
        val last =
            PublishedSnapshot(
                fixElapsedNanos = 1_000L,
                battery = 80f,
                targetIds = setOf(10L),
                publishedAtElapsedMs = t0,
            )
        // Idle stationary tick 30 s later: suppressed.
        assertFalse(
            PublishCadencePolicy.shouldPublish(
                PublishCheckInput(1_000L, 80f, setOf(10L), t0 + 30_000L, last, isMoving = false, force = false),
            ),
        )
        // Forced publish always runs.
        assertTrue(
            PublishCadencePolicy.shouldPublish(
                PublishCheckInput(1_000L, 80f, setOf(10L), t0 + 1_000L, last, isMoving = false, force = true),
            ),
        )
        // Fresh fix while stationary publishes immediately.
        assertTrue(
            PublishCadencePolicy.shouldPublish(
                PublishCheckInput(2_000L, 80f, setOf(10L), t0 + 2_000L, last, isMoving = false, force = false),
            ),
        )
        // Rapid fresh fix while moving is throttled to 10 s.
        assertFalse(
            PublishCadencePolicy.shouldPublish(
                PublishCheckInput(2_000L, 80f, setOf(10L), t0 + 5_000L, last, isMoving = true, force = false),
            ),
        )
        assertTrue(
            PublishCadencePolicy.shouldPublish(
                PublishCheckInput(2_000L, 80f, setOf(10L), t0 + 10_000L, last, isMoving = true, force = false),
            ),
        )
        // New peer added publishes immediately even with unchanged fix.
        assertTrue(
            PublishCadencePolicy.shouldPublish(
                PublishCheckInput(1_000L, 80f, setOf(10L, 11L), t0 + 5_000L, last, isMoving = false, force = false),
            ),
        )
        // Battery drop >= 2% publishes immediately.
        assertTrue(
            PublishCadencePolicy.shouldPublish(
                PublishCheckInput(1_000L, 78f, setOf(10L), t0 + 5_000L, last, isMoving = false, force = false),
            ),
        )
        // Stationary keepalive fires at 5 min.
        assertTrue(
            PublishCadencePolicy.shouldPublish(
                PublishCheckInput(
                    1_000L,
                    80f,
                    setOf(10L),
                    t0 + PublishCadencePolicy.STATIONARY_REPUBLISH_INTERVAL_MS,
                    last,
                    isMoving = false,
                    force = false,
                ),
            ),
        )
    }
}
