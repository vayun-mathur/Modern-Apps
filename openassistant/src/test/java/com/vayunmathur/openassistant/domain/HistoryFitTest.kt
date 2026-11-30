package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HistoryFitTest {

    private data class T(val user: Boolean, val cost: Int)

    private fun fitsUnder(budget: Int): (List<T>) -> Boolean = { turns -> turns.sumOf { it.cost } <= budget }

    private val history = listOf(T(true, 10), T(false, 10), T(true, 10), T(false, 10))
    private val current = T(true, 5)

    @Test
    fun keepsEverythingWhenItFits() {
        assertEquals(history + current, fitConversation(history, current, T::user, fitsUnder(100)))
    }

    @Test
    fun dropsOldestTurnsAndStartsOnAUserTurn() {
        assertEquals(listOf(T(true, 10), T(false, 10), current), fitConversation(history, current, T::user, fitsUnder(30)))
        // 35 fits three turns, but the oldest kept would be a model turn, so it goes too.
        assertEquals(listOf(T(true, 10), T(false, 10), current), fitConversation(history, current, T::user, fitsUnder(35)))
    }

    @Test
    fun neverDropsTheCurrentTurn() {
        assertEquals(listOf(current), fitConversation(history, current, T::user, fitsUnder(5)))
        assertNull(fitConversation(history, current, T::user, fitsUnder(4)))
    }

    private data class Row(val id: Long, val user: Boolean, val text: String)

    private fun kept(rows: List<Row>, echoId: Long, echoText: String) =
        historyForCurrentTurn(rows, echoId, echoText, Row::id, Row::user, Row::text)

    @Test
    fun echoByIdDropsQueuedLaterUserTurnsButKeepsLaterReplies() {
        val rows = listOf(
            Row(1, true, "first question"),
            Row(2, true, "second question"),
            Row(3, false, "first answer"),
        )
        // First turn (only the two user rows exist yet): the queued second
        // question is not history.
        assertEquals(emptyList(), kept(rows.take(2), echoId = 1, echoText = "first question"))
        // Second turn: the first exchange is history, in order, no self-duplicate.
        assertEquals(listOf(rows[0], rows[2]), kept(rows, echoId = 2, echoText = "second question"))
    }

    @Test
    fun echoByIdBeatsDuplicateTextAndTextFallbackStillWorks() {
        val rows = listOf(Row(1, true, "repeat"), Row(2, false, "answer"), Row(3, true, "repeat"))
        assertEquals(listOf(rows[0], rows[1]), kept(rows, echoId = 3, echoText = "repeat"))
        // No id (legacy sender): last matching user row is the echo.
        assertEquals(listOf(rows[0], rows[1]), kept(rows, echoId = -1, echoText = "repeat"))
        // Unknown id falls back to text matching rather than dropping nothing.
        assertEquals(listOf(rows[0], rows[1]), kept(rows, echoId = 99, echoText = "repeat"))
    }

    @Test
    fun emptyHistory() {
        assertEquals(listOf(current), fitConversation(emptyList(), current, T::user, fitsUnder(5)))
    }

    // #929: a turn's image parts are part of the turn. Fitting must keep them
    // on the turns it keeps — trimming may drop whole turns, never strip a
    // kept turn down to text only.
    private data class ImgTurn(val user: Boolean, val cost: Int, val images: List<String>)

    @Test
    fun imagePartsSurviveFittingOnKeptTurns() {
        val imgHistory = listOf(
            ImgTurn(true, 10, listOf("/photos/first.jpg")),
            ImgTurn(false, 10, emptyList()),
            ImgTurn(true, 10, listOf("/photos/second.jpg")),
            ImgTurn(false, 10, emptyList()),
        )
        val imgCurrent = ImgTurn(true, 5, listOf("/photos/current.jpg"))
        assertEquals(
            imgHistory + imgCurrent,
            fitConversation(imgHistory, imgCurrent, ImgTurn::user, { turns -> turns.sumOf { it.cost } <= 100 }),
        )
        // Trimmed to the newest user turn + current: both keep their images.
        assertEquals(
            listOf(imgHistory[2], imgHistory[3], imgCurrent),
            fitConversation(imgHistory, imgCurrent, ImgTurn::user, { turns -> turns.sumOf { it.cost } <= 30 }),
        )
    }

    @Test
    fun firstMessageWithImageKeepsItsImage() {
        // First message of a conversation: no history, the attached photo is
        // on the current turn and must reach the model with its text.
        val imgCurrent = ImgTurn(true, 5, listOf("/photos/first.jpg"))
        val fitted = fitConversation(emptyList(), imgCurrent, ImgTurn::user, { turns -> turns.sumOf { it.cost } <= 5 })
        assertEquals(listOf(imgCurrent), fitted)
        assertEquals(listOf("/photos/first.jpg"), fitted!!.single().images)
    }

    @Test
    fun currentImageTurnIsNeverStrippedWhenHistoryIsTrimmedAway() {
        val imgHistory = listOf(ImgTurn(true, 10, listOf("/photos/old.jpg")), ImgTurn(false, 10, emptyList()))
        val imgCurrent = ImgTurn(true, 5, listOf("/photos/current.jpg"))
        val fitted = fitConversation(imgHistory, imgCurrent, ImgTurn::user, { turns -> turns.sumOf { it.cost } <= 5 })
        assertEquals(listOf(imgCurrent), fitted)
        assertEquals(listOf("/photos/current.jpg"), fitted!!.single().images)
    }
}
