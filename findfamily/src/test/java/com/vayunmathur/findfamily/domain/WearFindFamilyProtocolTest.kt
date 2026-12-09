package com.vayunmathur.findfamily.domain

import com.vayunmathur.library.wearlink.findfamily.WearAlert
import com.vayunmathur.library.wearlink.findfamily.WearAlertKind
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyOp
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.WearMotion
import com.vayunmathur.library.wearlink.findfamily.WearOpKind
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.wearlink.findfamily.WearRegion
import com.vayunmathur.library.wearlink.findfamily.buildWearSnapshot
import com.vayunmathur.library.wearlink.findfamily.wearBearingDegrees
import com.vayunmathur.library.wearlink.findfamily.wearCompass
import com.vayunmathur.library.wearlink.findfamily.wearDistanceMeters
import com.vayunmathur.library.wearlink.findfamily.wearIsStale
import com.vayunmathur.library.wearlink.findfamily.wearMotionFor
import com.vayunmathur.library.wearlink.findfamily.wearRegionFor
import com.vayunmathur.library.wearlink.findfamily.wearRelativeOffsetMeters
import com.vayunmathur.library.wearlink.findfamily.wearSnapshotIsStale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class WearFindFamilyProtocolTest {

    private fun person(
        id: Long,
        updatedAt: Long,
        name: String = "Person $id",
        place: String = "Home",
    ) = WearPerson(
        id = id,
        name = name,
        placeLabel = place,
        latE7 = 377_749_000,
        lonE7 = -1_224_194_000,
        updatedAtMillis = updatedAt,
    )

    @Test
    fun goldenSnapshotJson() {
        val snapshot = WearFindFamilySnapshot(
            generatedAtMillis = 1_000L,
            people = listOf(person(7L, 900L, name = "Ada")),
            region = WearRegion(377_749_000, -1_224_194_000, 200, true),
            totalPeople = 1,
        )
        assertEquals(
            """{"generatedAtMillis":1000,"people":[{"id":7,"name":"Ada","placeLabel":"Home",""" +
                """"latE7":377749000,"lonE7":-1224194000,"updatedAtMillis":900}],""" +
                """"region":{"centerLatE7":377749000,"centerLonE7":-1224194000,""" +
                """"hasCenter":true},"totalPeople":1}""",
            WearFindFamilyProtocol.json.encodeToString(snapshot),
        )
    }

    @Test
    fun goldenStopSharingOpJson() {
        val op = WearFindFamilyOp(WearOpKind.STOP_SHARING_NOW, 123L)
        assertEquals(
            """{"kind":"STOP_SHARING_NOW","requestedAtMillis":123}""",
            WearFindFamilyProtocol.json.encodeToString(op),
        )
        val refresh = WearFindFamilyOp(WearOpKind.REQUEST_REFRESH, 456L)
        assertEquals(
            """{"kind":"REQUEST_REFRESH","requestedAtMillis":456}""",
            WearFindFamilyProtocol.json.encodeToString(refresh),
        )
    }

    @Test
    fun snapshotRoundTrips() {
        val snapshot = WearFindFamilySnapshot(
            generatedAtMillis = 9L,
            people = listOf(person(1L, 10L), person(2L, 20L)),
            alerts = listOf(WearAlert(WearAlertKind.NOSHOW, 2L, "School", 30L, fired = true)),
            sharingEnabled = false,
            region = WearRegion(377_749_000, -1_224_194_000, 500, true),
            truncated = true,
            droppedCount = 3,
            totalPeople = 5,
        )
        assertEquals(
            snapshot,
            WearFindFamilyProtocol.json.decodeFromString<WearFindFamilySnapshot>(
                WearFindFamilyProtocol.json.encodeToString(snapshot),
            ),
        )
    }

    @Test
    fun allPeopleCompletenessNoSilentDrop() {
        val candidates = (1L..200L).map { person(it, it * 1_000L) }
        val snapshot = buildWearSnapshot(candidates, generatedAtMillis = 999_000L)
        assertEquals(200, snapshot.people.size)
        assertEquals(200, snapshot.totalPeople)
        assertFalse(snapshot.truncated)
        assertEquals(0, snapshot.droppedCount)
        // Most recently updated first.
        assertEquals(200L, snapshot.people.first().id)
        assertEquals(1L, snapshot.people.last().id)
    }

    @Test
    fun hardCapDropsOldestAndSaysSo() {
        val candidates = (1L..2_000L).map {
            person(it, it, name = "N".repeat(100), place = "P".repeat(120))
        }
        val snapshot = buildWearSnapshot(candidates, generatedAtMillis = 0L)
        assertTrue(snapshot.truncated)
        assertTrue(snapshot.droppedCount > 0)
        assertEquals(2_000, snapshot.totalPeople)
        assertEquals(snapshot.totalPeople - snapshot.droppedCount, snapshot.people.size)
        // Most recent survives; oldest are the ones dropped.
        assertEquals(2_000L, snapshot.people.first().id)
        val bytes = WearFindFamilyProtocol.json.encodeToString(snapshot).encodeToByteArray().size
        assertTrue(bytes <= WearFindFamilyProtocol.MAX_JSON_BYTES, "snapshot $bytes over cap")
    }

    @Test
    fun hardCapDropsAlertsForDroppedPeople() {
        val candidates = (1L..2_000L).map {
            person(it, it, name = "N".repeat(100), place = "P".repeat(120))
        }
        // The phone attaches one AT_PLACE alert per located person; the
        // oldest person also has a fired no-show. The byte cap drops the
        // oldest people, so their alerts must go with them: the watch
        // must never render an alert it cannot attribute to a person.
        val alerts = candidates.map {
            WearAlert(WearAlertKind.AT_PLACE, it.id, it.placeLabel, it.placeSinceMillis)
        } + WearAlert(WearAlertKind.NOSHOW, 1L, "School", 42L, fired = true)
        val snapshot = buildWearSnapshot(candidates, alerts = alerts, generatedAtMillis = 0L)
        assertTrue(snapshot.truncated)
        val keptIds = snapshot.people.map { it.id }.toSet()
        assertTrue(snapshot.alerts.isNotEmpty())
        assertTrue(snapshot.alerts.all { it.personId in keptIds })
        assertTrue(snapshot.alerts.none { it.kind == WearAlertKind.NOSHOW })
        val bytes = WearFindFamilyProtocol.json.encodeToString(snapshot).encodeToByteArray().size
        assertTrue(bytes <= WearFindFamilyProtocol.MAX_JSON_BYTES, "snapshot $bytes over cap")
    }

    @Test
    fun alertsForUnknownPeopleAreDropped() {
        val snapshot = buildWearSnapshot(
            listOf(person(1L, 10L), person(2L, 20L)),
            alerts = listOf(
                WearAlert(WearAlertKind.AT_PLACE, 1L, "Home", 5L),
                WearAlert(WearAlertKind.NOSHOW, 999L, "School", 6L, fired = true),
            ),
            generatedAtMillis = 0L,
        )
        assertFalse(snapshot.truncated)
        assertEquals(listOf(1L), snapshot.alerts.map { it.personId })
    }

    @Test
    fun summarisingCapsFieldsBeforeDropping() {
        val snapshot = buildWearSnapshot(
            listOf(person(1L, 1L, name = "N".repeat(100), place = "P".repeat(120))),
            generatedAtMillis = 0L,
        )
        assertEquals(WearFindFamilyProtocol.MAX_NAME_CHARS, snapshot.people.single().name.length)
        assertEquals(WearFindFamilyProtocol.MAX_PLACE_CHARS, snapshot.people.single().placeLabel.length)
        assertFalse(snapshot.truncated)
    }

    @Test
    fun stalenessLabelling() {
        val fresh = person(1L, 1_000_000L)
        val now = 1_000_000L + WearFindFamilyProtocol.STALE_AFTER_MS
        assertFalse(wearIsStale(fresh, now))
        assertTrue(wearIsStale(fresh, now + 1L))
        assertTrue(wearIsStale(person(2L, 0L), now))
        assertTrue(wearSnapshotIsStale(WearFindFamilySnapshot(generatedAtMillis = 0L), now))
        assertFalse(wearSnapshotIsStale(WearFindFamilySnapshot(generatedAtMillis = now), now))
    }

    @Test
    fun relativeViewMath() {
        // 0.01 degrees north of equator is about 1.11 km.
        val north = wearDistanceMeters(0, 0, 100_000, 0)
        assertTrue(north in 1_100.0..1_125.0, "north distance $north")
        assertEquals(90, wearBearingDegrees(0, 0, 0, 100_000))
        assertEquals(0, wearBearingDegrees(0, 0, 100_000, 0))
        assertEquals("E", wearCompass(90))
        assertEquals("N", wearCompass(0))
        assertEquals("NE", wearCompass(45))
        val (east, northM) = wearRelativeOffsetMeters(0, 0, 0, 100_000)
        assertTrue(east in 1_100.0..1_125.0 && northM == 0.0, "offset $east/$northM")
    }

    @Test
    fun motionFromSpeed() {
        assertEquals(WearMotion.MOVING, wearMotionFor(2.0f, true))
        assertEquals(WearMotion.STATIONARY, wearMotionFor(0.0f, true))
        assertEquals(WearMotion.UNKNOWN, wearMotionFor(null, true))
        assertEquals(WearMotion.UNKNOWN, wearMotionFor(5.0f, false))
    }

    @Test
    fun regionCentresOnSelfAndCoversEveryone() {
        val self = person(1L, 100L).copy(isSelf = true)
        val far = person(2L, 90L).copy(latE7 = 387_749_000) // ~111 km north
        val region = wearRegionFor(listOf(far, self))
        assertEquals(self.latE7, region.centerLatE7)
        assertTrue(region.hasCenter)
        assertEquals(100_000, region.radiusM)
        assertEquals(WearRegion(), wearRegionFor(listOf(person(3L, 1L).copy(latE7 = null, lonE7 = null))))
    }

    @Test
    fun staleLabelWording() {
        val fresh = person(1L, 1_000_000L)
        val now = 1_000_000L + WearFindFamilyProtocol.STALE_AFTER_MS
        assertEquals("Stale · 31m ago", wearStaleLabel(fresh, now + 60_000L))
    }

    @Test
    fun relativeProjection() {
        val projection = WearRelativeProjection(200f, 200f, 100)
        assertEquals(100f to 100f, projection.project(0.0, 0.0))
        assertEquals(200f to 100f, projection.project(100.0, 0.0))
        assertEquals(100f to 0f, projection.project(0.0, 100.0))
        assertTrue(projection.inside(60.0, 60.0))
        assertFalse(projection.inside(90.0, 90.0))

        // Inset projection keeps rim markers (plus stroke) inside the viewport bounds.
        val inset = WearRelativeProjection(200f, 200f, 100, insetPx = 15f)
        assertEquals(185f to 100f, inset.project(100.0, 0.0))
        assertEquals(100f to 15f, inset.project(0.0, 100.0))
        assertEquals(15f to 100f, inset.project(-100.0, 0.0))
        assertEquals(100f to 185f, inset.project(0.0, -100.0))
    }

    @Test
    fun watchPersonTextDeduplicatesNoLocationAndStaleAge() {
        val now = 1_700_000_000_000L
        val self = person(1L, now - 60_000L).copy(isSelf = true)

        val unlocated = WearPerson(id = 2L, name = "Bob", placeLabel = "", latE7 = null, lonE7 = null, updatedAtMillis = 0L)
        val summaryNoLoc = wearPersonSecondarySummary(self, unlocated, now)
        assertEquals(1, Regex("No location yet").findAll(summaryNoLoc).count(), summaryNoLoc)
        val linesNoLoc = wearPersonDetailLines(unlocated, self, now)
        assertEquals(1, linesNoLoc.count { it == "No location yet" }, linesNoLoc.toString())

        val stale = person(3L, now - 2 * 3_600_000L, name = "Cara", place = "Home")
        val summaryStale = wearPersonSecondarySummary(self, stale, now)
        assertEquals(1, Regex("2h ago").findAll(summaryStale).count(), summaryStale)
        assertTrue(summaryStale.contains("Stale · 2h ago"), summaryStale)
        val linesStale = wearPersonDetailLines(stale, self, now)
        assertEquals(1, linesStale.count { it.contains("2h ago") }, linesStale.toString())
        assertTrue(linesStale.contains("Stale · 2h ago"), linesStale.toString())
    }

    @Test
    fun antimeridianE7MathDoesNotOverflow() {
        val dist = wearDistanceMeters(0, 1_790_000_000, 0, -1_790_000_000)
        assertTrue(dist in 221_000.0..224_000.0, "dist=$dist")
        assertEquals(90, wearBearingDegrees(0, 1_790_000_000, 0, -1_790_000_000))
        val (east, north) = wearRelativeOffsetMeters(0, 1_790_000_000, 0, -1_790_000_000)
        assertTrue(east in 221_000.0..224_000.0 && north == 0.0, "offset=$east/$north")
    }

    @Test
    fun distanceSummaryAndAge() {
        val self = person(1L, 100L).copy(isSelf = true)
        val other = person(2L, 100L).copy(latE7 = 378_749_000) // ~11 km north
        assertTrue(wearDistanceSummary(self, other).endsWith(" N"))
        assertEquals("", wearDistanceSummary(null, other))
        assertEquals("just now", wearAgeLabel(1_000L, 30_000L))
        assertEquals("5m ago", wearAgeLabel(0L + 1_000L, 1_000L + 5 * 60_000L))
        assertEquals("2h ago", wearAgeLabel(1_000L, 1_000L + 2 * 3_600_000L))
        assertEquals("500 m", wearFormatDistance(500.0))
        assertEquals("1.5 km", wearFormatDistance(1_500.0))
    }

}
