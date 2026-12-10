package com.vayunmathur.code.util

import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputConnection
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.code.data.FileFiles
import com.vayunmathur.code.domain.computeDiagnostics
import com.vayunmathur.code.domain.formatJson
import com.vayunmathur.code.domain.markdownToHtml
import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.openFile
import com.vayunmathur.code.platform.openFolder
import com.vayunmathur.code.ui.handleEditorKey
import com.vayunmathur.code.ui.jsRunnerHtml
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class CodeBugfixRegressionTest {

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile()

    private fun awaitCondition(desc: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(25)
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            if (cond()) return
        }
        throw AssertionError("timed out waiting for: $desc")
    }

    @Test
    fun treeSitterDecodesUtf8ByteOffsetsToExactUtf16CharIndices() {
        // "é" is 2 UTF-8 bytes (1 UTF-16 char), "😀" is 4 UTF-8 bytes (2 UTF-16 chars).
        val src = "let s = \"é😀\"; let n = 1;"
        // Packed UTF-8 byte spans matching Rust tree-sitter output:
        // "é😀" is bytes 8..16 (UTF-16 chars 8..13), "1" is bytes 26..27 (UTF-16 chars 23..24).
        val packed = intArrayOf(
            0, 3, TsKind.KEYWORD.ordinal,
            8, 16, TsKind.STRING.ordinal,
            26, 27, TsKind.NUMBER.ordinal,
        )
        val spans = TreeSitterNative.decodePackedSpans(src, packed)
        assertEquals(3, spans.size)
        assertEquals("let", src.substring(spans[0].start, spans[0].end))
        assertEquals("\"é😀\"", src.substring(spans[1].start, spans[1].end))
        assertEquals("1", src.substring(spans[2].start, spans[2].end))
    }

    @Test
    fun fileFilesRejectsPathTraversalAndOverwriteOnRename() {
        val dir = tempDir("code-sec-")
        try {
            assertNull(FileFiles.createFile(dir, "../escape.txt"))
            assertNull(FileFiles.createFile(dir, "/tmp/abs-escape.txt"))
            assertNull(FileFiles.createDirectory(dir, "../escape-dir"))
            assertFalse(File(dir.parentFile, "escape.txt").exists())

            val a = File(dir, "a.txt").apply { writeText("keep-a") }
            val b = File(dir, "b.txt").apply { writeText("keep-b") }
            assertNull(FileFiles.rename(a, "../escape.txt"))
            assertNull(FileFiles.rename(a, "sub/a.txt"))
            assertNull(FileFiles.rename(a, "b.txt"))
            assertEquals("keep-b", b.readText())
            assertTrue(a.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun projectSearchTerminatesCleanlyOnDirectorySymlinkCycle() {
        val dir = tempDir("code-symlink-")
        try {
            File(dir, "Main.kt").writeText("fun findMe() = 42\n")
            val sub = File(dir, "sub").apply { mkdir() }
            Files.createSymbolicLink(File(sub, "loop").toPath(), dir.toPath())

            val app = ApplicationProvider.getApplicationContext<Application>()
            val vm = EditorViewModel(app)
            vm.openFolder(dir)
            awaitCondition("rootDir loaded") { vm.rootDir != null }

            vm.actions.searchProject("noSuchTokenAnywhere", caseSensitive = true, useRegex = false)
            awaitCondition("search finishes on symlink cycle") { !vm.isSearching }
            assertFalse(vm.isSearching, "Search must terminate instead of hanging on symlink cycle")

            vm.actions.searchProject("findMe", caseSensitive = true, useRegex = false)
            awaitCondition("search finds match") { !vm.isSearching && vm.searchResults.isNotEmpty() }
            assertEquals(1, vm.searchResults.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun replaceAllIgnoresOutOfBoundsMatchesWithoutCrashing() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = EditorViewModel(app)
        val dir = tempDir("code-rep-")
        try {
            val f = File(dir, "a.kt").apply { writeText("abc") }
            vm.openFile(f)
            awaitCondition("tab opened") { vm.tabs.isNotEmpty() }
            // Stale out-of-range match must not throw StringIndexOutOfBoundsException.
            vm.actions.replaceAll(listOf(0..0, 10..20), "X")
            assertEquals("Xbc", vm.currentTab?.value?.text)
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun multiCaretBackspaceWithCaretAtZeroDoesNotOverShiftOtherCarets() {
        var emitted: TextFieldValue? = null
        var extras = listOf(5)
        val handled = handleEditorKey(
            event = ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)),
            value = TextFieldValue("abcdef", TextRange(0)),
            tabWidth = 4,
            extraCarets = extras,
            setExtraCarets = { extras = it },
            emit = { emitted = it },
            move = {},
            onSave = {},
            onComment = {},
            foldAll = {},
            unfoldAll = {},
            toggleFoldAtCaret = {},
        )
        assertTrue(handled)
        assertEquals("abcdf", emitted?.text)
        assertEquals(TextRange(0), emitted?.selection)
        assertEquals(listOf(4), extras)
    }

    @Test
    fun inputConnectionHandlesNegativeLengthsAndOutOfBoundsSelection() {
        val nodeClass = Class.forName("com.vayunmathur.code.ui.CodeEditorInputNode")
        val ctor = nodeClass.getDeclaredConstructor(
            Boolean::class.javaPrimitiveType,
            TextFieldValue::class.java,
            Function1::class.java,
            Function1::class.java,
        ).apply { isAccessible = true }
        val emitted = mutableListOf<TextFieldValue>()
        val node = ctor.newInstance(
            true,
            TextFieldValue("abc", TextRange(2)),
            { v: TextFieldValue -> emitted.add(v) },
            { _: TextRange? -> },
        )
        val connClass = Class.forName("com.vayunmathur.code.ui.CodeEditorInputNode\$CodeInputConnection")
        val conn = connClass.getDeclaredConstructor(nodeClass, View::class.java)
            .apply { isAccessible = true }
            .newInstance(node, View(ApplicationProvider.getApplicationContext())) as InputConnection

        assertEquals("", conn.getTextBeforeCursor(-5, 0).toString())
        assertEquals("", conn.getTextAfterCursor(-5, 0).toString())
        assertTrue(conn.deleteSurroundingText(-3, -2))
        assertEquals("abc", emitted.last().text)
    }

    @Test
    fun formatJsonRejectsMismatchedBrackets() {
        assertNull(formatJson("{]"))
        assertNull(formatJson("[}"))
        assertNull(formatJson("{\"a\": [1}"))
    }

    @Test
    fun diagnosticsTracksLineNumbersAcrossEscapedNewlineInString() {
        val code = "val s = \"a\\\nb\"\nval x = )\n"
        val diags = computeDiagnostics(code, Language.KOTLIN)
        val unmatched = diags.first { it.message.contains("Unmatched") }
        assertEquals(2, unmatched.line)
    }

    @Test
    fun markdownSanitizesUnsafeLinkSchemesAndQuotes() {
        val xss = markdownToHtml("[click](javascript:alert(1))")
        assertFalse(xss.contains("javascript:"))
        val attrBreak = markdownToHtml("[click](https://example.com\" onclick=\"alert(1))")
        assertTrue(attrBreak.contains("&quot;"))
        assertFalse(attrBreak.contains("\" onclick="))
    }

    @Test
    fun jsRunnerHtmlEscapesClosingScriptTag() {
        val html = jsRunnerHtml("console.log('</script><img src=x onerror=alert(1)>');")
        assertFalse(html.contains("'</script>"))
        assertTrue(html.contains("<\\/script"))
    }
}
