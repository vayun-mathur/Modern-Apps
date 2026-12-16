package com.vayunmathur.library.ml

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ZipformerTokenTableTest {
    private fun syntheticTokensText(): String =
        buildString {
            append("<blk> 0\n<sos/eos> 1\n<unk> 2\n")
            for (i in 3 until TokenTable.VOCAB_SIZE) {
                append("\u2581T$i $i\n")
            }
            append("#0 500\n#1 501\n")
        }

    @Test
    fun `parses valid table, skips blanks, and replaces sentencepiece underline with space`() {
        val table = TokenTable.parse(syntheticTokensText())
        assertNotNull(table)
        assertEquals(502, table.size)
        assertEquals(TokenTable.VOCAB_SIZE, table.vocabSize)
        assertEquals(" T3", table.renderPiece(3))
        assertNull(table.piece(500))
        assertNull(table.piece(-1))
        assertEquals("T3 T4", table.decodeIds(intArrayOf(TokenTable.BLANK_ID, 3, TokenTable.BLANK_ID, 4)))
        assertEquals("T3 T4", table.decodeIds(listOf(0, 3, 500, 4, -1)))
    }

    @Test
    fun `rejects truncated, non-contiguous, or mislabelled token tables`() {
        assertNull(TokenTable.parse("<blk> 0\n<sos/eos> 1\n<unk> 2\n"))
        assertNull(TokenTable.parse(syntheticTokensText().replace("#0 500", "#0 505")))
        assertNull(TokenTable.parse(syntheticTokensText().replace("<blk> 0", "<blank> 0")))
        assertNull(TokenTable.parse(syntheticTokensText().replace("<unk> 2", "<oov> 2")))
    }

    @Test
    fun `real tokens file decodes test_0 wav tokens verbatim`() {
        val file = File("/tmp/rewind-models/tokens.txt")
        if (!file.isFile) return
        val table = TokenTable.parse(file.readText())
        assertNotNull(table)
        assertEquals(502, table.size)
        val wantIds =
            "266,54,36,31,385,38,20,58,4,224,58,150,129,17,21,3,148,417,176,22," +
                "26,7,153,4,35,371,124,12,34,371,23,83,9,4,51,89,228,25,131,3"
        assertEquals(
            "AFTER EARLY NIGHTFALL THE YELLOW LAMPS WOULD LIGHT UP HERE AND THERE " +
                "THE SQUALID QUARTER OF THE BRAFFLELS",
            table.decodeIds(wantIds.split(',').map(String::toInt).toIntArray()),
        )
    }
}
