package com.vayunmathur.code.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.code.R
import com.vayunmathur.code.data.EditorPrefs
import com.vayunmathur.code.domain.Diagnostic
import com.vayunmathur.code.domain.DiagnosticSeverity
import com.vayunmathur.code.domain.syntax.EditorThemes
import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.code.platform.TabUiState
import com.vayunmathur.code.ui.dialogs.FuzzyPickerDialog
import com.vayunmathur.code.ui.dialogs.LanguageChoiceDialog
import com.vayunmathur.code.ui.dialogs.MergeResolverDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconFolderOpen
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private const val SAMPLE_PRIMARY =
    "package com.vayunmathur.code.util\n\nclass DocumentStore {\n    fun read() = \"ok\"\n}\n"

private const val SAMPLE_SECONDARY =
    "package com.vayunmathur.code.platform\n\nclass EditorViewModel {\n    val ready = true\n}\n"

/**
 * Translation-only screenshot captures (`group = "translate"`) covering non-store
 * UI states — empty screens, banners, split view, menus, dialogs, and error snackbars —
 * so every translatable string in `:code` has a red-box entry in `strings.json`.
 */
class TranslatePreviews {

    private fun sampleEditorState() = CodeUiState(
        tabs = listOf(
            TabUiState(
                name = "DocumentStore.kt",
                value = TextFieldValue(SAMPLE_PRIMARY),
                language = Language.KOTLIN,
                isDirty = true,
                canUndo = true,
                changedOnDisk = true,
            ),
            TabUiState(
                name = "EditorViewModel.kt",
                value = TextFieldValue(SAMPLE_SECONDARY),
                language = Language.KOTLIN,
            ),
        ),
        currentIndex = 0,
        secondaryIndex = 1,
        rootName = "code",
        folderOpen = true,
        diagnostics = listOf(
            Diagnostic(2, 0, 5, DiagnosticSeverity.ERROR, "Unresolved reference"),
            Diagnostic(3, 4, 8, DiagnosticSeverity.WARNING, "Unused parameter"),
        ),
    )

    private fun noopGitActions() = GitActions(
        onClearMessage = {}, onInit = {}, onClone = {}, onCheckout = {},
        onNewBranch = {}, onPull = {}, onPush = {}, onCommit = {},
        onStage = {}, onUnstage = {}, onLoadDiff = { _, _ -> },
        onLoadSideBySideDiff = { _, _ -> }, onUsername = {}, onToken = {},
        onAuthorName = {}, onAuthorEmail = {},
    )

