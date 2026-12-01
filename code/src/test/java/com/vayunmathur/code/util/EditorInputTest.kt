package com.vayunmathur.code.util

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import com.vayunmathur.code.platform.applyEditorInput
import com.vayunmathur.code.platform.deleteLine
import com.vayunmathur.code.platform.duplicateLine
import com.vayunmathur.code.platform.ensureFinalNewline
import com.vayunmathur.code.platform.findLineMatches
import com.vayunmathur.code.platform.lineStartOffset
import com.vayunmathur.code.platform.moveLineDown
import com.vayunmathur.code.platform.moveLineUp
import com.vayunmathur.code.platform.reindentPaste
import com.vayunmathur.code.platform.toggleLineComment
import com.vayunmathur.code.platform.trimTrailingWhitespace

/**
 * Unit tests for the pure editor helpers: smart input (indent carry, block-open, auto-close,
 * type-over), go-to-line offset math and the project-search line matcher.
 */
class EditorInputTest {

    private fun apply(
        old: TextFieldValue,
        new: TextFieldValue,
        indentUnit: String = "  ",
        autoIndent: Boolean = true,
        autoCloseBrackets: Boolean = true,
    ) = applyEditorInput(old, new, indentUnit, autoIndent, autoCloseBrackets)

    /** Runs every row, then fails once with all failing row labels. */
    private fun runRows(rows: List<Pair<String, () -> Unit>>) {
        val failures = mutableListOf<String>()
        for ((label, check) in rows) {
            try { check() } catch (e: AssertionError) { failures += "$label: ${e.message}" }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun applyEditorInputCases() = runRows(listOf(
        "newline carries leading whitespace" to { val r = apply(TextFieldValue("    foo", TextRange(7)), TextFieldValue("    foo\n", TextRange(8)))
            assertEquals("    foo\n    ", r.text); assertEquals(12, r.selection.start) },
        "newline between brackets opens indented block" to { val r = apply(TextFieldValue("{}", TextRange(1)), TextFieldValue("{\n}", TextRange(2)))
            assertEquals("{\n  \n}", r.text); assertEquals(4, r.selection.start) },
        "newline between brackets carries existing indent" to { val r = apply(TextFieldValue("    {}", TextRange(5)), TextFieldValue("    {\n}", TextRange(6)))
            assertEquals("    {\n      \n    }", r.text); assertEquals(12, r.selection.start) },
        "auto-close inserts matching bracket" to { val r = apply(TextFieldValue("", TextRange(0)), TextFieldValue("(", TextRange(1)))
            assertEquals("()", r.text); assertEquals(1, r.selection.start) },
        "auto-close inserts matching quote" to { val r = apply(TextFieldValue("", TextRange(0)), TextFieldValue("\"", TextRange(1)))
            assertEquals("\"\"", r.text); assertEquals(1, r.selection.start) },
        "typing closer over existing closer types over" to { val r = apply(TextFieldValue("()", TextRange(1)), TextFieldValue("())", TextRange(2)))
            assertEquals("()", r.text); assertEquals(2, r.selection.start) },
        "auto-close disabled leaves insertion untouched" to { val r = apply(TextFieldValue("", TextRange(0)), TextFieldValue("(", TextRange(1)), autoCloseBrackets = false)
            assertEquals("(", r.text); assertEquals(1, r.selection.start) },
        "auto-indent disabled leaves newline untouched" to { val r = apply(TextFieldValue("    foo", TextRange(7)), TextFieldValue("    foo\n", TextRange(8)), autoIndent = false)
            assertEquals("    foo\n", r.text); assertEquals(8, r.selection.start) },
        "multi-character change is returned unchanged" to { val r = apply(TextFieldValue("", TextRange(0)), TextFieldValue("abc", TextRange(3)))
            assertEquals("abc", r.text); assertEquals(3, r.selection.start) },
        "plain character is returned unchanged" to { val r = apply(TextFieldValue("a", TextRange(1)), TextFieldValue("ab", TextRange(2)))
            assertEquals("ab", r.text); assertEquals(2, r.selection.start) },
        "newline with no indent splits line at caret" to { val r = apply(TextFieldValue("foobar", TextRange(3)), TextFieldValue("foo\nbar", TextRange(4)))
            assertEquals("foo\nbar", r.text); assertEquals(4, r.selection.start) },
    ))

    @Test
    fun editThatIsNotAPlainInsertionAtTheCaretIsReturnedUnchanged() {
        // Same length delta as typing one character, but the surrounding text also changed, so
        // smart input must not treat it as an insertion of "(" and auto-close it.
        val old = TextFieldValue("foo", TextRange(3))
        val new = TextFieldValue("f(oo", TextRange(4))
        val result = apply(old, new)
        assertEquals("f(oo", result.text)
    }

    @Test
    fun lineStartOffsetCases() = runRows(listOf(
        "line 1 starts at 0" to { assertEquals(0, lineStartOffset("a\nbb\nccc", 1)) },
        "line 2 starts after first newline" to { assertEquals(2, lineStartOffset("a\nbb\nccc", 2)) },
        "line 3 starts after second newline" to { assertEquals(5, lineStartOffset("a\nbb\nccc", 3)) },
        "line past the end clamps to length" to { val text = "a\nbb\nccc"
            assertEquals(text.length, lineStartOffset(text, 99)) },
        "line 0 clamps to 0" to { assertEquals(0, lineStartOffset("a\nbb\nccc", 0)) },
        "negative line clamps to 0" to { assertEquals(0, lineStartOffset("a\nbb\nccc", -5)) },
    ))

    @Test
    fun findLineMatchesCases() = runRows(listOf(
        "literal is case-insensitive by default" to { val m = findLineMatches("Foo\nbar\nfoobar", "foo", caseSensitive = false, useRegex = false)
            assertEquals(listOf(1, 3), m.map { it.line }); assertEquals(listOf("Foo", "foobar"), m.map { it.preview }) },
        "literal respects case sensitivity" to { val m = findLineMatches("Foo\nfoo", "foo", caseSensitive = true, useRegex = false)
            assertEquals(listOf(2), m.map { it.line }) },
        "regex match" to { val m = findLineMatches("foo\nbar\nfoobar", "^foo", caseSensitive = true, useRegex = true)
            assertEquals(listOf(1, 3), m.map { it.line }) },
        "respects limit" to { val m = findLineMatches("foo\nfoo\nfoo", "foo", caseSensitive = false, useRegex = false, limit = 1)
            assertEquals(1, m.size) },
        "invalid regex yields nothing" to { val m = findLineMatches("foo(bar", "(", caseSensitive = false, useRegex = true)
            assertEquals(emptyList(), m.map { it.line }) },
    ))

    // ---- Line operations ----

    @Test
    fun lineOperationCases() = runRows(listOf(
        "duplicate line copies current line below" to { val r = duplicateLine(TextFieldValue("foo\nbar", TextRange(1)))
            assertEquals("foo\nfoo\nbar", r.text); assertEquals(5, r.selection.start) },
        "delete line removes current line and newline" to { val r = deleteLine(TextFieldValue("foo\nbar\nbaz", TextRange(5)))
            assertEquals("foo\nbaz", r.text); assertEquals(4, r.selection.start) },
        "delete line on last line drops preceding newline" to { val r = deleteLine(TextFieldValue("foo\nbar", TextRange(6)))
            assertEquals("foo", r.text); assertEquals(3, r.selection.start) },
        "move line up swaps with line above" to { val r = moveLineUp(TextFieldValue("foo\nbar\nbaz", TextRange(5)))
            assertEquals("bar\nfoo\nbaz", r.text); assertEquals(1, r.selection.start) },
        "move line up on first line is no-op" to { val r = moveLineUp(TextFieldValue("foo\nbar", TextRange(1)))
            assertEquals("foo\nbar", r.text); assertEquals(1, r.selection.start) },
        "move line down swaps with line below" to { val r = moveLineDown(TextFieldValue("foo\nbar\nbaz", TextRange(1)))
            assertEquals("bar\nfoo\nbaz", r.text); assertEquals(5, r.selection.start) },
        "move line down on last line is no-op" to { val r = moveLineDown(TextFieldValue("foo\nbar", TextRange(5)))
            assertEquals("foo\nbar", r.text); assertEquals(5, r.selection.start) },
    ))

    @Test
    fun lineOpsIgnoreLineAtExclusiveSelectionEnd() {
        // Selection [0, 4) covers "foo\n" only: no character of "bar" is selected, so
        // whole-line operations must act on "foo" alone, not drag "bar" along.
        val selected = TextFieldValue("foo\nbar", TextRange(0, 4))
        assertEquals("foo\nfoo\nbar", duplicateLine(selected).text)
        assertEquals("bar", deleteLine(selected).text)
        assertEquals("// foo\nbar", toggleLineComment(selected, "//").text)
        val moved = moveLineDown(TextFieldValue("foo\nbar\nbaz", TextRange(0, 4)))
        assertEquals("bar\nfoo\nbaz", moved.text)
    }

    @Test
    fun lineOpsCollapsedCaretAtLineStartStillActsOnThatLine() {
        // A collapsed caret at the start of "bar" does belong to "bar".
        val caret = TextFieldValue("foo\nbar", TextRange(4))
        assertEquals("foo\nbar\nbar", duplicateLine(caret).text)
    }

    // ---- Comment toggle ----

    @Test
    fun toggleCommentCases() = runRows(listOf(
        "adds prefix with space" to { assertEquals("// foo", toggleLineComment(TextFieldValue("foo", TextRange(0)), "//").text) },
        "removes prefix and space" to { assertEquals("foo", toggleLineComment(TextFieldValue("// foo", TextRange(0)), "//").text) },
        "preserves indent" to { assertEquals("    // foo", toggleLineComment(TextFieldValue("    foo", TextRange(4)), "//").text) },
        "across multiple lines" to { assertEquals("# foo\n# bar", toggleLineComment(TextFieldValue("foo\nbar", TextRange(0, 7)), "#").text) },
        "uncomments when all commented" to { assertEquals("foo\nbar", toggleLineComment(TextFieldValue("# foo\n# bar", TextRange(0, 11)), "#").text) },
        "leaves blank lines alone" to { assertEquals("// foo\n\n// bar", toggleLineComment(TextFieldValue("foo\n\nbar", TextRange(0, 8)), "//").text) },
    ))

    // ---- Paste re-indentation ----

    @Test
    fun pasteCases() = runRows(listOf(
        // Caret sits after 4 spaces of indentation; the pasted block is de-dented then re-based.
        "reindents block onto caret indent" to { assertEquals("    if (x) {\n        y()\n    }", reindentPaste("    ", 4, "if (x) {\n    y()\n}").text) },
        "strips common leading indent" to { assertEquals("a\n  b", reindentPaste("", 0, "    a\n      b").text) },
        // Blank middle line keeps its own whitespace (only non-blank lines
        // re-base); later lines pick up the caret indent.
        "keeps blank lines blank" to { assertEquals("  a\n  \n    b", reindentPaste("  ", 2, "a\n\n  b").text) },
        "blank lines become empty" to { assertEquals("a\n\nb", reindentPaste("", 0, "a\n\nb").text) },
    ))

    @Test
    fun pasteThroughApplyEditorInputReindents() {
        val old = TextFieldValue("    ", TextRange(4))
        val new = TextFieldValue("    a\n    b", TextRange(11))
        val result = applyEditorInput(old, new, "  ", autoIndent = true, autoCloseBrackets = true)
        // Base indent "    " is re-applied to the second line (its own indent is common-stripped to 0).
        assertEquals("    a\n        b", result.text)
    }

    @Test
    fun newlineWithNoIndentInsertsNewline() {
        val old = TextFieldValue("foo", TextRange(3))
        val new = TextFieldValue("foo\n", TextRange(4))
        val result = apply(old, new)
        // No indent to carry and no bracket pair: the newline the user typed
        // must survive (previously it was dropped, so Enter did nothing).
        assertEquals("foo\n", result.text)
        assertEquals(4, result.selection.start)
    }

    // ---- Save transforms ----

    @Test
    fun saveTransformCases() = runRows(listOf(
        "trim removes line-end spaces" to { assertEquals("a\nb", trimTrailingWhitespace("a  \nb\t")) },
        "trim keeps interior and newlines" to { assertEquals("a b\n\n", trimTrailingWhitespace("a b \n \n")) },
        "ensure final newline adds when missing" to { assertEquals("a\n", ensureFinalNewline("a")) },
        "ensure final newline no-op when present" to { assertEquals("a\n", ensureFinalNewline("a\n")) },
        "ensure final newline no-op when empty" to { assertEquals("", ensureFinalNewline("")) },
    ))
}
