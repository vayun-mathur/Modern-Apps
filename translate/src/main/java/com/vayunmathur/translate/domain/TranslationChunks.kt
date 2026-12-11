package com.vayunmathur.translate.domain

/*
 * Splitting long input for the on-device NLLB engine, and translating the
 * pieces without ever losing one silently.
 *
 * The native decoder is capped at 128 steps per call (the first step is the
 * forced target-language token, so at most 127 tokens of translation come
 * back), and hitting that cap returns the partial translation as a success:
 * nothing in the result says the tail was dropped. The engine's handle
 * therefore requires long text to be split into sentences first. Until this
 * existed the app passed whole paragraphs in one call, so any translation
 * longer than the cap came back silently truncated — and was then displayed
 * and saved to history as if it were complete.
 *
 * [MAX_TRANSLATION_CHUNK_CHARS] is the character budget that keeps one chunk
 * under the token cap: in the densest scripts the tokenizer emits roughly
 * one token per character, so 100 source characters leave headroom under
 * 127 output tokens even when a translation expands somewhat. It is a
 * conservative bound, not an exact token count — the tokenizer lives behind
 * the native handle and cannot be counted from here.
 */

/** Character budget for one engine call. See the file doc for the reasoning. */
const val MAX_TRANSLATION_CHUNK_CHARS = 100

private val SENTENCE_END = setOf('.', '!', '?', '…')
private val CJK_SENTENCE_END = setOf('。', '！', '？')

/**
 * Splits [text] into chunks of at most [maxChars] characters, in order, with
 * no text lost, duplicated, or reordered: joining the result with single
 * spaces reproduces [text] up to whitespace normalisation.
 *
 * Breaks prefer sentence boundaries, then word boundaries. A single word
 * (or a run of a spaceless script) longer than [maxChars] is cut at
 * [maxChars] — the only case that can break inside a word, and unavoidable
 * without a tokenizer. Blank input yields no chunks.
 */
fun splitTranslationChunks(
    text: String,
    maxChars: Int = MAX_TRANSLATION_CHUNK_CHARS,
): List<String> {
    require(maxChars > 0) { "maxChars must be positive" }
    val units = splitSentences(text).flatMap { sentence -> splitLongSentence(sentence, maxChars) }
    val chunks = mutableListOf<String>()
    val current = StringBuilder()
    for (unit in units) {
        val separator = if (current.isEmpty()) 0 else 1
        if (current.length + separator + unit.length > maxChars) {
            chunks += current.toString()
            current.clear()
        }
        if (current.isNotEmpty()) current.append(' ')
        current.append(unit)
    }
    if (current.isNotEmpty()) chunks += current.toString()
    return chunks
}

/**
 * Translates [text] chunk by chunk via [translateOne] and joins the results
 * with single spaces, preserving the input order.
 *
 * Fail-closed, like the engine contract: if any chunk fails (null), the
 * whole translation fails rather than returning a text with a hole in the
 * middle. A chunk that translates to blank (it held nothing the tokenizer
 * maps to text) contributes nothing. Returns "" only for blank input; a
 * non-blank input whose every chunk came back blank returns null.
 */
fun translateInChunks(
    text: String,
    maxChars: Int = MAX_TRANSLATION_CHUNK_CHARS,
    translateOne: (String) -> String?,
): String? {
    val chunks = splitTranslationChunks(text, maxChars)
    if (chunks.isEmpty()) return ""
    val parts = mutableListOf<String>()
    for (chunk in chunks) {
        val part = translateOne(chunk) ?: return null
        if (part.isNotBlank()) parts += part.trim()
    }
    return parts.joinToString(" ").ifBlank { null }
}

/** Whole sentences from [text], terminators kept, surrounding whitespace dropped. */
private fun splitSentences(text: String): List<String> {
    val sentences = mutableListOf<String>()
    var start = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\n' || c == '\r') {
            addSentence(sentences, text, start, i)
            i = skipWhitespace(text, i + 1)
            start = i
        } else if (isSentenceBoundary(text, i, start)) {
            val end = advancePastTerminators(text, i + 1)
            addSentence(sentences, text, start, end)
            i = skipWhitespace(text, end)
            start = i
        } else {
            i++
        }
    }
    addSentence(sentences, text, start, text.length)
    return sentences
}

private fun isDecimalDot(
    text: String,
    index: Int,
    start: Int,
): Boolean {
    if (text[index] != '.' || index <= start || index + 1 >= text.length) return false
    return text[index - 1].isDigit() && text[index + 1].isDigit()
}

private fun isSentenceBoundary(
    text: String,
    index: Int,
    start: Int,
): Boolean {
    val c = text[index]
    if (c in CJK_SENTENCE_END) return true
    if (c !in SENTENCE_END || isDecimalDot(text, index, start)) return false
    val next = text.getOrNull(index + 1)
    return next == null || next.isWhitespace()
}

private fun advancePastTerminators(
    text: String,
    from: Int,
): Int {
    var end = from
    while (end < text.length && text[end] in SENTENCE_END) end++
    return end
}

private fun skipWhitespace(
    text: String,
    from: Int,
): Int {
    var i = from
    while (i < text.length && text[i].isWhitespace()) i++
    return i
}

private fun addSentence(
    out: MutableList<String>,
    text: String,
    from: Int,
    to: Int,
) {
    val sentence = text.substring(from, to).trim()
    if (sentence.isNotEmpty()) out += sentence
}

/**
 * Cuts one over-long [sentence] into pieces of at most [maxChars], preferring
 * the last word boundary inside the budget. Only a piece with no whitespace
 * in the budget at all is cut mid-word at the budget.
 */
private fun splitLongSentence(
    sentence: String,
    maxChars: Int,
): List<String> {
    if (sentence.length <= maxChars) return listOf(sentence)
    val pieces = mutableListOf<String>()
    var rest = sentence
    while (rest.length > maxChars) {
        val window = rest.substring(0, maxChars)
        var cut = window.lastIndexOf(' ').takeIf { it > 0 } ?: maxChars
        if (cut == maxChars && cut > 1 && rest[cut - 1].isHighSurrogate()) {
            cut -= 1
        }
        val piece = rest.substring(0, cut).trim()
        if (piece.isNotEmpty()) pieces += piece
        rest = rest.substring(cut).trimStart()
    }
    if (rest.isNotEmpty()) pieces += rest
    return pieces
}
