package com.vayunmathur.library.ml

/**
 * 0-indexed SentencePiece BPE token table parsed from Zipformer's `tokens.txt`.
 *
 * Mirrors `post::zipformer::TokenTable` in the Rust runtime: 500 active transducer tokens
 * (`0 until VOCAB_SIZE`) with `<blk>` at 0, `<sos/eos>` at 1, `<unk>` at 2, plus optional trailing
 * FST disambiguation entries (`#0`, `#1`). Decodes emitted token IDs by skipping blank (`0`),
 * replacing SentencePiece `▁` (U+2581) with ASCII space, and stripping leading whitespace.
 */
class TokenTable private constructor(
    private val pieces: List<String>,
) {
    /** Total lines parsed from `tokens.txt` (including trailing disambiguation markers). */
    val size: Int get() = pieces.size

    /** Active model vocabulary size (`0 until vocabSize`). */
    val vocabSize: Int get() = VOCAB_SIZE

    /** Raw piece for an active vocabulary token ID (`0 until VOCAB_SIZE`), or null out of range. */
    fun piece(tokenId: Int): String? =
        if (tokenId in 0 until VOCAB_SIZE) pieces[tokenId] else null

    /** Render one active token ID with U+2581 (`▁`) replaced by ASCII space, or null out of range. */
    fun renderPiece(tokenId: Int): String? =
        piece(tokenId)?.replace(SPIECE_UNDERLINE, ' ')

    /**
     * Decode emitted token IDs into text: skip [BLANK_ID] and out-of-vocab IDs, replace `▁` with
     * `' '`, concatenate, and strip leading whitespace.
     */
    fun decodeIds(tokenIds: IntArray): String {
        val sb = StringBuilder(tokenIds.size * 4)
        for (tid in tokenIds) {
            appendToken(sb, tid)
        }
        return sb.toString().trimStart()
    }

    /** Decode a list/iterable of emitted token IDs into text (see [decodeIds]). */
    fun decodeIds(tokenIds: Iterable<Int>): String {
        val sb = StringBuilder()
        for (tid in tokenIds) {
            appendToken(sb, tid)
        }
        return sb.toString().trimStart()
    }

    private fun appendToken(sb: StringBuilder, tokenId: Int) {
        if (tokenId == BLANK_ID || tokenId !in 0 until VOCAB_SIZE) return
        val raw = pieces[tokenId]
        for (ch in raw) {
            sb.append(if (ch == SPIECE_UNDERLINE) ' ' else ch)
        }
    }

    companion object {
        /** Active Zipformer transducer vocabulary size. */
        const val VOCAB_SIZE = 500

        /** RNN-T blank symbol (`<blk>`), never emitted into decoded text. */
        const val BLANK_ID = 0

        /** Start/end-of-sentence token ID (`<sos/eos>`). */
        const val SOS_EOS_ID = 1

        /** Unknown token ID (`<unk>`). */
        const val UNK_ID = 2

        /** SentencePiece word-boundary marker (`▁`). */
        const val SPIECE_UNDERLINE = '\u2581'

        /**
         * Parse `<piece> <id>` lines from `tokens.txt`. Returns null on malformed input,
         * non-contiguous IDs, missing special symbols, or fewer than [VOCAB_SIZE] entries.
         */
        fun parse(text: String): TokenTable? {
            val pieces = ArrayList<String>(VOCAB_SIZE + 4)
            for (raw in text.lineSequence()) {
                val line = raw.trimEnd('\r')
                if (line.isEmpty()) continue
                val sep = line.lastIndexOf(' ')
                if (sep <= 0 || sep == line.lastIndex) return null
                val id = line.substring(sep + 1).toIntOrNull() ?: return null
                if (id != pieces.size) return null
                pieces.add(line.substring(0, sep))
            }
            if (pieces.size < VOCAB_SIZE) return null
            if (pieces[BLANK_ID] != "<blk>") return null
            if (pieces[SOS_EOS_ID] != "<sos/eos>") return null
            if (pieces[UNK_ID] != "<unk>") return null
            return TokenTable(pieces)
        }
    }
}
