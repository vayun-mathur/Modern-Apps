package com.vayunmathur.games.kart.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.KartDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for `:games:kart` lobby states, cup/progress persistence,
 * countdown abort, mid-race exit, seat retention, restart flow, and double-tap safety.
 *
 * Kart's garage intentionally exposes a single advancing cup pointer (`Mushroom Cup` →
 * `Flower Cup` → `Star Cup`), open Wi-Fi LAN lobby notice, seated drivers, and the
 * `Start Race` action (there is no separate car/track/difficulty picker or pause menu).
 * These tests exercise every real navigation path and persisted state deterministically
 * offline via `KartDataStore` fixtures and UiAutomator.
 */
@RunWith(AndroidJUnit4::class)
class KartLobbyAndNavigationE2eTest {
    @Test
    fun lobby_initialGarageChrome_showsCupTracksOpenLanAndStartRace() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        val dataStore = KartDataStore(targetContext)
        val originalCup = runBlocking { dataStore.currentCup.first() }

        try {
            runBlocking { dataStore.saveCup(CUP_MUSHROOM) }
            KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)

            KartE2eHarness.waitText(device, KartE2eHarness.CUP_NAMES[CUP_MUSHROOM])
            KartE2eHarness.waitText(device, KartE2eHarness.TRACKS_LABEL)
            KartE2eHarness.waitText(device, KartE2eHarness.OPEN_LAN_LABEL)
            val startButton = KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL)
            assertTrue("Start Race button should be enabled in lobby", startButton.isEnabled)
            assertNull(
                "race HUD must not be visible in lobby",
                device.findObject(By.text(KartE2eHarness.RACE_LAP_FIRST)),
            )
            assertNull(
                "results heading must not be visible in lobby",
                device.findObject(By.text(KartE2eHarness.RESULTS_TITLE)),
            )
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking { dataStore.saveCup(originalCup) }
        }
    }

    @Test
    fun lobby_allCupFixtures_renderEveryCupAndWrapAround() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        val dataStore = KartDataStore(targetContext)
        val originalCup = runBlocking { dataStore.currentCup.first() }

        val cases =
            listOf(
                CUP_MUSHROOM to KartE2eHarness.CUP_NAMES[CUP_MUSHROOM],
                CUP_FLOWER to KartE2eHarness.CUP_NAMES[CUP_FLOWER],
                CUP_STAR to KartE2eHarness.CUP_NAMES[CUP_STAR],
                CUP_WRAP_AROUND to KartE2eHarness.CUP_NAMES[CUP_MUSHROOM],
            )
        try {
            for ((cupIndex, expectedCupName) in cases) {
                runBlocking { dataStore.saveCup(cupIndex) }
                KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)

                KartE2eHarness.waitText(device, expectedCupName)
                KartE2eHarness.waitText(device, KartE2eHarness.TRACKS_LABEL)
                KartE2eHarness.waitText(device, KartE2eHarness.OPEN_LAN_LABEL)
                KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL)
                assertEquals(packageName, device.currentPackageName)
            }
        } finally {
            runBlocking { dataStore.saveCup(originalCup) }
        }
    }

    @Test
    fun lobby_raceWinsPersistence_showsHiddenZeroThenSingularAndPluralWins() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        val dataStore = KartDataStore(targetContext)
        val initialWins = runBlocking { dataStore.racesWon.first() }

        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)
        if (initialWins == 0) {
            assertNull(
                "race win counter must stay hidden when racesWon is 0",
                device.findObject(By.textContains(RACE_WIN_SUBSTRING)),
            )
        } else {
            val expected = targetContext.resources.getQuantityString(R.plurals.races_won, initialWins, initialWins)
            KartE2eHarness.waitText(device, expected)
        }

        // First recorded win: singular "1 race win" on a clean install, or N+1 on a reused device.
        runBlocking { dataStore.recordRaceResult(won = true, bestLapMs = FIXED_LAP_MS_FIRST) }
        val winsAfterFirst = initialWins + 1
        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)
        val expectedFirst =
            targetContext.resources.getQuantityString(R.plurals.races_won, winsAfterFirst, winsAfterFirst)
        KartE2eHarness.waitText(device, expectedFirst)

        // Second recorded win: guarantees plural wording ("2 race wins" or higher) renders after relaunch.
        runBlocking { dataStore.recordRaceResult(won = true, bestLapMs = FIXED_LAP_MS_SECOND) }
        val winsAfterSecond = initialWins + 2
        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)
        val expectedSecond =
            targetContext.resources.getQuantityString(R.plurals.races_won, winsAfterSecond, winsAfterSecond)
        KartE2eHarness.waitText(device, expectedSecond)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun countdown_backAbortsCountdown_returnsAndStaysInLobby() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)

        KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL).click()
        val enteredRaceRoute =
            KartE2eHarness.waitUntil(KartE2eHarness.CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(KartE2eHarness.COUNTDOWN_HINT)) != null ||
                    device.findObject(By.descContains(KartE2eHarness.COUNTDOWN_HINT_SHORT)) != null ||
                    device.findObject(By.text(KartE2eHarness.RACE_LAP_FIRST)) != null
            }
        assertTrue("tapping Start Race never entered countdown or race route", enteredRaceRoute)

        // System Back pops Route.Race back to Route.Lobby and cancels the countdown coroutine.
        device.pressBack()
        KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL)
        assertTrue(
            "countdown hint lingered after backing out to lobby",
            device.wait(Until.gone(By.text(KartE2eHarness.COUNTDOWN_HINT)), KartE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "race HUD must not be visible after backing out of countdown",
            device.findObject(By.text(KartE2eHarness.RACE_LAP_FIRST)),
        )

        // Wait past the full 3-second countdown window to prove countdownJob was actually cancelled.
        SystemClock.sleep(KartE2eHarness.COUNTDOWN_ELAPSE_GUARD_MS)
        assertNotNull(
            "lobby disappeared after aborted countdown window elapsed",
            device.findObject(By.text(KartE2eHarness.START_RACE_LABEL)),
        )
        assertNull(
            "aborted countdown unexpectedly launched into racing HUD",
            device.findObject(By.text(KartE2eHarness.LAP_HEADER_PATTERN)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun race_exitMidRaceViaBack_preservesSeatAndAllowsCleanRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)

        KartE2eHarness.startRaceToRacingHud(device)
        KartE2eHarness.assertStandingsGridPresent(device)

        // Exit mid-race via Back: returns to Lobby and stops the race tick loop.
        device.pressBack()
        KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL)
        assertTrue(
            "race HUD lingered after exiting mid-race",
            device.wait(Until.gone(By.text(KartE2eHarness.LAP_HEADER_PATTERN)), KartE2eHarness.CONTENT_TIMEOUT_MS),
        )

        // Local seat survives backToLobby() and is surfaced in the lobby seat summary.
        assertNotNull(
            "seated driver count missing in lobby after returning from race",
            device.wait(
                Until.findObject(By.text(KartE2eHarness.LOBBY_SEATS_PATTERN)),
                KartE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "local driver name missing in lobby after returning from race",
            device.wait(
                Until.findObject(By.text(KartE2eHarness.LOBBY_DRIVERS_YOU_PATTERN)),
                KartE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )

        SystemClock.sleep(KartE2eHarness.LOBBY_STABILITY_WAIT_MS)
        assertNotNull(
            "lobby did not stay stable after exiting mid-race",
            device.findObject(By.text(KartE2eHarness.START_RACE_LABEL)),
        )

        // Restart race cleanly from the same lobby session.
        KartE2eHarness.startRaceToRacingHud(device)
        KartE2eHarness.assertStandingsGridPresent(device)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun lobby_rapidDoubleTapStartRace_startsSingleCleanRace() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)

        val start = KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL)
        start.click()
        // Immediate second tap (ignored if the button already left or guarded by synchronous Countdown flip).
        device.findObject(By.text(KartE2eHarness.START_RACE_LABEL))?.click()

        assertNotNull(
            "race HUD never appeared after rapid double-tap on Start Race",
            device.wait(Until.findObject(By.text(KartE2eHarness.RACE_LAP_FIRST)), KartE2eHarness.CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Start Race stayed visible after double-tap launch",
            device.wait(Until.gone(By.text(KartE2eHarness.START_RACE_LABEL)), KartE2eHarness.CONTENT_TIMEOUT_MS),
        )
        KartE2eHarness.assertStandingsGridPresent(device)

        // Clean exit back to Lobby proves only one Route.Race entry was pushed onto the back stack.
        device.pressBack()
        KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL)
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val CUP_MUSHROOM = 0
        private const val CUP_FLOWER = 1
        private const val CUP_STAR = 2
        private const val CUP_WRAP_AROUND = 3
        private const val FIXED_LAP_MS_FIRST = 24_500L
        private const val FIXED_LAP_MS_SECOND = 23_900L
        private const val RACE_WIN_SUBSTRING = "race win"
    }
}
