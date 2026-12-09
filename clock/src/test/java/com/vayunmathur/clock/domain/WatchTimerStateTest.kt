package com.vayunmathur.clock.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class WatchTimerStateTest {

    @Test
    fun runningTimerMeasuresOnMonotonicBase() {
        val timer = WatchTimer(
            id = 1L, totalMillis = 300_000L, remainingMillis = 300_000L,
            startWallMillis = 1_000_000L, startElapsedMillis = 500_000L, running = true,
        )
        // Wall jumped an hour ahead; monotonic says 60s passed -> 240s remain.
        assertEquals(
            240_000L,
            watchTimerRemainingMillis(timer, wallNowMillis = 4_600_000L, elapsedNowMillis = 560_000L),
        )
    }

    @Test
    fun afterRebootTimerFallsBackToWallBase() {
        val timer = WatchTimer(
            id = 1L, totalMillis = 300_000L, remainingMillis = 300_000L,
            startWallMillis = 1_000_000L, startElapsedMillis = 500_000L, running = true,
        )
        // Monotonic reset by reboot (now < anchor): wall delta rules.
        assertEquals(
            180_000L,
            watchTimerRemainingMillis(timer, wallNowMillis = 1_120_000L, elapsedNowMillis = 5_000L),
        )
    }

    @Test
    fun pauseBanksRemainderAndExpiryClampsToZero() {
        val timer = WatchTimer(
            id = 1L, totalMillis = 300_000L, remainingMillis = 300_000L,
            startWallMillis = 1_000_000L, startElapsedMillis = 500_000L, running = true,
        )
        val paused = pauseWatchTimer(timer, wallNowMillis = 1_060_000L, elapsedNowMillis = 560_000L)
        assertEquals(240_000L, paused.remainingMillis)
        assertEquals(false, paused.running)
        assertEquals(
            0L,
            watchTimerRemainingMillis(timer, wallNowMillis = 9_000_000L, elapsedNowMillis = 9_000_000L),
        )
    }

    @Test
    fun stopwatchBanksAndResumes() {
        var stopwatch = startWatchStopwatch(WatchStopwatch(), 1_000_000L, 500_000L)
        stopwatch = pauseWatchStopwatch(stopwatch, 1_061_500L, 561_500L)
        assertEquals(61_500L, stopwatch.bankedMillis)
        stopwatch = startWatchStopwatch(stopwatch, 2_000_000L, 10_000L)
        assertEquals(
            71_500L,
            watchStopwatchElapsedMillis(stopwatch, wallNowMillis = 2_010_000L, elapsedNowMillis = 20_000L),
        )
    }

    @Test
    fun formatting() {
        assertEquals("05:00", formatWatchDuration(300_000L))
        assertEquals("1:05:09", formatWatchDuration(3_909_000L))
        assertEquals("01:01.9", formatWatchStopwatch(61_900L))
        assertEquals("7:05 AM", formatWearAlarmTime(7, 5))
        assertEquals("12:00 PM", formatWearAlarmTime(12, 0))
        assertEquals("00:05", formatWearAlarmTime(0, 5, is24Hour = true))
        assertEquals("07:05", formatWearAlarmTime(7, 5, is24Hour = true))
        assertEquals("23:59", formatWearAlarmTime(23, 59, is24Hour = true))
        assertEquals("Weekdays", formatWearAlarmDays(0b0111110))
        assertEquals("Once", formatWearAlarmDays(0))
    }

    @Test
    fun resumeOrRestartResetsFinishedAndExpiredTimersToFullDuration() {
        val finished = WatchTimer(
            id = 2L,
            totalMillis = 300_000L,
            remainingMillis = 0L,
            running = false,
            finished = true,
        )
        val restarted = resumeOrRestartWatchTimer(finished, wallNowMillis = 2_000_000L, elapsedNowMillis = 10_000L)
        assertEquals(300_000L, restarted.remainingMillis)
        assertEquals(true, restarted.running)
        assertEquals(false, restarted.finished)
        assertEquals(2_000_000L, restarted.startWallMillis)
        assertEquals(10_000L, restarted.startElapsedMillis)

        // Paused timer with remaining > 0 preserves its remainder on resume.
        val paused = WatchTimer(
            id = 3L,
            totalMillis = 300_000L,
            remainingMillis = 120_000L,
            running = false,
            finished = false,
        )
        val resumed = resumeOrRestartWatchTimer(paused, wallNowMillis = 2_000_000L, elapsedNowMillis = 10_000L)
        assertEquals(120_000L, resumed.remainingMillis)
        assertEquals(true, resumed.running)
    }

    @Test
    fun bootRebaseForcesWallClockDeltaEvenWhenPostBootElapsedExceedsPreBootAnchor() {
        // Timer started 10s after boot 1, reboot happened, BOOT_COMPLETED runs 50s after boot 2
        // (postBootElapsed 50_000 > startElapsed 10_000!) while 120s of wall time passed.
        val timer = WatchTimer(
            id = 10L,
            totalMillis = 300_000L,
            remainingMillis = 300_000L,
            startWallMillis = 1_000_000L,
            startElapsedMillis = 10_000L,
            running = true,
        )
        val rebased = rebaseWatchTimerAfterBoot(
            timer = timer,
            wallNowMillis = 1_120_000L,
            postBootElapsedMillis = 50_000L,
        )
        assertEquals(true, rebased.running)
        assertEquals(false, rebased.finished)
        assertEquals(180_000L, rebased.remainingMillis)
        assertEquals(1_120_000L, rebased.startWallMillis)
        assertEquals(50_000L, rebased.startElapsedMillis)

        // Timer that expired during power-off finishes at 0 ms even when postBootElapsed > startElapsed.
        val expired = rebaseWatchTimerAfterBoot(
            timer = timer,
            wallNowMillis = 1_500_000L,
            postBootElapsedMillis = 20_000L,
        )
        assertEquals(false, expired.running)
        assertEquals(true, expired.finished)
        assertEquals(0L, expired.remainingMillis)

        // Running stopwatch rebases identically using wall-clock delta.
        val stopwatch = WatchStopwatch(
            running = true,
            bankedMillis = 5_000L,
            startWallMillis = 1_000_000L,
            startElapsedMillis = 10_000L,
        )
        val rebasedStopwatch = rebaseWatchStopwatchAfterBoot(
            stopwatch = stopwatch,
            wallNowMillis = 1_120_000L,
            postBootElapsedMillis = 50_000L,
        )
        assertEquals(true, rebasedStopwatch.running)
        assertEquals(125_000L, rebasedStopwatch.bankedMillis)
        assertEquals(1_120_000L, rebasedStopwatch.startWallMillis)
        assertEquals(50_000L, rebasedStopwatch.startElapsedMillis)
    }

    @Test
    fun millisUntilNextMinuteAlignsToMinuteBoundary() {
        assertEquals(60_000L, millisUntilNextMinute(120_000L))
        assertEquals(15_000L, millisUntilNextMinute(165_000L))
        assertEquals(100L, millisUntilNextMinute(179_900L))
    }
}
