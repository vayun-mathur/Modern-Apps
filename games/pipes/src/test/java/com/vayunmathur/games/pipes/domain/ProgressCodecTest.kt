package com.vayunmathur.games.pipes.domain

import com.vayunmathur.games.pipes.data.CellPos
import com.vayunmathur.games.pipes.data.EndpointPair
import com.vayunmathur.games.pipes.data.LevelData
import com.vayunmathur.games.pipes.data.computeAdjacency
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProgressCodecTest {
    private fun p(
        r: Int,
        c: Int,
    ) = CellPos(r, c)

    private val cells = buildSet { for (r in 0 until 5) for (c in 0 until 5) add(p(r, c)) }
    private val level =
        LevelData(
            "c",
            5,
            5,
            cells,
            computeAdjacency(cells),
            null,
            listOf(EndpointPair(0, listOf(p(0, 0), p(4, 0))), EndpointPair(3, listOf(p(2, 0), p(2, 4)))),
            setOf(p(2, 2)),
            2,
        )

    private fun state(
        paths: Map<Int, List<CellPos>>,
        prior: Map<CellPos, Int> = emptyMap(),
    ) = BoardState(paths, BoardEdits.owners(level, paths, prior))

    @Test fun roundTripKeepsBoardHistoryAndBridgeOwner() {
        val blue = listOf(p(2, 4), p(2, 3), p(2, 2), p(2, 1))
        val red = listOf(p(0, 0), p(0, 1), p(0, 2), p(1, 2), p(2, 2), p(3, 2))
        // Red drawn second, but red owns the bridge here: the saved owner must win over the default.
        val board = state(mapOf(3 to blue, 0 to red), prior = mapOf(p(2, 2) to 0))
        val progress = SavedProgress(board, listOf(BoardState(), state(mapOf(3 to blue))))
        val decoded = ProgressCodec.decode(ProgressCodec.encode(progress), level)
        assertEquals(progress, decoded)
        assertEquals(0, decoded!!.state.cellOwner[p(2, 2)])
    }

    @Test fun emptyProgressRoundTrips() {
        val empty = SavedProgress(BoardState(), emptyList())
        assertEquals(empty, ProgressCodec.decode(ProgressCodec.encode(empty), level))
    }

    @Test fun overlappingLinesOutsideABridgeAreDropped() {
        // 3x4: red (0,0)-(0,3) on top, blue (2,0)-(2,3) below, no bridges. Both lines
        // below join their dots and together cover all 12 cells, but they share (1,1)
        // and (1,2) — impossible in play, where drawing into a line cuts it. Restored
        // unchecked, the board satisfied isSolved (owners counted 12, both pairs joined).
        val cells34 = buildSet { for (r in 0 until 3) for (c in 0 until 4) add(p(r, c)) }
        val level34 =
            LevelData(
                "o",
                3,
                4,
                cells34,
                computeAdjacency(cells34),
                null,
                listOf(EndpointPair(0, listOf(p(0, 0), p(0, 3))), EndpointPair(1, listOf(p(2, 0), p(2, 3)))),
                emptySet(),
                2,
            )
        val red = listOf(p(0, 0), p(0, 1), p(1, 1), p(1, 2), p(0, 2), p(0, 3))
        val blue = listOf(p(2, 0), p(1, 0), p(1, 1), p(2, 1), p(2, 2), p(1, 2), p(1, 3), p(2, 3))
        val paths = mapOf(0 to red, 1 to blue)
        assertTrue(BoardStatus.isSolved(level34, BoardState(paths, BoardEdits.owners(level34, paths))))
        val json =
            """{"v":1,"s":{"p":{"0":[0,0,0,1,1,1,1,2,0,2,0,3],""" +
                """"1":[2,0,1,0,1,1,2,1,2,2,1,2,1,3,2,3]},"o":{}},"h":[]}"""
        assertNull(ProgressCodec.decode(json, level34))
        // The same overlap inside the saved history is dropped too.
        val inHistory =
            """{"v":1,"s":{"p":{},"o":{}},"h":[{"p":{"0":[0,0,0,1,1,1,1,2,0,2,0,3],""" +
                """"1":[2,0,1,0,1,1,2,1,2,2,1,2,1,3,2,3]},"o":{}}]}"""
        assertNull(ProgressCodec.decode(inHistory, level34))
    }

    @Test fun aLineCorneringOnABridgeIsDropped() {
        // 3x4, bridge at (1,1). Colour 0 runs (0,1) down through the bridge and out
        // east to (1,3): a corner on the crossing, which StrokeRules forbids in play
        // (a pipe may only run straight through a bridge). Colours 1 and 2 fill the
        // rest, so every pair is joined and all 12 cells are covered — restored
        // unchecked, the board satisfied isSolved despite being undrawable.
        val cells34 = buildSet { for (r in 0 until 3) for (c in 0 until 4) add(p(r, c)) }
        val bridged =
            LevelData(
                "bridge-corner",
                3,
                4,
                cells34,
                computeAdjacency(cells34),
                null,
                listOf(
                    EndpointPair(0, listOf(p(0, 1), p(1, 3))),
                    EndpointPair(1, listOf(p(0, 0), p(2, 3))),
                    EndpointPair(2, listOf(p(0, 2), p(0, 3))),
                ),
                setOf(p(1, 1)),
                3,
            )
        assertFalse(StrokeRules.isValidStep(bridged, 0, listOf(p(0, 1), p(1, 1)), p(1, 2)))
        val paths =
            mapOf(
                0 to listOf(p(0, 1), p(1, 1), p(1, 2), p(1, 3)),
                1 to listOf(p(0, 0), p(1, 0), p(2, 0), p(2, 1), p(2, 2), p(2, 3)),
                2 to listOf(p(0, 2), p(0, 3)),
            )
        assertTrue(BoardStatus.isSolved(bridged, BoardState(paths, BoardEdits.owners(bridged, paths))))
        val json =
            """{"v":1,"s":{"p":{"0":[0,1,1,1,1,2,1,3],""" +
                """"1":[0,0,1,0,2,0,2,1,2,2,2,3],"2":[0,2,0,3]},"o":{}},"h":[]}"""
        assertNull(ProgressCodec.decode(json, bridged))
    }

    @Test fun progressThatDoesNotFitTheLevelIsDropped() {
        fun json(
            path: String,
            color: Int = 0,
        ) = """{"v":1,"s":{"p":{"$color":[$path]},"o":{}},"h":[]}"""
        assertEquals(listOf(p(0, 0), p(0, 1)), ProgressCodec.decode(json("0,0,0,1"), level)!!.state.paths[0])
        assertNull(ProgressCodec.decode(json("0,0,0,9"), level)) // off the board
        assertNull(ProgressCodec.decode(json("0,0,0,2"), level)) // not a step
        assertNull(ProgressCodec.decode(json("0,0,0,1,0,0"), level)) // revisits a cell
        assertNull(ProgressCodec.decode(json("0,0"), level)) // too short
        assertNull(ProgressCodec.decode(json("0,0,0,1", color = 7), level)) // unknown colour
        assertNull(ProgressCodec.decode(json("1,0,2,0"), level)) // onto another colour's dot
        assertNull(ProgressCodec.decode(json("0,0,0"), level)) // odd coordinate count
        assertNull(ProgressCodec.decode("not json", level))
        assertNull(ProgressCodec.decode("""{"v":2,"s":{"p":{}},"h":[]}""", level))
    }
}