    @PreviewTest
    @Preview(name = "90-empty-editor", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyEditor() {
        DynamicTheme(darkTheme = true) {
            EditorScreen(state = CodeUiState(), actions = CodeActions.Noop)
        }
    }

    @PreviewTest
    @Preview(name = "91-empty-tree", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91EmptyTree() {
        DynamicTheme(darkTheme = true) {
            EditorScreen(state = CodeUiState(), actions = CodeActions.Noop, initialDrawerOpen = true)
        }
    }

    @PreviewTest
    @Preview(name = "92-editor-split-banner", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92EditorSplitBanner() {
        DynamicTheme(darkTheme = true) {
            EditorScreen(state = sampleEditorState(), actions = CodeActions.Noop)
        }
    }

    @PreviewTest
    @Preview(name = "93-find-invalid-regex", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93FindInvalidRegex() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "DocumentStore.kt") { padding ->
                Column(Modifier.padding(padding).fillMaxSize()) {
                    FindBar(
                        query = "[unclosed",
                        replacement = "",
                        caseSensitive = false,
                        useRegex = true,
                        regexValid = false,
                        matchCount = 0,
                        activeMatch = 0,
                        onQueryChange = {},
                        onReplacementChange = {},
                        onToggleCase = {},
                        onToggleRegex = {},
                        onNext = {},
                        onPrev = {},
                        onReplace = {},
                        onReplaceAll = {},
                        onClose = {},
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-command-palette-edit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94CommandPaletteEdit() {
        DynamicTheme(darkTheme = true) {
            val commands = editorCommands(
                actions = CodeActions.Noop,
                onToggleFind = {}, onGoToLine = {}, onQuickOpen = {}, onOutline = {},
                onResolveConflicts = {}, onProblems = {}, onOpenSearch = {}, onOpenGit = {},
                onOpenTerminal = {}, onOpenPreview = {}, onOpenSettings = {},
                onOpenFolder = {}, onOpenFile = {},
            )
            val wanted = setOf(
                stringResource(R.string.toggle_comment),
                stringResource(R.string.duplicate_line),
                stringResource(R.string.move_line_up),
                stringResource(R.string.move_line_down),
                stringResource(R.string.delete_line),
            )
            FuzzyPickerDialog(
                title = stringResource(R.string.command_palette),
                placeholder = stringResource(R.string.search),
                items = commands.filter { it.primary in wanted },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-command-palette-tools", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95CommandPaletteTools() {
        DynamicTheme(darkTheme = true) {
            val commands = editorCommands(
                actions = CodeActions.Noop,
                onToggleFind = {}, onGoToLine = {}, onQuickOpen = {}, onOutline = {},
                onResolveConflicts = {}, onProblems = {}, onOpenSearch = {}, onOpenGit = {},
                onOpenTerminal = {}, onOpenPreview = {}, onOpenSettings = {},
                onOpenFolder = {}, onOpenFile = {},
            )
            val wanted = setOf(
                stringResource(R.string.format_document),
                stringResource(R.string.split_view),
                stringResource(R.string.search_in_project),
                stringResource(R.string.preview),
            )
            FuzzyPickerDialog(
                title = stringResource(R.string.command_palette),
                placeholder = stringResource(R.string.search),
                items = commands.filter { it.primary in wanted },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-settings-bottom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SettingsBottom() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.settings)) { padding ->
                SettingsContent(
                    values = SettingsValues(
                        themeMode = EditorPrefs.THEME_DARK,
                        editorTheme = EditorThemes.DEFAULT,
                        fontSize = 14,
                        tabWidth = 4,
                        autoIndent = true,
                        autoCloseBrackets = true,
                        softWrap = false,
                        autoSave = false,
                        trimTrailingOnSave = false,
                        finalNewlineOnSave = false,
                        experimentalEditor = true,
                        showWhitespace = true,
                        showIndentGuides = true,
                        showMinimap = true,
                        snippetsCount = 2,
                    ),
                    actions = SettingsActions(
                        onOpenTheme = {}, onOpenEditorTheme = {}, onOpenTabWidth = {},
                        onFontSize = {}, onAutoIndent = {}, onAutoCloseBrackets = {},
                        onSoftWrap = {}, onAutoSave = {}, onTrimTrailing = {},
                        onFinalNewline = {}, onExperimental = {}, onShowWhitespace = {},
                        onShowIndentGuides = {}, onShowMinimap = {}, onOpenSnippets = {},
                        onReset = {},
                    ),
                    modifier = Modifier.padding(padding).fillMaxSize(),
                    scrollState = rememberScrollState(initial = 4000),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-git-no-repo-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97GitNoRepoError() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.source_control)) { padding ->
                GitContent(
                    values = GitValues(
                        isRepo = false,
                        busy = false,
                        message = "Authentication failed",
                        branch = "",
                        branches = emptyList(),
                        staged = emptyList(),
                        unstaged = emptyList(),
                        isClean = true,
                        username = "",
                        token = "",
                        authorName = "",
                        authorEmail = "",
                    ),
                    actions = noopGitActions(),
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-git-clean", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98GitClean() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.source_control)) { padding ->
                GitContent(
                    values = GitValues(
                        isRepo = true,
                        busy = false,
                        message = null,
                        branch = "main",
                        branches = listOf("main"),
                        staged = emptyList(),
                        unstaged = emptyList(),
                        isClean = true,
                        username = "vayun",
                        token = "",
                        authorName = "Vayun Mathur",
                        authorEmail = "vayun@example.com",
                    ),
                    actions = noopGitActions(),
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-git-diff-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99GitDiffMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                AppScaffold(title = stringResource(R.string.source_control)) { padding ->
                    GitContent(
                        values = GitValues(
                            isRepo = true,
                            busy = false,
                            message = null,
                            branch = "main",
                            branches = listOf("main"),
                            staged = listOf("code/src/main/java/com/vayunmathur/code/Route.kt"),
                            unstaged = emptyList(),
                            isClean = false,
                            username = "vayun",
                            token = "",
                            authorName = "Vayun Mathur",
                            authorEmail = "vayun@example.com",
                        ),
                        actions = noopGitActions(),
                        modifier = Modifier.padding(padding).fillMaxSize(),
                    )
                }
                ElevatedCard(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 56.dp, top = 80.dp)
                        .width(180.dp),
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.diff)) },
                        onClick = {},
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.side_by_side)) },
                        onClick = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aSearchEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.search),
                search = ScaffoldSearch(
                    query = "missingSymbol",
                    onQueryChange = {},
                    placeholder = stringResource(R.string.search),
                ),
            ) { padding ->
                SearchContent(
                    query = "missingSymbol",
                    caseSensitive = false,
                    useRegex = false,
                    isSearching = false,
                    results = emptyList(),
                    onToggleCaseSensitive = {},
                    onToggleUseRegex = {},
                    onOpenResult = {},
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99b-snippets-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bSnippetsEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.user_snippets)) { padding ->
                SnippetsContent(
                    snippets = emptyList(),
                    onAdd = {},
                    onEdit = {},
                    onDelete = {},
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99c-snippet-language", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cSnippetLanguage() {
        DynamicTheme(darkTheme = true) {
            LanguageChoiceDialog(selected = null, onSelect = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "99d-no-conflicts", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dNoConflicts() {
        DynamicTheme(darkTheme = true) {
            MergeResolverDialog(
                text = "fun main() = Unit\n",
                onResolve = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99e-terminal-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99eTerminalEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.terminal)) { padding ->
                DockedTerminalPanel(
                    lines = emptyList(),
                    hasFolder = false,
                    onRun = {},
                    onInterrupt = {},
                    onClear = {},
                    onClose = {},
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99f-preview-no-file", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fPreviewNoFile() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.preview)) { padding ->
                PreviewContent(
                    tab = null,
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99g-preview-unsupported", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99gPreviewUnsupported() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.preview)) { padding ->
                PreviewContent(
                    tab = TabUiState(name = "DocumentStore.kt", language = Language.KOTLIN),
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99h-storage-permission", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99hStoragePermission() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                PermissionWall(
                    title = stringResource(R.string.storage_permission_title),
                    actionLabel = stringResource(R.string.open_folder),
                    rationale = stringResource(R.string.storage_permission_rationale),
                    icon = { IconFolderOpen() },
                    onRequest = {},
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99i-file-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99iFileErrors() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                EditorScreen(state = CodeUiState(), actions = CodeActions.Noop)
                Column(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Snackbar { Text(stringResource(R.string.error_open_folder)) }
                    Snackbar { Text(stringResource(R.string.error_open_file, "DocumentStore.kt")) }
                    Snackbar { Text(stringResource(R.string.error_save_file, "DocumentStore.kt")) }
                    Snackbar { Text(stringResource(R.string.error_create_file, "Notes.kt")) }
                    Snackbar { Text(stringResource(R.string.error_create_folder, "utils")) }
                    Snackbar { Text(stringResource(R.string.error_rename, "Store.kt")) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99j-more-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99jMoreErrors() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                EditorScreen(state = CodeUiState(), actions = CodeActions.Noop)
                Column(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Snackbar { Text(stringResource(R.string.error_delete, "Old.kt")) }
                    Snackbar { Text(stringResource(R.string.error_unsafe_uri)) }
                    Snackbar { Text(stringResource(R.string.error_no_file_picker)) }
                    Snackbar { Text(stringResource(R.string.error_terminal_write)) }
                    Snackbar { Text(stringResource(R.string.error_git_diff)) }
                }
            }
        }
    }
}
