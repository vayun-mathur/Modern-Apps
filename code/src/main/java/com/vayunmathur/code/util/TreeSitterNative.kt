package com.vayunmathur.code.util

import com.vayunmathur.library.log.NativeLoader

// PACKAGE STRUCTURE EXCEPTION (JNI)
// This file stays in `util` on purpose: the Rust side binds the class by its
// fully-qualified name (Java_com_vayunmathur_code_util_TreeSitterNative_highlight
// in code/src/main/rust/src/lib.rs), so moving it would break the JNI linkage
// and silently drop tree-sitter highlighting to the regex fallback.

import com.vayunmathur.code.domain.syntax.Language

/** A tree-sitter capture kind, aligned 1:1 (by ordinal) with the Rust side's enum. */
enum class TsKind { KEYWORD, STRING, NUMBER, COMMENT, ANNOTATION, FUNCTION, TYPE, PROPERTY }

/** A highlighted span `[start, end)` (character offsets into the source) of a given [kind]. */
data class TsSpan(val start: Int, val end: Int, val kind: TsKind)

/**
 * JNI bridge to the native tree-sitter highlighter (`libcode_ts.so`, built from
 * `code/src/main/rust/`). Loads the library once; [isAvailable] is false when the native lib is
 * missing for the current ABI (e.g. the reproducible `.so` was not built), so callers fall back to
 * the regex tokenizer instead of crashing. This mirrors the `PdfNative` graceful-degradation pattern.
 *
 * [highlight] is blocking (it parses the whole file), so callers must run it off the main thread and
 * cache the result — see `rememberTreeSitterSpans` in the editors.
 */
object TreeSitterNative {

    val isAvailable: Boolean = NativeLoader.load("code_ts", "TreeSitterNative")

    /**
     * Highlights [source] for [languageId] (see [languageIdFor]), returning packed
     * `(startByte, endByte, captureKindOrdinal)` triples, or null on failure / unsupported language.
     */
    external fun highlight(languageId: String, source: String): IntArray?

    private val kinds = TsKind.entries

    /** The Rust-side language id for [language], or null when tree-sitter has no grammar for it. */
    fun languageIdFor(language: Language): String? = when (language) {
        Language.KOTLIN -> "kotlin"
        Language.JAVA -> "java"
        Language.JAVASCRIPT -> "javascript"
        Language.TYPESCRIPT -> "typescript"
        Language.PYTHON -> "python"
        Language.RUST -> "rust"
        Language.GO -> "go"
        Language.JSON -> "json"
        Language.C -> "c"
        Language.CPP -> "cpp"
        else -> null
    }

    /**
     * Structure-aware spans for [text] in [language], or null when tree-sitter is unavailable, the
     * language is unsupported, or the native call fails — signalling the caller to use the regex path.
     */
    fun spans(text: String, language: Language): List<TsSpan>? {
        if (!isAvailable) return null
        val id = languageIdFor(language) ?: return null
        val packed = runCatching { highlight(id, text) }.getOrNull() ?: return null
        return decodePackedSpans(text, packed)
    }

    /**
     * Converts packed `(startByte, endByte, kindOrdinal)` UTF-8 byte offsets from native
     * tree-sitter into Kotlin UTF-16 character-offset [TsSpan]s. Pure ASCII buffers take a
     * zero-allocation fast path where byte and char offsets coincide.
     */
    internal fun decodePackedSpans(text: String, packed: IntArray): List<TsSpan> {
        val byteToChar = utf8ByteToUtf16Map(text)
        val out = ArrayList<TsSpan>(packed.size / PACKED_SPAN_SIZE)
        var i = 0
        while (i + PACKED_SPAN_TAIL < packed.size) {
            val rawStart = packed[i]
            val rawEnd = packed[i + 1]
            val kindOrdinal = packed[i + 2]
            val kind = kinds.getOrNull(kindOrdinal)
            if (kind != null && rawEnd > rawStart && rawStart >= 0) {
                val start = if (byteToChar == null) {
                    rawStart.coerceAtMost(text.length)
                } else {
                    byteToChar[rawStart.coerceAtMost(byteToChar.lastIndex)]
                }
                val end = if (byteToChar == null) {
                    rawEnd.coerceAtMost(text.length)
                } else {
                    byteToChar[rawEnd.coerceAtMost(byteToChar.lastIndex)]
                }
                if (end > start) out.add(TsSpan(start, end, kind))
            }
            i += PACKED_SPAN_SIZE
        }
        return out
    }

    /**
     * Builds a table mapping UTF-8 byte offset -> UTF-16 char index for [text], or returns null
     * when [text] is pure ASCII (where byte offset == char index).
     */
    private fun utf8ByteToUtf16Map(text: String): IntArray? {
        var utf8Len = 0
        var hasNonAscii = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.code < ASCII_LIMIT) {
                utf8Len += 1
                i += 1
            } else {
                hasNonAscii = true
                if (Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) {
                    utf8Len += UTF8_BYTES_SURROGATE
                    i += 2
                } else if (c.code < UTF8_TWO_BYTE_LIMIT) {
                    utf8Len += 2
                    i += 1
                } else {
                    utf8Len += UTF8_BYTES_BMP_HIGH
                    i += 1
                }
            }
        }
        if (!hasNonAscii) return null
        val map = IntArray(utf8Len + 1)
        var bytePos = 0
        var charPos = 0
        while (charPos < text.length) {
            val c = text[charPos]
            val byteSpan: Int
            val charSpan: Int
            when {
                c.code < ASCII_LIMIT -> {
                    byteSpan = 1; charSpan = 1
                }
                Character.isHighSurrogate(c) &&
                    charPos + 1 < text.length &&
                    Character.isLowSurrogate(text[charPos + 1]) -> {
                    byteSpan = UTF8_BYTES_SURROGATE; charSpan = 2
                }
                c.code < UTF8_TWO_BYTE_LIMIT -> {
                    byteSpan = 2; charSpan = 1
                }
                else -> {
                    byteSpan = UTF8_BYTES_BMP_HIGH; charSpan = 1
                }
            }
            for (b in 0 until byteSpan) map[bytePos + b] = charPos
            bytePos += byteSpan
            charPos += charSpan
        }
        map[utf8Len] = text.length
        return map
    }

    private const val PACKED_SPAN_SIZE = 3
    private const val PACKED_SPAN_TAIL = 2
    private const val ASCII_LIMIT = 0x80
    private const val UTF8_TWO_BYTE_LIMIT = 0x800
    private const val UTF8_BYTES_BMP_HIGH = 3
    private const val UTF8_BYTES_SURROGATE = 4
}
