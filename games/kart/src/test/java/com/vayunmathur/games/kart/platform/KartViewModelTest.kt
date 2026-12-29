package com.vayunmathur.games.kart.platform

import android.app.Application
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.kart.domain.KartRules
import com.vayunmathur.games.kart.domain.TouchDriveState
import com.vayunmathur.games.kart.util.KartNative
import com.vayunmathur.sdk.controller.ControllerButton
import com.vayunmathur.sdk.controller.ControllerInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class KartViewModelTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun pump(ms: Long) {
        if (ms > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
        } else {
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun await(
        desc: String,
        timeoutMs: Long = 15_000,
        cond: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            pump(0)
            if (cond()) return
            Thread.sleep(10)
        }
        pump(0)
        assertTrue(cond(), "timed out waiting for: $desc")
    }

    @Test
    fun garageLoadsThenRaceRunsToResultsAndBack() {
        val vm = KartViewModel(app)
        await("cup loads") { vm.uiState.value.cup != null }
        assertEquals(
            "Mushroom Cup",
            vm.uiState.value.cup
                ?.name,
        )
        assertEquals(0, vm.uiState.value.progress.currentCup)
        assertTrue(vm.racePhase.value is RacePhase.Lobby)

        // Inputs outside a race are dropped quietly; gamepad seats still register.
        vm.onLocalStick("nobody", 1f, -1f)
        vm.onGamepadInput(ControllerInput(playerId = "pad-1", seq = 1, buttons = ControllerButton.A.bit))
        vm.onGamepadSeat("pad-x", "", true)
        vm.onGamepadSeat("pad-x", "Pad", false)

        vm.startRace()
        await("countdown starts") { vm.racePhase.value is RacePhase.Countdown }
        // Starting again mid-countdown is a no-op.
        vm.startRace()
        assertTrue(vm.racePhase.value is RacePhase.Countdown)
        assertNotNull(vm.localPlayerId)

        pump(4_000)
        await("race starts") { vm.racePhase.value is RacePhase.Racing || vm.racePhase.value is RacePhase.Results }

        // Feed the local seat through the public stick path while racing (if still racing).
        if (vm.racePhase.value is RacePhase.Racing) {
            vm.onLocalStick(requireNotNull(vm.localPlayerId), 0f, -1f)
            vm.onGamepadInput(
                ControllerInput(
                    playerId = requireNotNull(vm.localPlayerId),
                    seq = 2,
                    buttons = ControllerButton.A.bit,
                    axes = listOf(0f, -1f, 0f, 0f, 0f, 0f),
                ),
            )
        }

        if (KartNative.isAvailable) {
            // The native engine owns the sim; the tick loop must at least publish a Racing
            // phase parsed from its standings JSON.
            pump(500)
            assertTrue(
                vm.racePhase.value is RacePhase.Racing || vm.racePhase.value is RacePhase.Results,
                "phase=${vm.racePhase.value}",
            )
        } else {
            // Placeholder: in Grand Prix mode finishing race 1 of 4 lands on Results with Next Race,
            // and racing through all 4 races completes the cup and banks the next cup!
            pump(240_000)
            await("results", 20_000) { vm.racePhase.value is RacePhase.Results }
            val results = vm.racePhase.value as RacePhase.Results
            assertTrue(results.winner in results.order)
            assertTrue(results.order.isNotEmpty())
            assertTrue(results.canAdvanceSeries)
            vm.backToLobby()
            assertTrue(vm.racePhase.value is RacePhase.Lobby)
        }
    }

    @Test fun placeholderRaceRunsToResultsAndBanksCup() {
        val wasAvailable = KartNative.isAvailable
        KartNative.isAvailable = false
        try {
            val handle = SavedStateHandle()
            val vm = KartViewModel(app, handle)
            await("cup loads") { vm.uiState.value.cup != null }
            val cupBefore = vm.uiState.value.progress.currentCup
            val wonBefore = vm.uiState.value.progress.racesWon
            val bestBefore = vm.uiState.value.progress.bestLapMs
            vm.startRace()
            val seatBefore = requireNotNull(vm.localPlayerId)
            pump(4_000)
            await("placeholder racing") { vm.racePhase.value is RacePhase.Racing }
            val racing = vm.racePhase.value as RacePhase.Racing
            assertEquals(3, racing.totalLaps)
            assertTrue(racing.order.isNotEmpty())
            // Drive the local seat flat-out through the public stick path.
            vm.onLocalStick(seatBefore, 0f, -1f)
            // The AI field finishes a 3-lap race on virtual time even unaided.
            pump(300_000)
            await("results", 20_000) { vm.racePhase.value is RacePhase.Results }
            // Complete all 4 Grand Prix races to finish the cup and bank next cup!
            repeat(3) {
                val r = vm.racePhase.value as RacePhase.Results
                assertTrue(r.canAdvanceSeries)
                vm.nextSeriesRace()
                pump(4_000)
                await("next gp racing") { vm.racePhase.value is RacePhase.Racing }
                pump(300_000)
                await("next gp results", 20_000) { vm.racePhase.value is RacePhase.Results }
            }
            val finalResults = vm.racePhase.value as RacePhase.Results
            assertTrue(finalResults.winner in finalResults.order)
            val expectedCup = KartRules.nextCup(cupBefore) ?: cupBefore
            await("cup banked") { vm.uiState.value.progress.currentCup == expectedCup }
            // Process-death recovery: a fresh ViewModel sharing SavedStateHandle restores Results & seat.
            val restored = KartViewModel(app, handle)
            assertEquals(seatBefore, restored.localPlayerId)
            assertEquals(finalResults, restored.racePhase.value)
            // A placeholder race writes no lifetime stats, even though it banked the cup.
            assertEquals(wonBefore, vm.uiState.value.progress.racesWon)
            assertEquals(bestBefore, vm.uiState.value.progress.bestLapMs)
            vm.backToLobby()
            assertTrue(vm.racePhase.value is RacePhase.Lobby)
            val afterLobby = KartViewModel(app, handle)
            assertTrue(afterLobby.racePhase.value is RacePhase.Lobby)
            // Starting from the lobby again works after results.
            vm.startRace()
            await("countdown again") { vm.racePhase.value is RacePhase.Countdown }
        } finally {
            KartNative.isAvailable = wasAvailable
        }
    }

    @Test fun touchDriveMovesLocalKartInPlaceholderRace() {
        val wasAvailable = KartNative.isAvailable
        KartNative.isAvailable = false
        try {
            val vm = KartViewModel(app)
            await("cup loads") { vm.uiState.value.cup != null }
            // Touch input before a race is dropped quietly.
            vm.onTouchDrive(TouchDriveState(gas = true))
            vm.startRace()
            pump(4_000)
            await("placeholder racing") { vm.racePhase.value is RacePhase.Racing }
            val seat = requireNotNull(vm.localPlayerId)
            vm.onTouchDrive(TouchDriveState(gas = true))
            pump(5_000)
            val racing = vm.racePhase.value
            assertTrue(racing is RacePhase.Racing, "phase=$racing")
            val progress = racing.lapProgress[seat] ?: 0f
            assertTrue(progress > 0f, "local kart did not move under touch gas: $racing")
            // Releasing everything coasts: no crash, race still running or done.
            vm.onTouchDrive(TouchDriveState.RELEASED)
        } finally {
            KartNative.isAvailable = wasAvailable
        }
    }

    @Test fun lobbyStartsOpenWithNoPairingStep() {
        val vm = KartViewModel(app)
        await("cup loads") { vm.uiState.value.cup != null }
        // The LAN lobby is an open broadcast from the start: it is a Lobby
        // phase anyone nearby can join, with no code state anywhere.
        assertTrue(vm.racePhase.value is RacePhase.Lobby)
    }

    @Test fun backToLobbyCancelsCountdown() {
        val vm = KartViewModel(app)
        await("cup loads") { vm.uiState.value.cup != null }
        vm.startRace()
        assertTrue(vm.racePhase.value is RacePhase.Countdown)
        vm.backToLobby()
        assertTrue(vm.racePhase.value is RacePhase.Lobby)
        pump(4_000)
        assertTrue(vm.racePhase.value is RacePhase.Lobby)
    }

    @Test fun secondViewModelSeesPersistedCupState() {
        val vm = KartViewModel(app)
        await("cup loads") { vm.uiState.value.cup != null }
        // Whatever cup a previous race banked, the garage mirrors the store exactly.
        val cupIndex = vm.uiState.value.progress.currentCup
        assertEquals(KartRules.cupAt(cupIndex), vm.uiState.value.cup)
        // Lifetime counters mirror the store exactly (a sibling test may have banked wins).
        assertEquals(runBlocking { vm.dataStore.racesWon.first() }, vm.uiState.value.progress.racesWon)
        assertEquals(runBlocking { vm.dataStore.bestLapMs.first() }, vm.uiState.value.progress.bestLapMs)
    }

    @Test fun nativeRaceStatsBankWinAndBestLapOnlyWhenNative() {
        val wasAvailable = KartNative.isAvailable
        try {
            val vm = KartViewModel(app)
            await("cup loads") { vm.uiState.value.cup != null }
            val won0 = vm.uiState.value.progress.racesWon
            val best0 = vm.uiState.value.progress.bestLapMs
            val fast = if (best0 > 1_000L) best0 - 1_000L else 45_000L
            KartNative.isAvailable = true
            // Win for the local seat (1st in the standings): win + better lap bank.
            runBlocking { vm.bankRaceStats("me", "me", fast) }
            await("win banked") {
                vm.uiState.value.progress.racesWon == won0 + 1 &&
                    vm.uiState.value.progress.bestLapMs == fast
            }
            // Non-win with a worse lap: neither counter moves.
            runBlocking { vm.bankRaceStats("ai-0", "me", fast + 10_000L) }
            pump(500)
            assertEquals(won0 + 1, vm.uiState.value.progress.racesWon)
            assertEquals(fast, vm.uiState.value.progress.bestLapMs)
            // A better lap without a win still replaces the best.
            runBlocking { vm.bankRaceStats("ai-0", "me", fast - 1L) }
            await("better lap banked") { vm.uiState.value.progress.bestLapMs == fast - 1L }
            assertEquals(won0 + 1, vm.uiState.value.progress.racesWon)
            // Placeholder gate: the same win with a far faster lap writes nothing.
            KartNative.isAvailable = false
            runBlocking { vm.bankRaceStats("me", "me", 1_000L) }
            pump(500)
            assertEquals(won0 + 1, vm.uiState.value.progress.racesWon)
            assertEquals(fast - 1L, vm.uiState.value.progress.bestLapMs)
        } finally {
            KartNative.isAvailable = wasAvailable
        }
    }

    @Test fun selectCupTrackAndSpeedClassPersistThroughViewModel() {
        val vm = KartViewModel(app)
        await("cup loads") { vm.uiState.value.cup != null }
        vm.selectCup(2)
        vm.selectTrack(3)
        vm.selectSpeedClass(com.vayunmathur.games.kart.data.SpeedClass.CC_150)
        await("selection updated") {
            vm.uiState.value.cup
                ?.id == 2 &&
                vm.uiState.value.selectedTrack
                    ?.id == 11 &&
                vm.uiState.value.speedClass == com.vayunmathur.games.kart.data.SpeedClass.CC_150
        }
        // Reset back to defaults for sibling tests.
        vm.selectCup(0)
        vm.selectTrack(0)
        vm.selectSpeedClass(com.vayunmathur.games.kart.data.SpeedClass.CC_100)
        await("selection reset") {
            vm.uiState.value.cup
                ?.id == 0
        }
    }

    @Test fun nativeStandingsParserHandlesLegacyAndEnrichedTelemetryJson() {
        val legacy =
            parseNativeStandings("""[{"player":"p1","lap":1,"progress":0.4500,"place":1}]""")
        assertEquals(1, legacy.size)
        assertEquals("p1", legacy[0].player)
        assertEquals(0, legacy[0].speedKmh)
        assertEquals(com.vayunmathur.games.kart.data.KartItem.NONE, legacy[0].item)

        val full =
            parseNativeStandings(
                """[{"player":"p1","lap":2,"progress":0.7500,"place":1,"speed":178,"item":"solar_prism","drift_charge":0.850,"drift_tier":2,"boost":true,"star":true,"wrong_way":false,"mx":0.4200,"mz":0.6100}]""",
            )
        assertEquals(1, full.size)
        assertEquals(178, full[0].speedKmh)
        assertEquals(com.vayunmathur.games.kart.data.KartItem.SOLAR_PRISM, full[0].item)
        assertEquals(2, full[0].driftTier)
        assertTrue(full[0].boost && full[0].star)
        assertEquals(0.42f, full[0].mx)
        assertEquals(0.61f, full[0].mz)
    }
}
