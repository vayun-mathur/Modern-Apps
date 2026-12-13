package com.vayunmathur.code.util

import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.code.data.EditorPrefs
import com.vayunmathur.code.data.FakeTokenSealer
import com.vayunmathur.code.data.readInitialSnapshot
import com.vayunmathur.code.domain.UserSnippet
import com.vayunmathur.code.domain.syntax.EditorThemes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Robolectric tests for [EditorPrefs] DataStore round-trips (defaults, setters, clears). */
@RunWith(RobolectricTestRunner::class)
class EditorPrefsTest {
    @AfterTest
    fun resetTestSeams() {
        EditorPrefs.onDataReadForTest = null
        EditorPrefs.sealerForTest = null
    }

    private fun prefs(): EditorPrefs {
        // Robolectric has no AndroidKeyStore; seal with the fake (contract-identical) sealer.
        EditorPrefs.sealerForTest = FakeTokenSealer()
        return EditorPrefs(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun defaults() = runTest {
        val p = prefs()
        assertNull(p.folderPath.first())
        assertEquals(false, p.softWrap.first())
        assertEquals(EditorPrefs.DEFAULT_FONT_SIZE, p.fontSize.first())
        assertEquals(EditorPrefs.DEFAULT_TAB_WIDTH, p.tabWidth.first())
        // Note: theme/git-credential values may persist from other tests sharing the
        // Robolectric application DataStore file, so only stateless/shape defaults here.
        assertEquals(true, p.autoIndent.first())
        assertEquals(true, p.autoCloseBrackets.first())
        assertEquals(false, p.autoSave.first())
        assertEquals(false, p.trimTrailingOnSave.first())
        assertEquals(false, p.finalNewlineOnSave.first())
        assertEquals(false, p.experimentalEditor.first())
        assertEquals(false, p.showWhitespace.first())
        assertEquals(false, p.showIndentGuides.first())
        assertEquals(false, p.showMinimap.first())
        assertTrue(p.sessionPaths.first().isEmpty())
        assertNull(p.sessionCurrent.first())
        assertTrue(p.recentFiles.first().isEmpty())
        assertTrue(p.userSnippets.first().isEmpty())
        assertTrue(p.foldState.first().isEmpty())
    }

    @Test
    fun folderPathSetAndClear() = runTest {
        val p = prefs()
        p.setFolderPath("/proj")
        assertEquals("/proj", p.folderPath.first())
        p.clearFolderPath()
        assertNull(p.folderPath.first())
    }

    @Test
    fun editorTogglesRoundTrip() = runTest {
        val p = prefs()
        p.setSoftWrap(true)
        p.setFontSize(20)
        p.setTabWidth(2)
        p.setThemeMode(EditorPrefs.THEME_DARK)
        p.setAutoIndent(false)
        p.setAutoCloseBrackets(false)
        p.setAutoSave(true)
        p.setTrimTrailingOnSave(true)
        p.setFinalNewlineOnSave(true)
        p.setExperimentalEditor(true)
        p.setShowWhitespace(true)
        p.setShowIndentGuides(true)
        p.setShowMinimap(true)
        p.setEditorTheme("monokai")
        assertEquals(true, p.softWrap.first())
        assertEquals(20, p.fontSize.first())
        assertEquals(2, p.tabWidth.first())
        assertEquals(EditorPrefs.THEME_DARK, p.themeMode.first())
        assertEquals(false, p.autoIndent.first())
        assertEquals(false, p.autoCloseBrackets.first())
        assertEquals(true, p.autoSave.first())
        assertEquals(true, p.trimTrailingOnSave.first())
        assertEquals(true, p.finalNewlineOnSave.first())
        assertEquals(true, p.experimentalEditor.first())
        assertEquals(true, p.showWhitespace.first())
        assertEquals(true, p.showIndentGuides.first())
        assertEquals(true, p.showMinimap.first())
        assertEquals("monokai", p.editorTheme.first())
    }

    @Test
    fun sessionSetAndClear() = runTest {
        val p = prefs()
        p.setSession(listOf("/a.kt", "/b.kt"), "/b.kt")
        assertEquals(listOf("/a.kt", "/b.kt"), p.sessionPaths.first())
        assertEquals("/b.kt", p.sessionCurrent.first())
        p.setSession(emptyList(), null)
        assertTrue(p.sessionPaths.first().isEmpty())
        assertNull(p.sessionCurrent.first())
    }

    @Test
    fun recentFilesSetAndClear() = runTest {
        val p = prefs()
        p.setRecentFiles(listOf("/a.kt"))
        assertEquals(listOf("/a.kt"), p.recentFiles.first())
        p.setRecentFiles(emptyList())
        assertTrue(p.recentFiles.first().isEmpty())
    }

    @Test
    fun userSnippetsSetAndClear() = runTest {
        val p = prefs()
        p.setUserSnippets(listOf(UserSnippet("log", "f($0)")))
        assertEquals(listOf(UserSnippet("log", "f($0)")), p.userSnippets.first())
        p.setUserSnippets(emptyList())
        assertTrue(p.userSnippets.first().isEmpty())
    }

    @Test
    fun foldStateSetAndClear() = runTest {
        val p = prefs()
        p.setFoldState(mapOf("/a.kt" to listOf(1, 2)))
        assertEquals(mapOf("/a.kt" to listOf(1, 2)), p.foldState.first())
        p.setFoldState(emptyMap())
        assertTrue(p.foldState.first().isEmpty())
        // Entries with empty line lists are dropped.
        p.setFoldState(mapOf("/a.kt" to emptyList()))
        assertTrue(p.foldState.first().isEmpty())
    }

    @Test
    fun gitCredentialsRoundTrip() = runTest {
        val p = prefs()
        p.setGitUsername("user")
        p.setGitToken("tok")
        p.setGitAuthorName("Name")
        p.setGitAuthorEmail("n@e.c")
        assertEquals("user", p.gitUsername.first())
        assertEquals("tok", p.gitToken.first())
        assertEquals("Name", p.gitAuthorName.first())
        assertEquals("n@e.c", p.gitAuthorEmail.first())
    }

    @Test
    fun themeConstants() {
        assertEquals("system", EditorPrefs.THEME_SYSTEM)
        assertEquals("light", EditorPrefs.THEME_LIGHT)
        assertEquals("dark", EditorPrefs.THEME_DARK)
        assertEquals(14, EditorPrefs.DEFAULT_FONT_SIZE)
        assertEquals(4, EditorPrefs.DEFAULT_TAB_WIDTH)
    }

    @Test
    fun corruptAndOutOfRangeValuesRecoverToDefaults() = runTest {
        val p = prefs()
        p.setFontSize(999)
        assertEquals(EditorPrefs.MAX_FONT_SIZE, p.fontSize.first())
        p.setFontSize(1)
        assertEquals(EditorPrefs.MIN_FONT_SIZE, p.fontSize.first())
        p.setTabWidth(99)
        assertEquals(EditorPrefs.DEFAULT_TAB_WIDTH, p.tabWidth.first())
        p.setThemeMode("invalid-mode")
        assertEquals(EditorPrefs.THEME_SYSTEM, p.themeMode.first())
        p.setEditorTheme("unknown-theme")
        assertEquals(EditorThemes.DEFAULT, p.editorTheme.first())
        p.resetAll()
    }

    @Test
    fun readInitialSnapshotReadsAllKeysInSinglePass() =
        runTest {
            val p = prefs()
            val snippet = UserSnippet("log", "println($0)", "kotlin")
            populateAllPrefs(p, snippet)

            val reads = AtomicInteger(0)
            EditorPrefs.onDataReadForTest = { reads.incrementAndGet() }
            val snapshot =
                try {
                    p.readInitialSnapshot()
                } finally {
                    EditorPrefs.onDataReadForTest = null
                }

            assertEquals(1, reads.get(), "readInitialSnapshot must collect DataStore once")
            assertEquals("/workspace", snapshot.folderPath)
            assertEquals(true, snapshot.softWrap)
            assertEquals(18, snapshot.fontSize)
            assertEquals(2, snapshot.tabWidth)
            assertEquals(EditorPrefs.THEME_DARK, snapshot.themeMode)
            assertEquals(false, snapshot.autoIndent)
            assertEquals(false, snapshot.autoCloseBrackets)
            assertEquals(true, snapshot.autoSave)
            assertEquals(true, snapshot.trimTrailingOnSave)
            assertEquals(true, snapshot.finalNewlineOnSave)
            assertEquals("monokai", snapshot.editorTheme)
            assertEquals(true, snapshot.experimentalEditor)
            assertEquals(true, snapshot.showWhitespace)
            assertEquals(true, snapshot.showIndentGuides)
            assertEquals(true, snapshot.showMinimap)
            assertEquals("octocat", snapshot.gitUsername)
            assertEquals("tok_secret", snapshot.gitToken)
            assertEquals("Octo Cat", snapshot.gitAuthorName)
            assertEquals("octo@example.com", snapshot.gitAuthorEmail)
            assertEquals(listOf("/workspace/a.kt", "/workspace/b.kt"), snapshot.recentFiles)
            assertEquals(listOf(snippet), snapshot.userSnippets)
            assertEquals(mapOf("/workspace/a.kt" to listOf(3, 9)), snapshot.foldState)
            assertEquals(listOf("/workspace/a.kt", "/workspace/b.kt"), snapshot.sessionPaths)
            assertEquals("/workspace/b.kt", snapshot.sessionCurrent)

            clearAllPrefs(p)
        }

    private suspend fun populateAllPrefs(
        p: EditorPrefs,
        snippet: UserSnippet,
    ) {
        p.setFolderPath("/workspace")
        p.setSoftWrap(true)
        p.setFontSize(18)
        p.setTabWidth(2)
        p.setThemeMode(EditorPrefs.THEME_DARK)
        p.setAutoIndent(false)
        p.setAutoCloseBrackets(false)
        p.setAutoSave(true)
        p.setTrimTrailingOnSave(true)
        p.setFinalNewlineOnSave(true)
        p.setEditorTheme("monokai")
        p.setExperimentalEditor(true)
        p.setShowWhitespace(true)
        p.setShowIndentGuides(true)
        p.setShowMinimap(true)
        p.setGitUsername("octocat")
        p.setGitToken("tok_secret")
        p.setGitAuthorName("Octo Cat")
        p.setGitAuthorEmail("octo@example.com")
        p.setRecentFiles(listOf("/workspace/a.kt", "/workspace/b.kt"))
        p.setUserSnippets(listOf(snippet))
        p.setFoldState(mapOf("/workspace/a.kt" to listOf(3, 9)))
        p.setSession(listOf("/workspace/a.kt", "/workspace/b.kt"), "/workspace/b.kt")
    }

    private suspend fun clearAllPrefs(p: EditorPrefs) {
        p.resetAll()
        p.clearFolderPath()
        p.setSession(emptyList(), null)
        p.setRecentFiles(emptyList())
        p.setUserSnippets(emptyList())
        p.setFoldState(emptyMap())
        p.setGitUsername("")
        p.setGitToken("")
        p.setGitAuthorName("")
        p.setGitAuthorEmail("")
    }

    @Test
    fun readInitialSnapshotRecoversOutOfRangeValuesInSinglePass() =
        runTest {
            val p = prefs()
            p.setTabWidth(99)
            p.setThemeMode("invalid")
            p.setEditorTheme("missing-theme")

            val reads = AtomicInteger(0)
            EditorPrefs.onDataReadForTest = { reads.incrementAndGet() }
            val snapshot =
                try {
                    p.readInitialSnapshot()
                } finally {
                    EditorPrefs.onDataReadForTest = null
                }

            assertEquals(1, reads.get())
            assertEquals(EditorPrefs.DEFAULT_TAB_WIDTH, snapshot.tabWidth)
            assertEquals(EditorPrefs.THEME_SYSTEM, snapshot.themeMode)
            assertEquals(EditorThemes.DEFAULT, snapshot.editorTheme)
            p.resetAll()
        }
}
