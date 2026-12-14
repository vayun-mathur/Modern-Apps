package com.vayunmathur.camera.domain

import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pure-JVM tests for [SphereWaypoints] spacing/overlap math and [SphereOrientation]. */
class SphereWaypointsTest {

    /** Every row's true on-sphere yaw spacing must keep at least the target overlap. */
    private fun assertOverlapHeld(hFov: Float, vFov: Float) {
        val wps = SphereWaypoints.generate(hFov, vFov)
        val byPitch = wps.groupBy { Math.round(it.pitchDeg) }
        for ((pitch, row) in byPitch) {
            val step = 360f / row.size
            val onSphereStep = step * cos(Math.toRadians(pitch.toDouble())).toFloat()
            val overlap = 1f - onSphereStep / hFov
            assertTrue(
                overlap >= SphereWaypoints.OVERLAP_FRACTION - 0.01f,
                "pitch $pitch step $onSphereStep overlap $overlap < target (hFov $hFov)",
            )
            assertTrue(row.all { it.yawDeg >= 0f && it.yawDeg < 360f }, "yaw range at pitch $pitch")
        }
        // Pitch rows are spaced by at most vFov * (1 - overlap), so vertical
        // neighbours overlap by at least the target too. The pole shots are
        // exempt from the row-step rule: the band between the top row and
        // the pole is covered by the top row reaching up vFov/2 and the
        // pole frame reaching down half its smaller FOV, asserted below.
        val pitches = byPitch.keys.map { it.toFloat() }.sorted()
        val rowPitches = pitches.filter { kotlin.math.abs(it) < 90f }
        val maxGap = rowPitches.zipWithNext { a, b -> b - a }.maxOrNull() ?: 0f
        assertTrue(
            maxGap <= vFov * (1f - SphereWaypoints.OVERLAP_FRACTION) + 1f,
            "pitch gap $maxGap too wide for vFov $vFov",
        )
        // The top row and the pole frame together must cover the pole band
        // (no black cap): their reaches meet or overlap.
        val maxPitch = pitches.maxOf { kotlin.math.abs(it) }
        val topRow = rowPitches.maxOf { kotlin.math.abs(it) }
        assertTrue(maxPitch + vFov / 2f >= 89f, "pole uncovered: maxPitch $maxPitch vFov $vFov")
        assertTrue(
            topRow + vFov / 2f + minOf(hFov, vFov) / 2f >= 90f,
            "pole band uncovered: topRow $topRow hFov $hFov vFov $vFov",
        )
        // And no waypoint may sit beyond the pole.
        assertTrue(wps.all { kotlin.math.abs(it.pitchDeg) <= 90f }, "waypoint past pole")
    }

    @Test fun spacingHoldsForRepresentativeFovs() {
        // Portrait-held frames: (horizontal, vertical) FOV in degrees.
        assertOverlapHeld(50f, 66f) // typical 1x wide (~27mm eq)
        assertOverlapHeld(85f, 95f) // ultrawide (~14mm eq)
        assertOverlapHeld(26f, 36f) // telephoto (~70mm eq)
        assertOverlapHeld(47.9f, 67.4f) // exactly 27mm eq via fovFromEq35
    }

    @Test fun defaultFovLayoutShape() {
        val wps = SphereWaypoints.generate(
            SphereWaypoints.DEFAULT_H_FOV_DEG,
            SphereWaypoints.DEFAULT_V_FOV_DEG,
        )
        // Equator 12 (30 deg steps) + two rows of 10 at ~40 deg, plus the
        // zenith and nadir shots. No 57 deg cap row: the pole shots bridge
        // from the 40 deg rows, so the old edge-touching cap ring is gone.
        assertEquals(34, wps.size)
        assertEquals(12, wps.count { it.pitchDeg == 0f })
        assertEquals(
            listOf(-90, -40, 0, 40, 90),
            wps.map { Math.round(it.pitchDeg) }.distinct().sorted(),
        )
        // First waypoint is the equator start; the guide order starts there.
        assertEquals(SphereWaypoint(0f, 0f), wps.first())
        // Pole shots come last, one straight up and one straight down.
        assertEquals(SphereWaypoint(0f, 90f), wps[wps.size - 2])
        assertEquals(SphereWaypoint(0f, -90f), wps.last())
    }

