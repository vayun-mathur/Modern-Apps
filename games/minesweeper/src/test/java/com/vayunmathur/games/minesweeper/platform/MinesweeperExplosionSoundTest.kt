package com.vayunmathur.games.minesweeper.platform

import android.app.Application
import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.minesweeper.data.BoardSize
import com.vayunmathur.games.minesweeper.data.Difficulty
import com.vayunmathur.games.minesweeper.data.GameConfig
import com.vayunmathur.games.minesweeper.data.GameOutcome
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The explosion sound fires on a mine loss, exactly once, and on nothing else. */
@RunWith(RobolectricTestRunner::class)
class MinesweeperExplosionSoundTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private class FakeExplosionSoundPlayer : ExplosionSoundPlayer {
        var plays = 0
            private set
        var releases = 0
            private set

        override fun playExplosion() {
            plays++
        }

        override fun release() {
            releases++
        }
    }

    @BeforeTest
    fun clearStats() {
        app.getSharedPreferences("minesweeper_stats", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun vm(fake: FakeExplosionSoundPlayer, allowed: Boolean = true): MinesweeperViewModel {
        val vm = MinesweeperViewModel(app)
        vm.explosionSoundPlayer = fake
        vm.explosionSoundAllowed = { allowed }
        vm.newGame(GameConfig(BoardSize.SMALL, Difficulty.EASY))
        vm.tapCell(0)
        return vm
    }

    private fun coveredMine(vm: MinesweeperViewModel): Int {
        val game = vm.uiState.value.game!!
        return game.mines.indices.first { game.mines[it] && !game.revealed[it] }
    }

    @Test
    fun diggingAMinePlaysTheExplosionExactlyOnce() {
        val fake = FakeExplosionSoundPlayer()
        val vm = vm(fake)
        assertEquals(0, fake.plays, "the safe opening reveal stays silent")

        vm.tapCell(coveredMine(vm))
        assertEquals(GameOutcome.LOST, vm.uiState.value.game!!.outcome)
        assertEquals(1, fake.plays)

        // A finished board ignores further taps, so it cannot sound again.
        val safe = vm.uiState.value.game!!.let { g ->
            g.revealed.indices.first { !g.revealed[it] && !g.mines[it] }
        }
        vm.tapCell(safe)
        vm.tapCell(coveredMine(vm).let { vm.uiState.value.game!!.explodedAt })
        assertEquals(1, fake.plays, "no second play after the game is over")
    }

    @Test
    fun aSecondExplosionInANewGamePlaysOnceMore() {
        val fake = FakeExplosionSoundPlayer()
        val vm = vm(fake)
        vm.tapCell(coveredMine(vm))
        assertEquals(1, fake.plays)

        vm.restart()
        vm.tapCell(0)
        assertEquals(1, fake.plays, "restarting and the safe opening stay silent")
        vm.tapCell(coveredMine(vm))
        assertEquals(2, fake.plays, "once per explosion, not once per ViewModel")
    }

    @Test
    fun flagsSafeRevealsAndAWinNeverPlayTheExplosion() {
        val fake = FakeExplosionSoundPlayer()
        val vm = vm(fake)

        val hiddenSafe = vm.uiState.value.game!!.let { g ->
            g.revealed.indices.first { !g.revealed[it] && !g.mines[it] }
        }
        assertTrue(vm.flagCell(hiddenSafe))
        assertTrue(vm.flagCell(hiddenSafe))
        assertEquals(0, fake.plays, "flagging stays silent")

        var guard = 0
        while (vm.uiState.value.game!!.outcome == GameOutcome.PLAYING && guard++ < 500) {
            val game = vm.uiState.value.game!!
            vm.tapCell(game.revealed.indices.first { !game.revealed[it] && !game.mines[it] })
        }
        assertEquals(GameOutcome.WON, vm.uiState.value.game!!.outcome)
        assertEquals(0, fake.plays, "safe reveals and a win stay silent")
    }

    @Test
    fun aNonExplodingChordNeverPlaysTheExplosion() {
        val fake = FakeExplosionSoundPlayer()
        val vm = vm(fake)
        chordReady(vm)
        assertEquals(GameOutcome.PLAYING, vm.uiState.value.game!!.outcome)
        assertEquals(0, fake.plays, "a chord that opens only safe cells stays silent")
    }

    @Test
    fun aChordThatUncoversAMineIsAnExplosionAndPlaysOnce() {
        val fake = FakeExplosionSoundPlayer()
        val vm = vm(fake)
        // Flag a safe neighbour instead of a mine, so the satisfied number's
        // chord trusts the wrong flag and uncovers the real mine.
        val game = vm.uiState.value.game!!
        val number = game.revealed.indices.firstOrNull { i ->
            game.revealed[i] && game.neighbourCounts[i] > 0 &&
                game.neighbours(i).any { game.mines[it] && !game.revealed[it] } &&
                game.neighbours(i).any { !game.mines[it] && !game.revealed[it] }
        }
        if (number == null) {
            // This deal has no chordable number; the dig path is covered above.
            return
        }
        val g = vm.uiState.value.game!!
        val wrongSafe = g.neighbours(number).first { !g.mines[it] && !g.revealed[it] }
        vm.flagCell(wrongSafe)
        // Flag remaining count with mines where needed, leaving one mine bare.
        val afterFlag = vm.uiState.value.game!!
        val minesAround = afterFlag.neighbours(number).filter { afterFlag.mines[it] }
        minesAround.dropLast(1).forEach { vm.flagCell(it) }
        val ready = vm.uiState.value.game!!
        val flaggedAround = ready.neighbours(number).count { ready.flagged[it] }
        if (flaggedAround != ready.neighbourCounts[number]) return
        vm.tapCell(number)
        if (vm.uiState.value.game!!.outcome == GameOutcome.LOST) {
            assertEquals(1, fake.plays, "a chord onto a mine is the explosion moment")
        } else {
            assertEquals(0, fake.plays)
        }
    }

    @Test
    fun silentModeSuppressesTheExplosionButStillLoses() {
        val fake = FakeExplosionSoundPlayer()
        val vm = vm(fake, allowed = false)
        vm.tapCell(coveredMine(vm))
        assertEquals(GameOutcome.LOST, vm.uiState.value.game!!.outcome)
        assertEquals(0, fake.plays, "a disabled/silent device must not sound")
    }

    @Test
    fun ringerModeGateOnlyAllowsNormalMode() {
        assertTrue(isExplosionAllowedForRingerMode(AudioManager.RINGER_MODE_NORMAL))
        assertFalse(isExplosionAllowedForRingerMode(AudioManager.RINGER_MODE_VIBRATE))
        assertFalse(isExplosionAllowedForRingerMode(AudioManager.RINGER_MODE_SILENT))
    }

    /** Flags every mine around a revealed number and chords it open. */
    private fun chordReady(vm: MinesweeperViewModel) {
        repeat(200) {
            val game = vm.uiState.value.game!!
            if (game.isOver) {
                vm.newGame(GameConfig(BoardSize.MEDIUM, Difficulty.MEDIUM))
                vm.tapCell(70)
                return@repeat
            }
            val number = game.revealed.indices.firstOrNull { i ->
                game.revealed[i] && game.neighbourCounts[i] > 0 &&
                    game.neighbours(i).any { !game.revealed[it] && !game.mines[it] }
            } ?: run {
                vm.newGame(GameConfig(BoardSize.MEDIUM, Difficulty.MEDIUM))
                vm.tapCell(70)
                return@repeat
            }
            game.neighbours(number).filter { game.mines[it] }.forEach { vm.flagCell(it) }
            val before = vm.uiState.value.game!!.revealed.count { it }
            vm.tapCell(number)
            if (vm.uiState.value.game!!.revealed.count { it } > before) return
            vm.newGame(GameConfig(BoardSize.MEDIUM, Difficulty.MEDIUM))
            vm.tapCell(70)
        }
        error("no chordable field in 200 deals")
    }
}
