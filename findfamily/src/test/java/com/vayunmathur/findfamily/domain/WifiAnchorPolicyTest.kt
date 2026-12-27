package com.vayunmathur.findfamily.domain

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure JVM tests for [WifiAnchorPolicy] stationary Wi-Fi anchor drift suppression and mobile-AP escape. */
class WifiAnchorPolicyTest {
    private val homeLat = 37.7749
    private val homeLon = -122.4194
    private val homeBssid = "AA:BB:CC:DD:EE:01"
    private val officeBssid = "AA:BB:CC:DD:EE:02"

    private fun northOf(meters: Double): Double = homeLat + meters / 111_195.0

    private fun sample(
        lat: Double = homeLat,
        lon: Double = homeLon,
        acc: Double? = 12.0,
        speed: Double? = 0.0,
        speedAcc: Double? = 0.5,
        atMs: Long,
    ) = FixSample(
        latitude = lat,
        longitude = lon,
        accuracyMeters = acc,
        speedMps = speed,
        speedAccuracyMps = speedAcc,
        elapsedMs = atMs,
    )

    private fun confirmedHomePolicy(): WifiAnchorPolicy =
        WifiAnchorPolicy().apply {
            setConnectedBssid(homeBssid)
            assertEquals(WifiAnchorVerdict.PassThrough, filter(sample(acc = 15.0, atMs = 1_000L), 1_000L))
            val second = sample(lat = northOf(5.0), acc = 10.0, atMs = 11_000L)
            assertEquals(WifiAnchorVerdict.PassThrough, filter(second, 11_000L))
            assertTrue(anchorFor(homeBssid)?.isConfirmed == true)
        }

    @Test
    fun normalizeBssidHandlesFormattingAndRejectsSentinels() {
        assertEquals("aa:bb:cc:dd:ee:01", WifiAnchorPolicy.normalizeBssid("  AA:BB:CC:DD:EE:01 "))
        assertEquals("00:1a:02:03:4c:0f", WifiAnchorPolicy.normalizeBssid("0:1A:2:3:4c:f"))
        // Locally administered unicast AP (e.g. mesh router virtual BSSID) is accepted.
        assertEquals("06:11:22:33:44:55", WifiAnchorPolicy.normalizeBssid("06:11:22:33:44:55"))

        // OS sentinel / anonymized / broadcast / multicast / malformed values are rejected.
        assertNull(WifiAnchorPolicy.normalizeBssid(null))
        assertNull(WifiAnchorPolicy.normalizeBssid(""))
        assertNull(WifiAnchorPolicy.normalizeBssid("00:00:00:00:00:00"))
        assertNull(WifiAnchorPolicy.normalizeBssid("0:0:0:0:0:0"))
        assertNull(WifiAnchorPolicy.normalizeBssid("02:00:00:00:00:00"))
        assertNull(WifiAnchorPolicy.normalizeBssid("2:0:0:0:0:0"))
        assertNull(WifiAnchorPolicy.normalizeBssid("ff:ff:ff:ff:ff:ff"))
        assertNull(WifiAnchorPolicy.normalizeBssid("01:00:5e:00:00:01"))
        assertNull(WifiAnchorPolicy.normalizeBssid("aa:bb:cc:dd:ee"))
        assertNull(WifiAnchorPolicy.normalizeBssid("zz:bb:cc:dd:ee:01"))
    }

    @Test
    fun learningRequiresTwoConsistentSettledFixesAndRefinesAccuracy() {
        val policy = WifiAnchorPolicy()
        policy.setConnectedBssid(homeBssid)

        // Coarse fix (> 50 m) does not seed an anchor.
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(sample(acc = 80.0, atMs = 1_000L), 1_000L))
        assertNull(policy.anchorFor(homeBssid))

