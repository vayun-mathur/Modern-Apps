package com.vayunmathur.games.wordmaker.platform

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.wordmaker.data.Difficulty
import com.vayunmathur.games.wordmaker.data.GameMode
import com.vayunmathur.testsupport.awaitWithMainIdle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WordMakerCompetitiveGuardsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val vmStore = ViewModelStore()
    private val collectorScope = CoroutineScope(Dispatchers.Unconfined)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @AfterTest
    fun tearDown() {
        vmStore.clear()
        collectorScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun switchingAwayFromCompetitiveCancelsDeadlineAndWinUsesDifficultyAtWinTime() {
        val vm = WordMakerViewModel(app).also { vmStore.put("vm", it) }
        with(collectorScope) {
            launch { vm.gameMode.collect {} }
            launch { vm.difficulty.collect {} }
            launch { vm.crosswordData.collect {} }
            launch { vm.competitiveScore.collect {} }
        }

        vm.setGameMode(GameMode.COMPETITIVE)
        awaitWithMainIdle("competitive mode") { vm.gameMode.value == GameMode.COMPETITIVE }
        vm.setDifficulty(Difficulty.HARD)
        awaitWithMainIdle("hard difficulty") { vm.difficulty.value == Difficulty.HARD }

        // Start a competitive load then immediately leave Competitive mode.
        vm.loadNextCompetitiveLevel()
        vm.setGameMode(GameMode.CASUAL)
        awaitWithMainIdle("back to casual") { vm.gameMode.value == GameMode.CASUAL }
        assertFalse(vm.competitiveActive.value)
        assertEquals(0L, vm.competitiveDeadline.value)

        // Winning a HARD round captures HARD's delta even if difficulty changes right after.
        vm.setGameMode(GameMode.COMPETITIVE)
        awaitWithMainIdle("competitive again") { vm.gameMode.value == GameMode.COMPETITIVE }
        vm.loadNextCompetitiveLevel()
        awaitWithMainIdle("competitive board ready") {
            vm.competitiveActive.value && vm.crosswordData.value != null
        }
        vm.onCompetitiveWin()
        vm.setDifficulty(Difficulty.EASY)
        awaitWithMainIdle("result emitted") { vm.competitiveResult.value != null }
        assertEquals(Difficulty.HARD.winDelta, vm.competitiveResult.value!!.delta)

        vm.setDifficulty(Difficulty.MEDIUM)
        vm.setGameMode(GameMode.CASUAL)
        awaitWithMainIdle("cleanup casual") { vm.gameMode.value == GameMode.CASUAL }
    }
}