    @Test fun everyLayoutEndsWithZenithAndNadirShots() {
        for ((h, v) in listOf(50f to 66f, 85f to 95f, 26f to 36f)) {
            val wps = SphereWaypoints.generate(h, v)
            assertEquals(1, wps.count { it.pitchDeg == 90f }, "zenith missing for $h/$v")
            assertEquals(1, wps.count { it.pitchDeg == -90f }, "nadir missing for $h/$v")
            // A pole frame covers the cap out to half its smaller FOV, so it
            // must overlap the cap row: pole pitch minus that reach stays
            // below the cap row's own coverage of the pole.
            val capPitch = wps.filter { it.pitchDeg != 90f }.maxOf { it.pitchDeg }
            assertTrue(
                90f - minOf(h, v) / 2f < capPitch + v / 2f,
                "pole frame does not overlap cap row at $capPitch for $h/$v",
            )
        }
    }

    @Test fun capRowOnlyWhereThePoleShotCannotBridge() {
        // POCO-class main lens (27mm eq): the pole shots bridge from the
        // ~40 deg rows, so no cap ring at ~57 deg is demanded.
        val poco = SphereWaypoints.generate(47.9f, 67.4f)
        assertEquals(35, poco.size)
        assertTrue(poco.none { Math.round(it.pitchDeg) in 50..65 }, "cap row kept for 47.9/67.4")
        // A squarer, narrower frame (40/55) leaves too wide a gap to the
        // pole: the cap row stays as the stepping stone.
        val square = SphereWaypoints.generate(40f, 55f)
        assertTrue(
            square.any { Math.round(it.pitchDeg) in 60..65 },
            "cap row dropped for 40/55: ${square.map { Math.round(it.pitchDeg) }.distinct()}",
        )
    }

    @Test fun narrowerLensGetsMoreWaypoints() {
        val wide = SphereWaypoints.generate(85f, 95f).size
        val main = SphereWaypoints.generate(50f, 66f).size
        val tele = SphereWaypoints.generate(26f, 36f).size
        assertTrue(wide < main && main < tele, "counts wide=$wide main=$main tele=$tele")
    }

    @Test fun fovFromEq35MatchesFullFrameGeometry() {
        val (h, v) = SphereWaypoints.fovFromEq35(27f)
        // Portrait frame: width spans 24mm, height spans 36mm of the sensor.
        assertEquals(47.9f, h, 0.6f)
        assertEquals(67.4f, v, 0.6f)
    }

    @Test fun focalOverWidthMatchesFov() {
        // 60 deg horizontal FOV -> f/w = 0.5 / tan(30 deg).
        assertEquals(0.866f, SphereWaypoints.focalOverWidth(60f), 0.01f)
        // Narrower FOV -> longer focal per width.
        assertTrue(SphereWaypoints.focalOverWidth(30f) > SphereWaypoints.focalOverWidth(60f))
    }
}

/** Pure-JVM tests for [SphereOrientation] relative-rotation decomposition. */
class SphereOrientationTest {

    private fun ry(deg: Float): FloatArray {
        val r = Math.toRadians(deg.toDouble())
        val c = cos(r).toFloat()
        val s = kotlin.math.sin(r).toFloat()
        return floatArrayOf(c, 0f, s, 0f, 1f, 0f, -s, 0f, c)
    }

    private fun rx(deg: Float): FloatArray {
        val r = Math.toRadians(deg.toDouble())
        val c = cos(r).toFloat()
        val s = kotlin.math.sin(r).toFloat()
        return floatArrayOf(1f, 0f, 0f, 0f, c, -s, 0f, s, c)
    }