        // High-speed fix does not seed an anchor.
        val fast = sample(acc = 10.0, speed = 8.0, atMs = 2_000L)
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(fast, 2_000L))
        assertNull(policy.anchorFor(homeBssid))

        // First good fix seeds an unconfirmed anchor (confirmedFixes = 1).
        policy.filter(sample(lat = homeLat, acc = 40.0, atMs = 10_000L), 10_000L)
        val first = assertNotNull(policy.anchorFor(homeBssid))
        assertEquals(1, first.confirmedFixes)
        assertFalse(first.isConfirmed)

        // Far second good fix resets the unconfirmed seed rather than confirming a bad jump.
        policy.filter(sample(lat = northOf(200.0), acc = 30.0, atMs = 20_000L), 20_000L)
        val resetSeed = assertNotNull(policy.anchorFor(homeBssid))
        assertEquals(1, resetSeed.confirmedFixes)
        assertEquals(northOf(200.0), resetSeed.latitude, 1e-6)

        // Consistent sharper fix within 40 m confirms the anchor and improves accuracy toward sharper fix.
        val sharpLat = northOf(210.0)
        policy.filter(sample(lat = sharpLat, acc = 8.0, atMs = 30_000L), 30_000L)
        val confirmed = assertNotNull(policy.anchorFor(homeBssid))
        assertTrue(confirmed.isConfirmed)
        assertEquals(2, confirmed.confirmedFixes)
        assertEquals(8.0, confirmed.accuracyMeters)
        // Inverse-variance smoothing weights the 8 m fix heavily over the 30 m seed.
        assertTrue(abs(confirmed.latitude - sharpLat) < abs(confirmed.latitude - northOf(200.0)))
    }

    @Test
    fun suppressesIndoorNonCoarseAndCoarseSpikesWhileAllowingJitterBand() {
        val policy = confirmedHomePolicy()
        val anchor = assertNotNull(policy.anchorFor(homeBssid))

        // Normal indoor jitter within 35 m passes through and refines the anchor.
        val jitter = sample(lat = northOf(15.0), acc = 12.0, atMs = 20_000L)
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(jitter, 20_000L))
        assertEquals(3, policy.anchorFor(homeBssid)?.confirmedFixes)

        // Isolated 120 m indoor GPS spike is suppressed to the anchor.
        val mediumSpike = sample(lat = northOf(120.0), acc = 35.0, atMs = 30_000L)
        val v1 = assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(mediumSpike, 30_000L))
        assertEquals(anchor.accuracyMeters, v1.anchor.accuracyMeters)

        // Coarse cell-tower teleport (2 km, 600 m accuracy) is suppressed to the anchor.
        val cellJump = sample(lat = northOf(2_000.0), acc = 600.0, atMs = 40_000L)
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(cellJump, 40_000L))

        // Single isolated speed spike at anchor is suppressed so it doesn't wake MovementDetector.
        val speedGlitch = sample(lat = homeLat, acc = 15.0, speed = 8.0, speedAcc = 0.5, atMs = 50_000L)
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(speedGlitch, 50_000L))

        // Single 250 m sharp spike followed by a settled home fix does not escape.
        val sharpSpike = sample(lat = northOf(250.0), acc = 20.0, atMs = 60_000L)
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(sharpSpike, 60_000L))
        val settled = sample(lat = northOf(4.0), acc = 10.0, atMs = 70_000L)
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(settled, 70_000L))
        assertFalse(policy.isMobileBssid(homeBssid))
    }

    @Test
    fun mobileHotspotEscapeHatchTriggersOnThreeConsecutiveFarGoodFixes() {
        val policy = confirmedHomePolicy()

        // Three consecutive non-coarse good-accuracy fixes > 150 m away break out on the 3rd.
        val f1 = sample(lat = northOf(180.0), acc = 20.0, atMs = 20_000L)
        val f2 = sample(lat = northOf(240.0), acc = 20.0, atMs = 30_000L)
        val f3 = sample(lat = northOf(310.0), acc = 20.0, atMs = 40_000L)
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(f1, 20_000L))
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(f2, 30_000L))
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(f3, 40_000L))

        assertTrue(policy.isMobileBssid(homeBssid))
        assertNull(policy.anchorFor(homeBssid))

        // Even when the hotspot later stops, it stays marked mobile for the session and never re-anchors.
        val stopped1 = sample(lat = northOf(310.0), acc = 8.0, atMs = 50_000L)
        val stopped2 = sample(lat = northOf(310.0), acc = 8.0, atMs = 60_000L)
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(stopped1, 50_000L))
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(stopped2, 60_000L))
        assertNull(policy.anchorFor(homeBssid))
    }

    @Test
    fun carWifiEscapeHatchTriggersOnThreeConsecutiveFastFixes() {
        val policy = confirmedHomePolicy()

        // Re-reporting the same BSSID (e.g. RSSI change) must not break the escape streak.
        val fast1 = sample(lat = northOf(15.0), acc = 15.0, speed = 6.0, atMs = 20_000L)
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(fast1, 20_000L))
        policy.setConnectedBssid(homeBssid)
        val fast2 = sample(lat = northOf(60.0), acc = 15.0, speed = 9.0, atMs = 30_000L)
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(fast2, 30_000L))
        val fast3 = sample(lat = northOf(120.0), acc = 15.0, speed = 12.0, atMs = 40_000L)
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(fast3, 40_000L))
        assertTrue(policy.isMobileBssid(homeBssid))
    }

    @Test
    fun progressiveTrainEscapeWorksWhileStationaryBadCentroidStaysSuppressed() {
        val badCentroidPolicy = confirmedHomePolicy()
        // Four consecutive 75 m accuracy fixes stuck at the same bad 200 m indoor centroid stay suppressed.
        for (i in 1..4) {
            val t = i * 20_000L
            val centroidFix = sample(lat = northOf(200.0), acc = 75.0, speed = 0.0, atMs = t)
            assertIs<WifiAnchorVerdict.Suppressed>(badCentroidPolicy.filter(centroidFix, t))
        }
        assertFalse(badCentroidPolicy.isMobileBssid(homeBssid))

        // Three consecutive 70 m accuracy fixes progressively moving further away (train Wi-Fi) escape!
        val trainPolicy = confirmedHomePolicy()
        val t1 = sample(lat = northOf(250.0), acc = 70.0, speed = null, atMs = 20_000L)
        val t2 = sample(lat = northOf(600.0), acc = 70.0, speed = null, atMs = 40_000L)
        val t3 = sample(lat = northOf(1_100.0), acc = 70.0, speed = null, atMs = 60_000L)
        assertIs<WifiAnchorVerdict.Suppressed>(trainPolicy.filter(t1, 20_000L))
        assertIs<WifiAnchorVerdict.Suppressed>(trainPolicy.filter(t2, 40_000L))
        assertEquals(WifiAnchorVerdict.PassThrough, trainPolicy.filter(t3, 60_000L))
        assertTrue(trainPolicy.isMobileBssid(homeBssid))
    }

    @Test
    fun coarseFixesAndDuplicateTimestampsAndWideGapsDoNotTriggerEscape() {
        val policy = confirmedHomePolicy()

        // Coarse fixes (> 100 m) never trigger escape.
        for (i in 1..5) {
            val t = i * 15_000L
            val coarse = sample(lat = northOf(500.0 * i), acc = 150.0, speed = 15.0, atMs = t)
            assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(coarse, t))
        }
        assertFalse(policy.isMobileBssid(homeBssid))

        // Duplicate timestamps do not advance streak.
        val dup1 = sample(lat = northOf(250.0), acc = 15.0, atMs = 100_000L)
        val dup2 = sample(lat = northOf(300.0), acc = 15.0, atMs = 100_000L)
        val dup3 = sample(lat = northOf(350.0), acc = 15.0, atMs = 100_000L)
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(dup1, 100_000L))
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(dup2, 100_000L))
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(dup3, 100_000L))
        assertFalse(policy.isMobileBssid(homeBssid))

        // Spikes separated by more than ESCAPE_STREAK_MAX_GAP_MS do not accumulate.
        val gap = WifiAnchorPolicy.ESCAPE_STREAK_MAX_GAP_MS + 1_000L
        val g1 = 100_000L + gap
        val g2 = 100_000L + 2 * gap
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(sample(lat = northOf(250.0), acc = 15.0, atMs = g1), g1))
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(sample(lat = northOf(250.0), acc = 15.0, atMs = g2), g2))
        assertFalse(policy.isMobileBssid(homeBssid))
    }

    @Test
    fun disconnectAndBssidSwitchImmediatelyStopAnchoring() {
        val policy = confirmedHomePolicy()

        // Disconnect from Wi-Fi -> 200 m jump passes through immediately.
        policy.setConnectedBssid(null)
        val afterDisconnect = sample(lat = northOf(200.0), acc = 40.0, atMs = 30_000L)
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(afterDisconnect, 30_000L))

        // Switch to an unlearned BSSID -> fixes at new location pass through and learn new anchor.
        policy.setConnectedBssid(officeBssid)
        val atOffice = sample(lat = northOf(5_000.0), acc = 12.0, atMs = 40_000L)
        assertEquals(WifiAnchorVerdict.PassThrough, policy.filter(atOffice, 40_000L))
        assertNotNull(policy.anchorFor(officeBssid))
        // Reconnecting to homeBssid still has its cached confirmed anchor ready.
        policy.setConnectedBssid(homeBssid)
        val jumpBack = sample(lat = northOf(200.0), acc = 60.0, atMs = 50_000L)
        assertIs<WifiAnchorVerdict.Suppressed>(policy.filter(jumpBack, 50_000L))
    }

    @Test
    fun lruEvictsEldestEntryBeyondMaxAnchors() {
        val policy = WifiAnchorPolicy()
        val total = WifiAnchorPolicy.MAX_ANCHORS + 5
        for (i in 0 until total) {
            val bssid = "aa:bb:cc:dd:00:${i.toString(16).padStart(2, '0')}"
            policy.setConnectedBssid(bssid)
            val t = (i + 1) * 1_000L
            policy.filter(sample(atMs = t), t)
        }
        assertEquals(WifiAnchorPolicy.MAX_ANCHORS, policy.anchorCount)
        assertNull(policy.anchorFor("aa:bb:cc:dd:00:00"))
        assertNull(policy.anchorFor("aa:bb:cc:dd:00:04"))
        assertNotNull(policy.anchorFor("aa:bb:cc:dd:00:05"))
        assertNotNull(policy.anchorFor("aa:bb:cc:dd:00:${(total - 1).toString(16).padStart(2, '0')}"))
    }
}
