package com.vayunmathur.health.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchPassiveSummaryTest {
    @Test fun aggregateEmpty() {
        val s = WatchPassiveSummary.aggregate(emptyList(), stepsDaily = 42, generatedAtMillis = 1_000)
        assertEquals(0, s.heartRateSamples); assertEquals(42L, s.stepsDaily)
        assertEquals(0.0, s.heartRateAvgBpm, 0.0)
    }
    @Test fun aggregateComputesStatsAndLatestByTime() {
        val s = WatchPassiveSummary.aggregate(
            listOf(WatchHeartRateSample(300, 90.0), WatchHeartRateSample(100, 60.0), WatchHeartRateSample(200, 120.0)),
            stepsDaily = 5000, generatedAtMillis = 999)
        assertEquals(3, s.heartRateSamples); assertEquals(90.0, s.heartRateAvgBpm, 0.001)
        assertEquals(60.0, s.heartRateMinBpm, 0.0); assertEquals(120.0, s.heartRateMaxBpm, 0.0)
        assertEquals(90.0, s.latestHeartRateBpm, 0.0); assertEquals(999L, s.generatedAtMillis)
    }
    @Test fun jsonRoundTrip() {
        val s = WatchPassiveSummary.aggregate(listOf(WatchHeartRateSample(1, 72.0)), 10, 5)
        val back = WatchPassiveSummary.json.decodeFromString(WatchPassiveSummary.serializer(), s.encode())
        assertEquals(s, back); assertTrue(s.encode().contains("heartRateSamples"))
    }
}
