package com.vayunmathur.games.wordmaker.platform

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.wordmaker.data.CrosswordData
import com.vayunmathur.testsupport.awaitWithMainIdle
import com.vayunmathur.games.wordmaker.data.Difficulty
import com.vayunmathur.games.wordmaker.data.GameMode
import com.vayunmathur.games.wordmaker.data.WheelSpacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WordMakerViewModelTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val collectorScope = CoroutineScope(Dispatchers.Unconfined)

    // ViewModels created by this class, cleared at teardown: a
    // directly-built ViewModel is never cleared, so its viewModelScope
    // collectors keep reacting to the shared settings DataStore in
    // later methods/classes in this JVM/sandbox (the wordmaker
    // pollution proven under load — see GameLoaderPageDeepTest).
    private val vmStore = ViewModelStore()
    private var vmKeys = 0
    private fun tracked(vm: WordMakerViewModel): WordMakerViewModel {
        vmStore.put("vm-${vmKeys++}", vm)
        return vm
    }

    @BeforeTest fun setUp() {
        retryingMain { Dispatchers.setMain(Dispatchers.Unconfined) }
        // DailyPuzzleReminder reschedules through WorkManager, which Robolectric does not init.
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().build())
        }
    }
    @AfterTest fun tearDown() { vmStore.clear(); collectorScope.cancel(); retryingMain { Dispatchers.resetMain() } }

    /** StateIn(WhileSubscribed) flows only compute while collected, as the UI collects them. */
    private fun vm(): WordMakerViewModel {
        val vm = tracked(WordMakerViewModel(ApplicationProvider.getApplicationContext<Application>()))
        with(collectorScope) {
            launch { vm.crosswordData.collect {} }
            launch { vm.foundWords.collect {} }
            launch { vm.bonusWords.collect {} }
            launch { vm.revealedHints.collect {} }
            launch { vm.currentLevel.collect {} }
            launch { vm.gameMode.collect {} }
            launch { vm.difficulty.collect {} }
            launch { vm.competitiveScore.collect {} }
            launch { vm.tapToSpell.collect {} }
            launch { vm.wheelSpacing.collect {} }
            launch { vm.reminderEnabled.collect {} }
            launch { vm.reminderMinutesOfDay.collect {} }
            launch { vm.dailyStreak.collect {} }
            launch { vm.dailyBestStreak.collect {} }
            launch { vm.error.collect {} }
        }
        return vm
    }


    /** set/resetMain throw if a background coroutine is using Main at that instant (a stale ViewModel's flow resuming); retry briefly, as the nonogram suite does. */
    private fun retryingMain(action: () -> Unit) {
        var attempts = 0
        while (attempts++ < 50 && runCatching(action).isFailure) Thread.sleep(10)
        if (attempts > 50) action()
    }
    private fun pollUntil(deadlineMs: Long = 15000, cond: () -> Boolean) {
        // Step-bounded pumped wait (shared DeterministicAwait), not a
        // sleep-poll whose steps are real seconds under CPU contention.
        awaitWithMainIdle("condition not met within ${deadlineMs}ms (step-bounded)", maxSteps = 60_000, condition = cond)
    }

    @Test fun loadsFirstCasualLevelFromAssets() {
        val vm = vm()
        pollUntil { vm.crosswordData.value != null }
        assertNotNull(vm.crosswordData.value)
        assertEquals(1, vm.currentLevel.value)
        assertNull(vm.error.value)
        assertEquals(GameMode.CASUAL, vm.gameMode.value)
    }
    @Test fun dictionaryLookupsAfterInit() {
        val vm = vm()
        pollUntil { vm.isInDictionary("cat") }
        assertTrue(vm.isInDictionary("CAT"))
        assertFalse(vm.isInDictionary("zzzzqq"))
        assertTrue(vm.getDefinition("cat").isNotEmpty())
        assertTrue(vm.getDefinition("zzzzqq").isEmpty())
    }
    @Test fun casualFoundBonusAndLevelFlow() {
        val vm = vm()
        pollUntil { vm.crosswordData.value != null }
        vm.saveLevel(1)
        Thread.sleep(300)
        vm.addFoundWord("CAT")
        pollUntil { vm.foundWords.value.contains("CAT") }
        val total = kotlinx.coroutines.runBlocking { vm.addBonusWord("ZQXVM") }
        assertTrue(total >= 1)
        pollUntil { vm.bonusWords.value.contains("ZQXVM") }
        // saveLevel clears progress and moves the level
        vm.saveLevel(2)
        pollUntil { vm.currentLevel.value == 2 }
        pollUntil { vm.foundWords.value.isEmpty() }
        vm.saveLevel(1)
        pollUntil { vm.currentLevel.value == 1 }
    }
    @Test fun settingsActionsPersist() {
        val vm = vm()
        vm.setTapToSpell(true)
        pollUntil { vm.tapToSpell.value }
        vm.setTapToSpell(false)
        pollUntil { !vm.tapToSpell.value }
        vm.setWheelSpacing(WheelSpacing.WIDEST)
        pollUntil { vm.wheelSpacing.value == WheelSpacing.WIDEST }
        vm.setWheelSpacing(WheelSpacing.DEFAULT)
        pollUntil { vm.wheelSpacing.value == WheelSpacing.DEFAULT }
        // reminder settings round-trip through the shared daily reminder store
        vm.setReminderEnabled(true)
        pollUntil { vm.reminderEnabled.value }
        vm.setReminderTime(7, 30)
        pollUntil { vm.reminderMinutesOfDay.value == 450L }
        vm.setReminderEnabled(false)
        pollUntil { !vm.reminderEnabled.value }
    }
    @Test fun competitiveLobbyFlowAndScore() {
        val vm = vm()
        vm.setGameMode(GameMode.COMPETITIVE)
        pollUntil { vm.gameMode.value == GameMode.COMPETITIVE }
        assertFalse(vm.competitiveActive.value)
        vm.setDifficulty(Difficulty.EASY)
        pollUntil { vm.difficulty.value == Difficulty.EASY }
        val scoreBefore = vm.competitiveScore.value
        vm.loadNextCompetitiveLevel()
        pollUntil { vm.competitiveActive.value && vm.crosswordData.value != null }
        assertEquals(1, vm.competitiveLevelNumber.value.coerceAtLeast(1))
        assertTrue(vm.competitiveDeadline.value > System.currentTimeMillis())
        // found words go to the in-memory competitive set
        val word = vm.crosswordData.value!!.solutionWords.first()
        vm.addFoundWord(word)
        assertTrue(vm.foundWords.value.contains(word))
        vm.onCompetitiveWin()
        pollUntil { vm.competitiveResult.value?.won == true }
        assertEquals(Difficulty.EASY.winDelta, vm.competitiveResult.value!!.delta)
        pollUntil { vm.competitiveScore.value == scoreBefore + Difficulty.EASY.winDelta }
        assertFalse(vm.competitiveActive.value)
        // timeout deducts (clamped) and also returns to the lobby
        vm.loadNextCompetitiveLevel()
        pollUntil { vm.competitiveActive.value }
        vm.onCompetitiveTimeout()
        pollUntil { vm.competitiveResult.value?.won == false }
        assertEquals(-Difficulty.EASY.lossDelta, vm.competitiveResult.value!!.delta)
        vm.setDifficulty(Difficulty.MEDIUM)
        // back to casual for other tests
        vm.setGameMode(GameMode.CASUAL)
        pollUntil { vm.gameMode.value == GameMode.CASUAL }
    }
    @Test fun competitiveLevelEndsWithExactlyOneOutcome() {
        val vm = vm()
        vm.setGameMode(GameMode.COMPETITIVE)
        pollUntil { vm.gameMode.value == GameMode.COMPETITIVE }
        vm.setDifficulty(Difficulty.EASY)
        pollUntil { vm.difficulty.value == Difficulty.EASY }
        // Win reported first, timeout second (the final word was credited in
        // the timer's last wake window): only the win may be scored.
        vm.loadNextCompetitiveLevel()
        pollUntil { vm.competitiveActive.value && vm.crosswordData.value != null }
        val score0 = vm.competitiveScore.value
        vm.onCompetitiveWin()
        vm.onCompetitiveTimeout()
        pollUntil { vm.competitiveResult.value?.won == true }
        assertEquals(Difficulty.EASY.winDelta, vm.competitiveResult.value!!.delta)
        pollUntil { vm.competitiveScore.value == score0 + Difficulty.EASY.winDelta }
        assertEquals(0L, vm.competitiveDeadline.value)
        assertFalse(vm.competitiveActive.value)
        // And the mirror image on the next level: timeout first, win second.
        vm.loadNextCompetitiveLevel()
        pollUntil { vm.competitiveActive.value && vm.crosswordData.value != null }
        val score1 = vm.competitiveScore.value
        vm.onCompetitiveTimeout()
        vm.onCompetitiveWin()
        pollUntil { vm.competitiveResult.value?.won == false }
        assertEquals(-Difficulty.EASY.lossDelta, vm.competitiveResult.value!!.delta)
        pollUntil {
            vm.competitiveScore.value ==
                (score1 - Difficulty.EASY.lossDelta).coerceAtLeast(0)
        }
        vm.setDifficulty(Difficulty.MEDIUM)
        vm.setGameMode(GameMode.CASUAL)
        pollUntil { vm.gameMode.value == GameMode.CASUAL }
    }
    @Test fun competitiveBonusWordsAndHintsStayOutOfCasual() {
        val vm = vm()
        pollUntil { vm.crosswordData.value != null }
        // Plant a casual hint so the competitive board has stale state to (not) show.
        val data = vm.crosswordData.value!!
        vm.revealHint(data, vm.foundWords.value, vm.revealedHints.value)
        pollUntil { vm.revealedHints.value.isNotEmpty() }
        vm.setGameMode(GameMode.COMPETITIVE)
        pollUntil { vm.gameMode.value == GameMode.COMPETITIVE }
        vm.loadNextCompetitiveLevel()
        pollUntil { vm.competitiveActive.value && vm.crosswordData.value != null }
        // Competitive play surfaces neither the casual bonus set nor its hint cells.
        assertTrue(vm.bonusWords.value.isEmpty())
        assertTrue(vm.revealedHints.value.isEmpty())
        val totalBefore = kotlinx.coroutines.runBlocking { vm.levelDataStore.totalBonusWords.first() }
        kotlinx.coroutines.runBlocking { vm.addBonusWord("ZQXCOMPWORD") }
        pollUntil { vm.bonusWords.value.contains("ZQXCOMPWORD") }
        // The lifetime total is unchanged: unlimited generated boards must not farm it.
        assertEquals(totalBefore, kotlinx.coroutines.runBlocking { vm.levelDataStore.totalBonusWords.first() })
        // A fresh competitive level resets the in-memory set ...
        vm.loadNextCompetitiveLevel()
        pollUntil { vm.competitiveActive.value && !vm.bonusWords.value.contains("ZQXCOMPWORD") }
        // ... and returning to casual shows none of the competitive words either.
        vm.setGameMode(GameMode.CASUAL)
        pollUntil { vm.gameMode.value == GameMode.CASUAL }
        assertFalse(vm.bonusWords.value.contains("ZQXCOMPWORD"))
    }
    @Test fun revealHintInCompetitiveModeDoesNotTouchCasualState() {
        val vm = vm()
        // Start from a pristine casual level, then enter a competitive level.
        vm.setGameMode(GameMode.CASUAL)
        pollUntil { vm.gameMode.value == GameMode.CASUAL }
        vm.saveLevel(1)
        pollUntil { vm.currentLevel.value == 1 && vm.foundWords.value.isEmpty() && vm.revealedHints.value.isEmpty() }
        vm.setGameMode(GameMode.COMPETITIVE)
        pollUntil { vm.gameMode.value == GameMode.COMPETITIVE }
        vm.loadNextCompetitiveLevel()
        pollUntil { vm.competitiveActive.value && vm.crosswordData.value != null }
        // Hints cannot be earned in competitive play, so asking for one there
        // must be a no-op. The inputs below leave exactly one cell of the
        // CAT/ACT board unrevealed, so a hint that (wrongly) ran would reveal
        // that cell and complete both words in whichever store it wrote to.
        val board = CrosswordData.fromString("CAT\n C \n T ")!!
        val allCells = board.letterPositions.values.flatMap { it.flatten() }.toSet()
        vm.revealHint(board, emptySet(), allCells - (0 to 0))
        // No cooldown is started and nothing lands in the saved casual game:
        // a casual game restored later must not show a hint cell or found
        // words the player never earned on that board.
        assertEquals(0L, vm.hintCooldownEnd.value)
        Thread.sleep(500)
        val storedFound = kotlinx.coroutines.runBlocking { vm.levelDataStore.foundWords.first() }
        val storedHints = kotlinx.coroutines.runBlocking { vm.levelDataStore.revealedHints.first() }
        assertTrue(storedFound.isEmpty(), "competitive hint wrote casual found words: $storedFound")
        assertTrue(storedHints.isEmpty(), "competitive hint wrote casual revealed hints: $storedHints")
        vm.setGameMode(GameMode.CASUAL)
        pollUntil { vm.gameMode.value == GameMode.CASUAL }
    }
    @Test fun hintAvailableImmediatelyOnLaunch() {
        // No hint has been used yet, so there is no cooldown to serve: the
        // UiState contract uses 0 for "available now" and the wheel enables
        // the hint button when the remaining cooldown is <= 0.
        assertEquals(0L, vm().hintCooldownEnd.value)
    }
    @Test fun revealHintRevealsACellAndStartsCooldown() {
        val vm = vm()
        pollUntil { vm.crosswordData.value != null }
        val data = vm.crosswordData.value!!
        val before = vm.revealedHints.value
        vm.revealHint(data, vm.foundWords.value, before)
        pollUntil { vm.revealedHints.value.size > before.size || data.incidentalWords(vm.foundWords.value).isNotEmpty() }
        assertTrue(vm.hintCooldownEnd.value > System.currentTimeMillis())
        // revealing with everything already revealed is a no-op (no crash, no cooldown reset path taken)
        val allCells = data.letterPositions.values.flatMap { it.flatten() }.toSet()
        vm.revealHint(data, data.solutionWords, allCells)
    }
    @Test fun dailyModeGeneratesBoardAndWinRecordsStreak() {
        val vm = vm()
        vm.setGameMode(GameMode.DAILY)
        pollUntil { vm.gameMode.value == GameMode.DAILY }
        pollUntil(30000) { vm.crosswordData.value != null }
        assertNotNull(vm.crosswordData.value)
        assertTrue(vm.dailyDay.value > 0)
        vm.addFoundWord("ZQXDAILYWORD")
        pollUntil { vm.foundWords.value.contains("ZQXDAILYWORD") }
        vm.onDailyWin()
        pollUntil { vm.dailyStreak.value >= 1L }
        vm.setGameMode(GameMode.CASUAL)
        pollUntil { vm.gameMode.value == GameMode.CASUAL }
    }
    @Test fun achievementsManagerChecksExisting() {
        val vm = vm()
        val json = context.assets.open("achievements.json").bufferedReader().use { it.readText() }
        val manager = WordMakerAchievementsManager(context, json, vm.levelDataStore)
        manager.checkExistingAchievements()
        Thread.sleep(500)
        // no crash; the flows it reads are live
        assertTrue(vm.currentLevel.value >= 1)
    }
    @Test fun contractDefaultsAreHarmless() {
        val actions = WordGameActions.Noop
        actions.addFoundWord("X"); actions.saveLevel(9); actions.setGameMode(GameMode.DAILY)
        actions.revealHint(CrosswordData.fromString("CAT")!!, emptySet(), emptySet())
        assertFalse(actions.isInDictionary("cat"))
        assertTrue(actions.getDefinition("cat").isEmpty())
        assertEquals(0, kotlinx.coroutines.runBlocking { actions.addBonusWord("X") })
        actions.onSolutionWordFound("X"); actions.onCompetitiveTimeout()
        val lobby = CompetitiveLobbyActions.Noop
        lobby.setGameMode(GameMode.CASUAL); lobby.setDifficulty(Difficulty.HARD); lobby.loadNextCompetitiveLevel()
        val settings = SettingsActions.Noop
        settings.setTapToSpell(true); settings.setWheelSpacing(WheelSpacing.WIDE)
        settings.setReminderEnabled(true); settings.setReminderTime(1, 2)
        // state defaults
        assertEquals(GameMode.COMPETITIVE, CompetitiveLobbyUiState().gameMode)
        assertEquals(20, SettingsUiState().reminderHour)
        assertEquals(WheelSpacing.DEFAULT, SettingsUiState().wheelSpacing)
        assertNull(CompetitiveLobbyUiState().result)
        assertEquals(CompetitiveResult(true, 10), CompetitiveResult(true, 10))
    }
}
