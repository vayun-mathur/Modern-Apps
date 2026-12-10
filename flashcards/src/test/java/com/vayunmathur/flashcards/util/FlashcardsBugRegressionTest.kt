package com.vayunmathur.flashcards.util

import com.vayunmathur.flashcards.data.Card
import com.vayunmathur.flashcards.data.CardState
import com.vayunmathur.flashcards.domain.DeckIo
import com.vayunmathur.flashcards.domain.Grade
import com.vayunmathur.flashcards.domain.ReviewSession
import com.vayunmathur.flashcards.domain.Scheduler
import com.vayunmathur.flashcards.domain.TemplateEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlashcardsBugRegressionTest {

    private val now = 1_700_000_000_000L

    @Test
    fun schedulerHandlesNaNRetentionExtremeRetentionAndCorruptedStability() {
        val reviewCard = Card(
            id = 1,
            noteId = 1,
            templateOrd = 0,
            deckId = 1,
            stability = 0.0,
            difficulty = Double.NaN,
            state = CardState.REVIEW,
            reps = 3,
            lastReview = now - 5 * Scheduler.DAY_MS,
        )
        // Must never throw IllegalArgumentException("Cannot round NaN value.") or produce NaN/negative intervals.
        val nanRetention = Scheduler.schedule(reviewCard, Grade.GOOD, now, desiredRetention = Double.NaN)
        assertTrue(nanRetention.stability.isFinite() && nanRetention.stability > 0.0)
        assertTrue(nanRetention.difficulty in 1.0..10.0)
        assertTrue(nanRetention.dueDate >= now + Scheduler.DAY_MS)

        // Very low retention at max stability must cap interval at MAX_STABILITY days (no overflow / million-year due).
        val hugeCard = reviewCard.copy(stability = 36500.0, difficulty = 2.0)
        val lowRet = Scheduler.schedule(hugeCard, Grade.EASY, now, desiredRetention = 0.01)
        val intervalDays = (lowRet.dueDate - now) / Scheduler.DAY_MS
        assertTrue(intervalDays in 1L..36500L, "intervalDays=$intervalDays")

        // Negative stability must not produce NaN.
        val negCard = reviewCard.copy(stability = -5.0, difficulty = 5.0)
        val negRes = Scheduler.schedule(negCard, Grade.AGAIN, now)
        assertTrue(negRes.stability.isFinite() && negRes.stability > 0.0)
    }

    @Test
    fun templateEnginePreservesMustacheBracesInFrontSideAndIgnoresMismatchedConditionals() {
        val (front, back) = TemplateEngine.render(
            qfmt = "{{Front}}",
            afmt = "{{FrontSide}}\n---\n{{Back}}",
            fields = mapOf("Front" to "Syntax: {{var}}", "Back" to "Mustache"),
        )
        assertEquals("Syntax: {{var}}", front)
        assertEquals("Syntax: {{var}}\n---\nMustache", back)

        // Mismatched conditional closing tag must not close {{#A}} and drop its body when A is absent.
        val (f2, _) = TemplateEngine.render(
            qfmt = "{{#A}}keep{{/B}}",
            afmt = "",
            fields = emptyMap(),
        )
        assertEquals("keep", f2)
    }

    @Test
    fun reviewSessionProgressReachesOneAfterLeechRemoveFromQueueAndUndoRestoresIt() {
        val c1 = Card(id = 1, noteId = 1, templateOrd = 0, deckId = 1, state = CardState.REVIEW, dueDate = now - 1000)
        val session = ReviewSession(listOf(c1), newPerDay = 10, maxReviews = 10, now = now, desiredRetention = 0.9)
        session.grade(Grade.AGAIN, now)
        // Simulate leech auto-suspend evicting the re-queued card
        session.removeFromQueue(c1.id)
        assertTrue(session.done)
        assertEquals(1f, session.progress)

        // Undo restores pre-grade progress and card
        assertEquals(c1, session.undo())
        assertEquals(0f, session.progress)
    }

    @Test
    fun deckIoCsvRoundTripsCarriageReturns() {
        val rows = listOf("a\rb" to "c\r\nd")
        val csv = DeckIo.writeCsv(rows)
        val parsed = DeckIo.parseCsv(csv)
        assertEquals(1, parsed.size)
        assertEquals("a\rb", parsed.single().first)
        assertEquals("c\r\nd", parsed.single().second)
    }
}
