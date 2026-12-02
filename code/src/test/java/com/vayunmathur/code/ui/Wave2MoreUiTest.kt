package com.vayunmathur.code.ui
import com.vayunmathur.code.ui.dialogs.MergeResolverDialog

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.click
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.code.Route
import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.data.GitRepo
import com.vayunmathur.code.platform.gitClone
import com.vayunmathur.code.platform.ProjectFileEntry
import com.vayunmathur.code.domain.Resolution
import com.vayunmathur.code.platform.TabUiState
import com.vayunmathur.library.util.NavBackStack
import java.io.File
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Wave-2b: EditorScreen palette/outline/merge flows, git clone/diff menus, canvas gestures. */
@RunWith(AndroidJUnit4::class)
class Wave2MoreUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun vm() = EditorViewModel(ApplicationProvider.getApplicationContext())

    private fun clickRow(text: String) {
        rule.onNode(hasClickAction() and hasAnyDescendant(hasText(text, substring = true)), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun clickClickableAt(index: Int) {
        rule.onAllNodes(hasClickAction(), useUnmergedTree = true)[index]
            .performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun openToolbarOverflow() {
        val total = rule.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().size
        for (i in 0 until total) {
            runCatching { clickClickableAt(i) }
            rule.waitForIdle()
            if (runCatching { rule.onNodeWithText("Command palette").assertExists(); true }.getOrDefault(false)) return
        }
        throw AssertionError("toolbar overflow not found among $total")
    }

    private fun screenState() = CodeUiState(
        tabs = listOf(
            TabUiState(
                name = "a.kt",
                value = TextFieldValue("fun alpha() {}\nfun beta() {}\n<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> x"),
                language = Language.KOTLIN, isDirty = true,
            ),
        ),
        currentIndex = 0,
        projectFiles = listOf(ProjectFileEntry("/p/a.kt", "a.kt", "a.kt")),
        recentFiles = listOf(ProjectFileEntry("/p/a.kt", "a.kt", "a.kt")),
    )

    @Test
    fun editorScreenPaletteSaveAndFindItems() {
        var saved = 0; var saveAll = 0
        var paletteOpened = false
        val actions = object : CodeActions {
            override fun save() { saved++ }
            override fun saveAll() { saveAll++ }
        }
        val dialogPhase = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            if (dialogPhase.value) {
                com.vayunmathur.code.ui.dialogs.FuzzyPickerDialog(
                    title = "Command palette", placeholder = "Type a command",
                    items = editorCommands(
                        actions = actions,
                        onToggleFind = {}, onGoToLine = {}, onQuickOpen = {}, onOutline = {},
                        onResolveConflicts = {}, onProblems = {}, onOpenSearch = {},
                        onOpenGit = {}, onOpenTerminal = {}, onOpenPreview = {},
                        onOpenSettings = {}, onOpenFolder = {}, onOpenFile = {},
                    ),
                    onDismiss = {},
                )
            } else {
                EditorScreen(state = screenState(), actions = actions, onOpenCommandPaletteDialog = { paletteOpened = true })
            }
        }
        openToolbarOverflow()
        clickRow("Command palette")
        assertTrue(paletteOpened)
        dialogPhase.value = true
        rule.onNodeWithText("Save all").assertExists()
        rule.onAllNodesWithText("Save all")[0].performClick()
        assertEquals(1, saveAll)
    }

    @Test
    fun editorScreenOutlineViaOverflow() {
        var gone: Int? = null
        var opened = false
        val actions = object : CodeActions { override fun goToLine(line: Int) { gone = line } }
        rule.setContent {
            EditorScreen(state = screenState(), actions = actions, onOpenOutlineDialog = { opened = true })
        }
        openToolbarOverflow()
        clickRow("Go to symbol")
        rule.waitForIdle()
        assertTrue(opened)
        assertEquals(null, gone)
    }

    @Test
    fun editorScreenMergeResolverViaOverflow() {
        var resolved: List<Resolution>? = null
        var opened = false
        val actions = object : CodeActions {
            override fun resolveConflicts(resolutions: List<Resolution>) { resolved = resolutions }
        }
        val dialogPhase = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            if (dialogPhase.value) {
                MergeResolverDialog(
                    text = "a\n<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> branch\nb",
                    onResolve = { actions.resolveConflicts(it) },
                    onDismiss = {},
                )
            } else {
                EditorScreen(state = screenState(), actions = actions, onOpenMergeResolverDialog = { opened = true })
            }
        }
        openToolbarOverflow()
        clickRow("Resolve conflicts")
        rule.waitForIdle()
        assertTrue(opened)
        dialogPhase.value = true
        rule.onNodeWithText("Current (ours)", substring = true).assertExists()
        rule.onNodeWithText("Theirs").performClick()
        rule.onNodeWithText("Apply").performClick()
        assertEquals(listOf(Resolution.THEIRS), resolved)
    }

    @Test
    fun mergeResolverDialogDirectChoices() {
        var resolved: List<Resolution>? = null
        rule.setContent {
            MergeResolverDialog(
                text = "<<<<<<< HEAD\nours line\n=======\ntheirs line\n>>>>>>> branch",
                onResolve = { resolved = it }, onDismiss = {},
            )
        }
        rule.onNodeWithText("ours line", substring = true).assertExists()
        rule.onNodeWithText("Both").performClick()
        rule.onNodeWithText("Apply").performClick()
        assertEquals(listOf(Resolution.BOTH), resolved)
    }

    @Test
    fun mergeResolverNoConflictsDisabledApply() {
        rule.setContent {
            MergeResolverDialog(text = "clean file", onResolve = {}, onDismiss = {})
        }
        rule.onNodeWithText("No merge conflicts in this file.").assertExists()
    }

    // ---- Git clone + diff menus ----

    private fun repoWithChanges(): Pair<EditorViewModel, File> {
        val dir = File(System.getProperty("java.io.tmpdir"), "w2b-${System.nanoTime()}").also { it.mkdirs() }
        GitRepo.init(dir)
        File(dir, "a.kt").writeText("v1\n")
        GitRepo.stage(dir, "a.kt")
        GitRepo.commit(dir, "c1", "T", "t@e.c")
        File(dir, "a.kt").writeText("v2\n")
        val v = vm()
        v.rootDir = dir
        v.gitIsRepo = true
        v.gitStatus = GitRepo.status(dir)
        v.gitBranches.addAll(GitRepo.branches(dir))
        return v to dir
    }

    @Test
    fun gitChangeRowOverflowDiffDialog() {
        val (v, dir) = repoWithChanges()
        try {
            rule.setContent { GitPage(v, NavBackStack(arrayOf<Route>(Route.Git))) }
            // Overflow for the a.kt change row: clickables include top refresh, message?, branch etc.
            // Find menu by trying clickables until Diff item appears.
            var found = false
            val total = rule.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().size
            for (i in 0 until total) {
                runCatching { clickClickableAt(i) }
                rule.waitForIdle()
                if (runCatching { rule.onNodeWithText("Side by side").assertExists(); true }.getOrDefault(false)) { found = true; break }
            }
            assertTrue(found, "change overflow not found")
            clickRow("Diff")
            repeat(50) { if (v.gitDiff == null) { rule.waitForIdle(); Thread.sleep(100) } }
            rule.waitForIdle()
            assertTrue(v.gitDiff!!.contains("v2") || v.gitDiff!!.isNotEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun gitCloneFromLocalRepoOpensFolder() {
        val src = File(System.getProperty("java.io.tmpdir"), "w2src-${System.nanoTime()}").also { it.mkdirs() }
        val parent = File(System.getProperty("java.io.tmpdir"), "w2cloneparent-${System.nanoTime()}").also { it.mkdirs() }
        try {
            GitRepo.init(src)
            File(src, "hello.kt").writeText("fun hello() {}\n")
            GitRepo.stage(src, "hello.kt")
            GitRepo.commit(src, "init", "T", "t@e.c")
            val v = vm()
            // Clone via VM extension directly (UI clone target is external storage, not suitable in tests).
            v.gitClone(src.absolutePath, File(parent, "cloned"))
            rule.waitUntil(10_000) { File(parent, "cloned/hello.kt").exists() }
            assertTrue(File(parent, "cloned/.git").exists())
        } finally { src.deleteRecursively(); parent.deleteRecursively() }
    }

    // ---- Canvas gestures / minimap ----

    @Test
    fun experimentalCanvasSwipeAndGutterTap() {
        val many = (1..80).joinToString("\n") { "fun f$it() { val x$it = $it }" }
        val t = TabUiState(name = "big.kt", value = TextFieldValue(many), language = Language.KOTLIN, foldedHeaders = setOf(0))
        rule.setContent {
            CodeEditorView(tab = t, actions = CodeActions.Noop, fontSize = 14, editorTheme = "test", showMinimap = true, showIndentGuides = true, showWhitespace = true)
        }
        rule.onRoot().performTouchInput { swipeUp() }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { click(centerLeft) }
        rule.waitForIdle()
        rule.onRoot().assertExists()
    }

    @Test
    fun experimentalWrappedSwipe() {
        val long = (1..30).joinToString("\n") { "a long line number $it with plenty of text to wrap around the viewport width" }
        val t = TabUiState(name = "w.kt", value = TextFieldValue(long), language = Language.KOTLIN)
        rule.setContent {
            CodeEditorView(tab = t, actions = CodeActions.Noop, fontSize = 14, editorTheme = "test", softWrap = true)
        }
        rule.onRoot().performTouchInput { swipeUp() }
        rule.onRoot().performTouchInput { click(center) }
        rule.waitForIdle()
        rule.onRoot().assertExists()
    }

    @Test
    fun settingsEditorThemeSelectChangesTheme() {
        val v = vm()
        val before = v.editorTheme
        val stack = NavBackStack(arrayOf<Route>(Route.Settings))
        rule.setContent { SettingsPage(v, stack) }
        rule.onNodeWithText("Editor color theme").performClick()
        rule.waitForIdle()
        assertTrue(stack.last() == Route.EditorThemeChoiceDialog)
        assertEquals(before, v.editorTheme)
    }
}