    private val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    @Test fun pureYawAndPitchExtractExactly() {
        val (yaw, pitch) = SphereOrientation.yawPitchDegrees(ry(30f))
        assertEquals(30f, yaw, 0.01f)
        assertEquals(0f, pitch, 0.01f)
        val (yaw2, pitch2) = SphereOrientation.yawPitchDegrees(rx(20f))
        assertEquals(0f, yaw2, 0.01f)
        assertEquals(20f, pitch2, 0.01f)
        val (yaw3, pitch3) = SphereOrientation.yawPitchDegrees(rx(-45f))
        assertEquals(-45f, pitch3, 0.01f)
        assertEquals(0f, yaw3, 0.01f)
    }

    @Test fun relativeRotationRemovesTheReference() {
        // Sweep started already yawed 10 deg; current 40 deg -> relative 30.
        val rel = SphereOrientation.relativeRotation(ry(10f), ry(40f))
        val (yaw, _) = SphereOrientation.yawPitchDegrees(rel)
        assertEquals(30f, yaw, 0.01f)
        // Identity reference passes the current orientation through.
        val rel2 = SphereOrientation.relativeRotation(identity, rx(15f))
        val (_, pitch2) = SphereOrientation.yawPitchDegrees(rel2)
        assertEquals(15f, pitch2, 0.01f)
    }

    @Test fun angleOffsetWrapsAcrossTheSeam() {
        // Waypoint yaws are [0, 360); the fused heading is [-180, 180).
        // The next equator waypoint after the start, behind the user at
        // -30 degrees, is the 330 degree waypoint: raw difference is 330.
        assertEquals(-30f, SphereOrientation.angleOffsetDegrees(330f, 0f), 0.01f)
        assertEquals(30f, SphereOrientation.angleOffsetDegrees(0f, 330f), 0.01f)
        // Just past the 180 degree seam the heading reads -179 while the
        // remaining waypoints are still 210/240/...: they must stay a few
        // degrees ahead, not 380+ degrees away (issue #980: every guide
        // dot vanished after the seventh equator waypoint).
        assertEquals(29f, SphereOrientation.angleOffsetDegrees(210f, -179f), 0.01f)
        assertEquals(-10f, SphereOrientation.angleOffsetDegrees(180f, -170f), 0.01f)
        assertEquals(20f, SphereOrientation.angleOffsetDegrees(240f, -140f), 0.01f)
        // In-range offsets are untouched.
        assertEquals(15f, SphereOrientation.angleOffsetDegrees(45f, 30f), 0.01f)
        assertEquals(-15f, SphereOrientation.angleOffsetDegrees(30f, 45f), 0.01f)
        assertEquals(180f, kotlin.math.abs(SphereOrientation.angleOffsetDegrees(180f, 0f)), 0.01f)
    }

    @Test fun everyWaypointIsReachableAcrossTheSeam() {
        // For headings swept through the full circle in fused [-180, 180)
        // form, some waypoint of the default equator ring is always within
        // the overlay's drawn window (halfFOV 30 * 1.2 = 36 degrees).
        val equator =
            SphereWaypoints.generate(
                SphereWaypoints.DEFAULT_H_FOV_DEG,
                SphereWaypoints.DEFAULT_V_FOV_DEG,
            )
                .filter { it.pitchDeg == 0f }
                .map { it.yawDeg }
        var heading = -180f
        while (heading < 180f) {
            assertTrue(
                equator.any {
                    kotlin.math.abs(SphereOrientation.angleOffsetDegrees(it, heading)) <= 36f
                },
                "no equator waypoint within 36 degrees of heading $heading",
            )
            heading += 5f
        }
    }

    @Test fun relativeRotationIsIdentityForSameOrientation() {
        val rel = SphereOrientation.relativeRotation(ry(25f), ry(25f))
        for (i in 0..2) {
            for (j in 0..2) {
                assertEquals(if (i == j) 1f else 0f, rel[i * 3 + j], 0.001f)
            }
        }
    }
}
