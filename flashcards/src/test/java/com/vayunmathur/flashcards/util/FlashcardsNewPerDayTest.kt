package com.vayunmathur.flashcards.util

// FIXTURE RELATIVE-TIME EXCEPTION: timestamps are seeded relative to the wall clock the code under test reads internally, so the fresh/expired/relative-time branch under test keeps its meaning; a fixed past instant would silently change that branch.
import android.app.Application
import android.os.Looper
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.flashcards.data.CardState
import com.vayunmathur.flashcards.data.FlashcardsDatabase
import com.vayunmathur.flashcards.data.FlashcardsRepository
import com.vayunmathur.flashcards.data.getCardsByDeckImpl
import com.vayunmathur.flashcards.data.getCardsByNoteImpl
import com.vayunmathur.flashcards.data.getReviewLogsByDeckOrderedImpl
import com.vayunmathur.flashcards.data.upsertCardsImpl
import com.vayunmathur.flashcards.domain.Grade
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.platform.addDeckImpl
import com.vayunmathur.flashcards.platform.gradeCurrentImpl
import com.vayunmathur.flashcards.platform.saveNoteImpl
import com.vayunmathur.flashcards.platform.startSessionImpl
import com.vayunmathur.flashcards.platform.upsertDeckImpl
import com.vayunmathur.library.util.databases
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Regression coverage for the daily new-card limit:
 * [com.vayunmathur.flashcards.data.Deck.newPerDay] ("New cards per day") must
 * hold across study sessions started on the same day, not reset per session.
 */
@RunWith(RobolectricTestRunner::class)
class FlashcardsNewPerDayTest {

    private lateinit var app: Application
    private lateinit var repo: FlashcardsRepository
    private lateinit var vm: FlashcardsViewModel
    private lateinit var scope: CoroutineScope

    @BeforeTest
    fun setUp() {
        app = ApplicationProvider.getApplicationContext<Application>()
        val mem = Room.inMemoryDatabaseBuilder(app, FlashcardsDatabase::class.java)
            .allowMainThreadQueries().build()
        synchronized(databases) { databases[FlashcardsDatabase::class] = mem }
        runCatching {
            androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        }
        repo = FlashcardsRepository.get(app)
        vm = FlashcardsViewModel(app, repo)
        scope = CoroutineScope(Dispatchers.Default + Job())
        scope.launch { vm.noteTypes.collect {} }
        scope.launch { vm.decks.collect {} }
        scope.launch { vm.cards.collect {} }
        scope.launch { vm.notes.collect {} }
        scope.launch { vm.settings.collect {} }
        await("built-in note types fully loaded") {
            val byId = vm.noteTypes.value.associateBy { it.noteType.id }
            byId[1L]?.fields?.map { it.name } == listOf("Front", "Back") &&
                byId[1L]?.templates?.size == 1 &&
                byId[2L]?.fields?.map { it.name } == listOf("Front", "Back") &&
                byId[2L]?.templates?.size == 2 &&
                byId[3L]?.fields?.size == 2 &&
                byId[3L]?.templates?.size == 1
        }
    }

    private fun await(label: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(50)
        }
        error("timed out waiting for $label: decks=${vm.decks.value} types=${vm.noteTypes.value.size}")
    }

    private fun deckWithNewLimit(name: String, newPerDay: Int): Long {
        vm.addDeckImpl(name)
        await("deck $name") { vm.decks.value.any { it.name == name } }
        val deck = vm.decks.value.first { it.name == name }
        vm.upsertDeckImpl(deck.copy(newPerDay = newPerDay, maxReviewsPerDay = 200))
        await("deck $name limit applied") {
            vm.decks.value.any { it.id == deck.id && it.newPerDay == newPerDay }
        }
        return deck.id
    }

    private fun saveNote(deckId: Long, front: String) {
        vm.saveNoteImpl(0, FlashcardsViewModel.BASIC_NOTE_TYPE_ID, deckId, listOf(front, "back-$front"), "")
        await("note $front cards") {
            val noteId = vm.notes.value
                .firstOrNull { it.sortField == front && it.deckId == deckId }?.id ?: -1L
            noteId > 0 && runBlocking { repo.getCardsByNoteImpl(noteId) }.isNotEmpty()
        }
    }

    @Test
    fun newPerDayLimitHoldsAcrossSessionsOnTheSameDay() {
        val deckId = deckWithNewLimit("DailyLimitDeck", newPerDay = 2)
        listOf("DailyA", "DailyB", "DailyC", "DailyD", "DailyE").forEach { saveNote(deckId, it) }

        // First session: exactly the daily allowance of new cards is served.
        vm.startSessionImpl(deckId)
        await("first session serves 2 new cards") { vm.review.value.newCount == 2 }
        assertEquals(2, vm.review.value.newCount)

        // Introduce both: each grades GOOD and leaves the NEW state for good.
        vm.gradeCurrentImpl(Grade.GOOD)
        await("first introduction logged") {
            runBlocking { repo.getReviewLogsByDeckOrderedImpl(deckId) }.size == 1
        }
        vm.gradeCurrentImpl(Grade.GOOD)
        await("second introduction logged") {
            runBlocking { repo.getReviewLogsByDeckOrderedImpl(deckId) }.size == 2
        }

        // Make one introduced card due again so the next session is observably
        // non-empty (a graded review card is on screen), independent of new cards.
        val introduced = runBlocking { repo.getCardsByDeckImpl(deckId) }
            .first { it.state == CardState.REVIEW }
        runBlocking {
            repo.upsertCardsImpl(
                listOf(introduced.copy(dueDate = System.currentTimeMillis() - 1_000)),
            )
        }

        // A second session on the same day must serve no further new cards:
        // today's allowance of 2 has already been introduced.
        vm.startSessionImpl(deckId)
        await("second session shows the due review") { vm.review.value.reviewCount == 1 }
        assertEquals(1, vm.review.value.reviewCount)
        assertEquals(
            0,
            vm.review.value.newCount,
            "second same-day session must not exceed the daily new-card limit",
        )

        // The three untouched cards are still NEW (never introduced).
        assertEquals(
            3,
            vm.cards.value.count { it.deckId == deckId && it.state == CardState.NEW },
        )
    }
}
