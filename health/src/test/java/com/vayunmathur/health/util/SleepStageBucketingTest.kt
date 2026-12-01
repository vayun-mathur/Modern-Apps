package com.vayunmathur.health.util

import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import com.vayunmathur.health.sync.toRecord
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression: Health Connect has eight sleep stage kinds, but the Room
 * conversion bucketed only six of them. `STAGE_TYPE_AWAKE_IN_BED` and the
 * generic `STAGE_TYPE_SLEEPING` fell out of every SleepData total, so the
 * stage breakdown summed to less than the session (all zero for a tracker
 * that reports only generic sleeping stages) and awake-in-bed time was
 * silently lost rather than shown as awake.
 */
class SleepStageBucketingTest {

    private val start: Instant = Instant.parse("2026-03-04T23:00:00Z")
    private val zone: ZoneOffset = ZoneOffset.UTC

    private fun stage(kind: Int, fromSec: Long, toSec: Long) =
        SleepSessionRecord.Stage(
            startTime = start.plusSeconds(fromSec),
            endTime = start.plusSeconds(toSec),
            stage = kind,
        )

    private fun sleepWith(stages: List<SleepSessionRecord.Stage>) =
        SleepSessionRecord(
            metadata = Metadata.manualEntry("sleep-buckets"),
            startTime = start,
            startZoneOffset = zone,
            endTime = start.plusSeconds(7_200),
            endZoneOffset = zone,
            stages = stages,
        ).toRecord().single()

    @Test
    fun `awake in bed counts as awake, not nothing`() {
        val data = sleepWith(
            listOf(
                stage(SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, 0, 600),
                stage(SleepSessionRecord.STAGE_TYPE_LIGHT, 600, 2_400),
            )
        ).sleepData!!
        assertEquals(600_000L, data.awakeDurationMillis)
        assertEquals(1_800_000L, data.lightDurationMillis)
    }

    @Test
    fun `generic sleeping counts as core sleep, so the buckets cover the session`() {
        val data = sleepWith(
            listOf(
                stage(SleepSessionRecord.STAGE_TYPE_SLEEPING, 0, 3_600),
                stage(SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, 3_600, 3_900),
                stage(SleepSessionRecord.STAGE_TYPE_DEEP, 3_900, 4_500),
                stage(SleepSessionRecord.STAGE_TYPE_UNKNOWN, 4_500, 4_800),
            )
        ).sleepData!!
        assertEquals(3_600_000L, data.lightDurationMillis)
        assertEquals(300_000L, data.awakeDurationMillis)
        // Every stage kind lands in exactly one bucket: nothing is dropped.
        val bucketed = data.awakeDurationMillis + data.remDurationMillis +
            data.lightDurationMillis + data.deepDurationMillis + data.unknownDurationMillis
        assertEquals(4_800_000L, bucketed)
    }
}
