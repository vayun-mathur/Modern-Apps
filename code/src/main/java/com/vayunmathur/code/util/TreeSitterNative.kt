// PACKAGE STRUCTURE EXCEPTION (JNI)
// This file stays in `util` on purpose: the Rust side binds the class by its
// fully-qualified name (Java_com_vayunmathur_code_util_TreeSitterNative_highlight
// in code/src/main/rust/src/lib.rs), so moving it would break the JNI linkage
// and silently drop tree-sitter highlighting to the regex fallback.
package com.vayunmathur.code.util

import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.log.NativeLoader

/** A tree-sitter capture kind, aligned 1:1 (by ordinal) with the Rust side's enum. */
enum class TsKind { KEYWORD, STRING, NUMBER, COMMENT, ANNOTATION, FUNCTION, TYPE, PROPERTY }

/** A highlighted span `[start, end)` (character offsets into the source) of a given [kind]. */
data class TsSpan(
    val start: Int,
    val end: Int,
    val kind: TsKind,
)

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
    private const val TAG = "TreeSitterNative"

    val isAvailable: Boolean = NativeLoader.load("code_ts", TAG)

    /**
     * Highlights [source] for [languageId] (see [languageIdFor]), returning packed
     * `(startByte, endByte, captureKindOrdinal)` triples, or null on failure / unsupported language.
     */
    external fun highlight(
        languageId: String,
        source: String,
    ): IntArray?

    private val kinds = TsKind.entries

    /** The Rust-side language id for [language], or null when tree-sitter has no grammar for it. */
    fun languageIdFor(language: Language): String? =
        when (language) {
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
    fun spans(
        text: String,
        language: Language,
    ): List<TsSpan>? {
        if (!isAvailable) return null
        val id = languageIdFor(language) ?: return null
        val packed =
            try {
                highlight(id, text)
            } catch (e: UnsatisfiedLinkError) {
                Log.error(TAG, "Native highlight symbol unavailable for $id", e)
                null
            } catch (e: IllegalStateException) {
                Log.error(TAG, "Native highlight state error for $id", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.error(TAG, "Native highlight argument error for $id", e)
                null
            } ?: return null
        return decodePackedSpans(text, packed)
    }

    /**
     * Converts packed `(startByte, endByte, kindOrdinal)` UTF-8 byte offsets from native
     * tree-sitter into Kotlin UTF-16 character-offset [TsSpan]s. Pure ASCII buffers take a
     * zero-allocation fast path where byte and char offsets coincide.
     */
    internal fun decodePackedSpans(
        text: String,
        packed: IntArray,
    ): List<TsSpan> {
        val byteToChar = utf8ByteToUtf16Map(text)
        val out = ArrayList<TsSpan>(packed.size / PACKED_SPAN_SIZE)
        var i = 0
        while (i + PACKED_SPAN_TAIL < packed.size) {
            val rawStart = packed[i]
            val rawEnd = packed[i + 1]
            val kindOrdinal = packed[i + 2]
            val kind = kinds.getOrNull(kindOrdinal)
            if (kind != null && rawEnd > rawStart && rawStart >= 0) {
                val start = mapByteOffset(rawStart, text.length, byteToChar)
                val end = mapByteOffset(rawEnd, text.length, byteToChar)
                if (end > start) out.add(TsSpan(start, end, kind))
            }
            i += PACKED_SPAN_SIZE
        }
        return out
    }

    private fun mapByteOffset(
        rawOffset: Int,
        textLength: Int,
        byteToChar: IntArray?,
    ): Int =
        if (byteToChar == null) {
            rawOffset.coerceAtMost(textLength)
        } else {
            byteToChar[rawOffset.coerceAtMost(byteToChar.lastIndex)]
        }

    /**
     * Builds a table mapping UTF-8 byte offset -> UTF-16 char index for [text], or returns null
     * when [text] is pure ASCII (where byte offset == char index).
     */
    private fun utf8ByteToUtf16Map(text: String): IntArray? {
        val utf8Len = measureUtf8LengthIfNonAscii(text)
        if (utf8Len < 0) return null
        return fillUtf8ToUtf16Map(text, utf8Len)
    }

    private fun measureUtf8LengthIfNonAscii(text: String): Int {
        var utf8Len = 0
        var hasNonAscii = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.code >= ASCII_LIMIT) hasNonAscii = true
            val span = utf8SpanFor(text, i)
            utf8Len += span.bytes
            i += span.chars
        }
        return if (hasNonAscii) utf8Len else -1
    }

    private fun fillUtf8ToUtf16Map(
        text: String,
        utf8Len: Int,
    ): IntArray {
        val map = IntArray(utf8Len + 1)
        var bytePos = 0
        var charPos = 0
        while (charPos < text.length) {
            val span = utf8SpanFor(text, charPos)
            for (b in 0 until span.bytes) map[bytePos + b] = charPos
            bytePos += span.bytes
            charPos += span.chars
        }
        map[utf8Len] = text.length
        return map
    }

    private fun utf8SpanFor(
        text: String,
        index: Int,
    ): Utf8Span {
        val c = text[index]
        return when {
            c.code < ASCII_LIMIT -> Utf8Span(bytes = 1, chars = 1)
            isSurrogatePairAt(text, index) -> Utf8Span(bytes = UTF8_BYTES_SURROGATE, chars = 2)
            c.code < UTF8_TWO_BYTE_LIMIT -> Utf8Span(bytes = 2, chars = 1)
            else -> Utf8Span(bytes = UTF8_BYTES_BMP_HIGH, chars = 1)
        }
    }

    private fun isSurrogatePairAt(
        text: String,
        index: Int,
    ): Boolean =
        Character.isHighSurrogate(text[index]) &&
            index + 1 < text.length &&
            Character.isLowSurrogate(text[index + 1])

    private data class Utf8Span(
        val bytes: Int,
        val chars: Int,
    )

    private const val PACKED_SPAN_SIZE = 3
    private const val PACKED_SPAN_TAIL = 2
    private const val ASCII_LIMIT = 0x80
    private const val UTF8_TWO_BYTE_LIMIT = 0x800
    private const val UTF8_BYTES_BMP_HIGH = 3
    private const val UTF8_BYTES_SURROGATE = 4
}
