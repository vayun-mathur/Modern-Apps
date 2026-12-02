package com.vayunmathur.code.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.code.domain.Diagnostic
import com.vayunmathur.code.domain.DiagnosticSeverity
import com.vayunmathur.code.platform.TabUiState
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertTrue

/** Robolectric tests driving [EditorScreen] dialogs through its real toolbar/top-bar controls. */
@RunWith(AndroidJUnit4::class)
class EditorScreenDialogsUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun clickRow(text: String) {
        rule.onNode(hasClickAction() and hasAnyDescendant(hasText(text)), useUnmergedTree = true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    }

    private fun tabbed(text: String = "fun f() {}", dirty: Boolean = false) = CodeUiState(
        tabs = listOf(TabUiState(name = "a.kt", value = TextFieldValue(text), language = Language.KOTLIN, isDirty = dirty)),
        currentIndex = 0,
    )

    private fun openMore() = rule.onNodeWithContentDescription("More").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    @Test
    fun quickOpenDialogFromTopBar() {
        var opened = false
        rule.setContent {
            EditorScreen(state = tabbed(), actions = CodeActions.Noop, onOpenQuickOpenDialog = { opened = true })
        }
        rule.onNodeWithContentDescription("Search")
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertTrue(opened)
    }

    @Test
    fun settingsIconFiresCallback() {
        var settings = false
        rule.setContent { EditorScreen(state = tabbed(), actions = CodeActions.Noop, onOpenSettings = { settings = true }) }
        rule.onNodeWithContentDescription("Settings")
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertTrue(settings)
    }

    @Test
    fun commandPaletteDialogFromOverflow() {
        var opened = false
        rule.setContent {
            EditorScreen(state = tabbed(), actions = CodeActions.Noop, onOpenCommandPaletteDialog = { opened = true })
        }
        openMore()
        clickRow("Command palette")
        assertTrue(opened)
    }

    @Test
    fun goToLineDialogFromOverflow() {
        var line = -1
        var opened = false
        val actions = object : CodeActions {
            override fun goToLine(target: Int) { line = target }
        }
        rule.setContent {
            EditorScreen(state = tabbed(), actions = actions, onOpenGoToLineDialog = { opened = true })
        }
        openMore()
        clickRow("Go to line")
        assertTrue(opened)
        assertTrue(line == -1)
    }

    @Test
    fun outlineDialogFromOverflow() {
        var opened = false
        rule.setContent {
            EditorScreen(
                state = tabbed("fun alpha() {}\nfun beta() {}"),
                actions = CodeActions.Noop,
                onOpenOutlineDialog = { opened = true },
            )
        }
        openMore()
        clickRow("Go to symbol")
        assertTrue(opened)
    }

    @Test
    fun problemsDialogFromOverflow() {
        var opened = false
        val s = tabbed().copy(diagnostics = listOf(Diagnostic(0, 0, 3, DiagnosticSeverity.ERROR, "boom-marker")))
        rule.setContent {
            EditorScreen(state = s, actions = CodeActions.Noop, onOpenProblemsDialog = { opened = true })
        }
        openMore()
        clickRow("Problems")
        assertTrue(opened)
    }

    @Test
    fun mergeResolverFromOverflow() {
        var opened = false
        val text = "a\n<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> branch\nb"
        rule.setContent {
            EditorScreen(state = tabbed(text), actions = CodeActions.Noop, onOpenMergeResolverDialog = { opened = true })
        }
        openMore()
        clickRow("Resolve conflicts")
        assertTrue(opened)
    }

    @Test
    fun drawerOpensFromMenuIcon() {
        rule.setContent { EditorScreen(state = CodeUiState(), actions = CodeActions.Noop) }
        rule.onNodeWithContentDescription("Menu")
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("No file open").assertIsDisplayed()
    }

    @Test
    fun exitGuardOnBackWithDirtyTab() {
        var guardOpened = false
        rule.setContent {
            EditorScreen(
                state = tabbed(dirty = true),
                actions = CodeActions.Noop,
                onOpenExitGuardDialog = { guardOpened = true },
            )
        }
        rule.runOnUiThread<Unit> { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertTrue(guardOpened)
    }

    @Test
    fun editorPageBindsViewModel() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>() as android.app.Application
        val v = com.vayunmathur.code.platform.EditorViewModel(ctx)
        rule.setContent { EditorPage(v) }
        rule.onNodeWithText("No file open").assertIsDisplayed()
    }
}
