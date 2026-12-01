package com.vayunmathur.findfamily.data

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Regression tests for [LocationValueDao.getLatest] when two stored reports
 * for one person tie on the stored `reportedAt`.
 *
 * Room persists instants as epoch seconds, so a live heartbeat sent at
 * x.4 s and a shutdown (or battery-low) parting report sent at x.6 s — the
 * parting report deliberately republishes an older measured fix under a
 * fresh send stamp — land in the same stored second. An equal-stamp
 * hash-win arriving in a later ingest batch (see `IngestSequencing`) stores
 * a second row the same way. The latest-per-user query must still return
 * exactly one row per person: the one stored last, which is the one the
 * ingest ordering accepted last. Returning both rows lets every consumer's
 * `associateBy { userid }` pick one in unspecified query order, so the
 * parting report can silently lose to the live fix it superseded and the
 * person keeps showing as live at a stale position.
 */
@RunWith(AndroidJUnit4::class)
class GetLatestTiebreakTest {

    private lateinit var db: FFDatabase

    @BeforeTest
    fun open() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            FFDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @AfterTest
    fun close() {
        db.close()
    }

    private fun fix(
        userid: Long,
        sentAtMs: Long,
        measuredAtMs: Long,
        lat: Double,
        source: LocationSource = LocationSource.LIVE,
    ) = LocationValue(
        userid = userid,
        coord = Coord(lat, 2.0),
        speed = 0f,
        acc = 5f,
        timestamp = Instant.fromEpochMilliseconds(measuredAtMs),
        battery = 50f,
        reportedAt = Instant.fromEpochMilliseconds(sentAtMs),
        source = source,
    )

    @Test
    fun sameSecondPartingReportSupersedesLiveFix() = runTest {
        val dao = db.locationValueDao()
        // Live heartbeat measured and sent in second 2000 (at .4 s), then a
        // shutdown parting report sent later in the same stored second
        // (at .6 s) carrying a fix measured back in second 1000. Both rows
        // persist reportedAt = 2000 s, so they tie on MAX(reportedAt).
        dao.upsert(fix(userid = 7L, sentAtMs = 2_000_400L, measuredAtMs = 2_000_400L, lat = 10.0))
        dao.upsert(
            fix(
                userid = 7L,
                sentAtMs = 2_000_600L,
                measuredAtMs = 1_000_000L,
                lat = 20.0,
                source = LocationSource.SHUTDOWN,
            ),
        )
        val latest = dao.getLatest().first()
        assertEquals(1, latest.size)
        assertEquals(LocationSource.SHUTDOWN, latest[0].source)
        assertEquals(20.0, latest[0].coord.lat)
    }

    @Test
    fun sameSecondTieIsBrokenPerUser() = runTest {
        val dao = db.locationValueDao()
        dao.upsert(fix(userid = 7L, sentAtMs = 2_000_400L, measuredAtMs = 2_000_400L, lat = 10.0))
        dao.upsert(fix(userid = 7L, sentAtMs = 2_000_600L, measuredAtMs = 2_000_600L, lat = 20.0))
        dao.upsert(fix(userid = 9L, sentAtMs = 1_500_000L, measuredAtMs = 1_500_000L, lat = 30.0))
        val latest = dao.getLatest().first().associateBy { it.userid }
        assertEquals(2, latest.size)
        assertEquals(20.0, latest[7L]?.coord?.lat)
        assertEquals(30.0, latest[9L]?.coord?.lat)
    }
}
