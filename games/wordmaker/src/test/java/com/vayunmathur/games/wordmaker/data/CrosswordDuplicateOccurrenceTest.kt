package com.vayunmathur.games.wordmaker.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression: a solution word that occurs twice on a board is a single word —
 * tracing it once reveals both occurrences, and [CrosswordData.incidentalWords]
 * credits it when any one occurrence is filled in by crossing words.
 * [CrosswordData.winsWith] must agree: it used to demand that every occurrence
 * be covered, so the board below could never register as won by coverage.
 */
class CrosswordDuplicateOccurrenceTest {

    // CAT occurs at (0,0)-(0,2) and again at (0,4)-(0,6). The first occurrence
    // is crossed at every letter by COW, ABS and TRE; OBR and WSE are the
    // horizontal by-products of those crossings. The second CAT is untouched.
    private val board = CrosswordData.fromString(
        "CAT.CAT\n" +
            "OBR....\n" +
            "WSE....",
    )!!

    @Test fun duplicateWordHasBothOccurrencesRecorded() {
        assertEquals(2, board.letterPositions["CAT"]!!.size)
        assertEquals(
            setOf("CAT", "COW", "ABS", "TRE", "OBR", "WSE"),
            board.solutionWords,
        )
    }

    @Test fun winsWithCountsAWordCoveredAtAnyOneOccurrence() {
        val crossingWords = setOf("COW", "ABS", "TRE")
        // Every word still unfound is already fully filled in: CAT through its
        // first occurrence, OBR and WSE through the crossing words themselves.
        assertEquals(setOf("CAT", "OBR", "WSE"), board.incidentalWords(crossingWords))
        assertTrue(board.winsWith(crossingWords))
    }

    @Test fun winsWithStillRequiresCoverageWhenNoOccurrenceIsComplete() {
        // Without TRE, CAT's first occurrence is missing its T at (0,2) and its
        // second occurrence is untouched, so the board is not won.
        assertFalse(board.winsWith(setOf("COW", "ABS")))
        assertFalse("CAT" in board.incidentalWords(setOf("COW", "ABS")))
    }

    @Test fun winsWithCountsTracedDuplicateWordOnce() {
        // Tracing CAT once finds the word, wherever it was traced.
        assertTrue(board.winsWith(board.solutionWords))
        assertTrue(board.winsWith(setOf("CAT", "COW", "ABS", "TRE", "OBR", "WSE")))
    }
}
