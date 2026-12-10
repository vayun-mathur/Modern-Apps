package com.vayunmathur.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.code.platform.TabUiState
import com.vayunmathur.code.platform.TreeRowUiState
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.code.data.EditorPrefs
import com.vayunmathur.code.domain.UserSnippet
import com.vayunmathur.code.domain.syntax.EditorThemes
import com.vayunmathur.code.platform.SearchResult
import com.vayunmathur.code.ui.dialogs.ChoiceDialog
import com.vayunmathur.code.ui.dialogs.DeleteNodeDialog
import com.vayunmathur.code.ui.dialogs.DiscardTabDialog
import com.vayunmathur.code.ui.dialogs.ExitGuardDialog
import com.vayunmathur.code.ui.dialogs.FuzzyPickerDialog
import com.vayunmathur.code.ui.dialogs.GoToLineDialog
import com.vayunmathur.code.ui.dialogs.MergeResolverDialog
import com.vayunmathur.code.ui.dialogs.NameDialog
import com.vayunmathur.code.ui.dialogs.NewBranchDialog
import com.vayunmathur.code.ui.dialogs.SnippetEditDialog
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ScaffoldSearch

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop window for the wide tree+editor layout. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=420"

/** The file in the foreground tab. Chosen to exercise every token kind the highlighter knows. */
private val SAMPLE_KOTLIN = """
    package com.vayunmathur.code.util

    import android.content.ContentResolver
    import android.net.Uri
    import kotlinx.coroutines.Dispatchers
    import kotlinx.coroutines.withContext

    /**
     * Reads and writes documents through the Storage Access Framework, so the
     * editor never has to ask for a storage permission.
     */
    class DocumentStore(private val resolver: ContentResolver) {

        // Display names are stable for the lifetime of a tree, so cache them.
        private val names = HashMap<String, String>()

        suspend fun read(uri: Uri): String = withContext(Dispatchers.IO) {
            resolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "cannot open document" }
                input.bufferedReader().readText()
            }
        }

        suspend fun write(uri: Uri, text: String) = withContext(Dispatchers.IO) {
            // "wt" truncates first, so shrinking a file leaves no stale bytes.
            resolver.openOutputStream(uri, "wt")?.use { output ->
                output.write(text.toByteArray(Charsets.UTF_8))
                output.flush()
            }
        }

        fun displayName(id: String, fallback: String = "untitled"): String =
            names[id] ?: fallback
    }
""".trimIndent()

/**
 * Store listing images for `:code`, rendered from Compose previews instead of from an
 * instrumented test on a device. See `common-conventions-preview-metadata`.
 *
 * `./gradlew :code:metadata` renders these and copies the PNGs into
 * `metadata_data/photos/code/`, where `release.sh` picks them up.
 *
 * Three things to keep in mind when editing:
 *
 *  - Order comes from the function names. The generated PNG filenames embed them, so
 *    `Preview1Editor`/`Preview2Find`/... sort into listing order. Renumber if you reorder.
 *  - Each preview needs @PreviewTest as well as @Preview. @Preview alone renders in Studio
 *    but is not collected as a screenshot test, which surfaces as "did not discover any
 *    tests". Previews must also be class members, not top-level functions, for the same
 *    reason: the engine discovers them as JUnit tests.
 *  - Everything is a literal. There is no ViewModel here and no SAF provider to browse, so
 *    the tree and the open tabs below are the whole input.
 */
class MetadataPreviews {

    /** The tab strip as it looks with a project open; the first tab is the one being edited. */
    private fun tabs() = listOf(
        TabUiState(
            name = "DocumentStore.kt",
            value = TextFieldValue(SAMPLE_KOTLIN),
            language = Language.KOTLIN,
            isDirty = true,
            canUndo = true,
        ),
        TabUiState(name = "EditorViewModel.kt", language = Language.KOTLIN),
        TabUiState(name = "build.gradle.kts", language = Language.KOTLIN),
    )

    private fun state() = CodeUiState(
        tabs = tabs(),
        currentIndex = 0,
        rootName = "code",
        folderOpen = true,
        nodes = listOf(
            TreeRowUiState("src", depth = 0, isDirectory = true, expanded = true),
            TreeRowUiState("main", depth = 1, isDirectory = true, expanded = true),
            TreeRowUiState("syntax", depth = 2, isDirectory = true),
            TreeRowUiState("ui", depth = 2, isDirectory = true, expanded = true),
            TreeRowUiState("CodeEditor.kt", depth = 3),
            TreeRowUiState("EditorScreen.kt", depth = 3),
            TreeRowUiState("FileTreePane.kt", depth = 3),
            TreeRowUiState("util", depth = 2, isDirectory = true, expanded = true),
            TreeRowUiState("DocumentStore.kt", depth = 3),
            TreeRowUiState("EditorPrefs.kt", depth = 3),
            TreeRowUiState("EditorViewModel.kt", depth = 3),
            TreeRowUiState("FileFiles.kt", depth = 3),
            TreeRowUiState("AndroidManifest.xml", depth = 2),
            TreeRowUiState("screenshotTest", depth = 1, isDirectory = true),
            TreeRowUiState("build.gradle.kts", depth = 0),
            TreeRowUiState("README.md", depth = 0),
        ),
    )

    @PreviewTest
    @Preview(name = "1-editor", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Editor() {
        DynamicTheme(darkTheme = true) {
            EditorScreen(state = state(), actions = CodeActions.Noop)
        }
    }

    @PreviewTest
    @Preview(name = "2-find", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Find() {
        DynamicTheme(darkTheme = true) {
            EditorScreen(state = state(), actions = CodeActions.Noop, initialFind = "resolver")
        }
    }

    @PreviewTest
    @Preview(name = "3-files", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Files() {
        DynamicTheme(darkTheme = true) {
            EditorScreen(state = state(), actions = CodeActions.Noop, initialDrawerOpen = true)
        }
    }

    @PreviewTest
    @Preview(name = "4-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview4Expanded() {
        DynamicTheme(darkTheme = true) {
            val uiState = state()
            CodeWideLayout(
                tree = { FileTreePane(state = uiState, actions = CodeActions.Noop, onOpenFolder = {}, onOpenFile = {}, onFileOpened = {}) },
                editor = { EditorScreen(state = uiState, actions = CodeActions.Noop) },
                terminal = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-settings", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Settings() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "Settings") { padding ->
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
                        experimentalEditor = false,
                        showWhitespace = false,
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
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "6-search", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Search() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = "Search",
                search = ScaffoldSearch(query = "resolver", onQueryChange = {}, placeholder = "Search"),
            ) { padding ->
                SearchContent(
                    query = "resolver",
                    caseSensitive = false,
                    useRegex = false,
                    isSearching = false,
                    results = listOf(
                        SearchResult("/code/DocumentStore.kt", "DocumentStore.kt", 41, "resolver.openInputStream(uri)"),
                        SearchResult("/code/DocumentStore.kt", "DocumentStore.kt", 48, "resolver.openOutputStream(uri, \"wt\")"),
                        SearchResult("/code/EditorViewModel.kt", "EditorViewModel.kt", 12, "private val resolver: ContentResolver"),
                    ),
                    onToggleCaseSensitive = {},
                    onToggleUseRegex = {},
                    onOpenResult = {},
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "7-folder-browser", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7FolderBrowser() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "Open folder") { padding ->
                FolderBrowserContent(
                    path = "/storage/emulated/0/code",
                    dirNames = listOf("notes", "Modern-Apps", "location_share_server"),
                    showParent = true,
                    onOpenCurrent = {},
                    onParent = {},
                    onOpenDir = {},
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "8-git", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8Git() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "Source control") { padding ->
                GitContent(
                    values = GitValues(
                        isRepo = true,
                        busy = false,
                        message = null,
                        branch = "main",
                        branches = listOf("main", "agent-lint-code"),
                        staged = listOf("code/src/main/java/com/vayunmathur/code/Route.kt"),
                        unstaged = listOf("code/AGENTS.md"),
                        isClean = false,
                        username = "vayun",
                        token = "",
                        authorName = "Vayun Mathur",
                        authorEmail = "vayun@example.com",
                    ),
                    actions = GitActions(
                        onClearMessage = {}, onInit = {}, onClone = {}, onCheckout = {},
                        onNewBranch = {}, onPull = {}, onPush = {}, onCommit = {},
                        onStage = {}, onUnstage = {}, onLoadDiff = { _, _ -> },
                        onLoadSideBySideDiff = { _, _ -> }, onUsername = {}, onToken = {},
                        onAuthorName = {}, onAuthorEmail = {},
                    ),
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "9-terminal", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9Terminal() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "Terminal") { padding ->
                TerminalContent(
                    lines = listOf("$ ls", "Main.kt  README.md", "$ echo ready", "ready"),
                    hasFolder = true,
                    onRun = {},
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "10-snippets", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10Snippets() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "User snippets") { padding ->
                SnippetsContent(
                    snippets = listOf(
                        UserSnippet("log", "console.log($0)"),
                        UserSnippet("fun", "fun name() {\n    $0\n}", "KOTLIN"),
                    ),
                    onAdd = {},
                    onEdit = {},
                    onDelete = {},
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "11-quick-open-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview11QuickOpenDialog() {
        DynamicTheme(darkTheme = true) {
            FuzzyPickerDialog(
                title = "Quick open",
                placeholder = "Search",
                items = listOf(
                    PickerItem("DocumentStore.kt", "src/DocumentStore.kt") {},
                    PickerItem("EditorViewModel.kt", "src/EditorViewModel.kt") {},
                ),
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "12-command-palette-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview12CommandPaletteDialog() {
        DynamicTheme(darkTheme = true) {
            FuzzyPickerDialog(
                title = "Command palette",
                placeholder = "Search",
                items = listOf(
                    PickerItem("Quick open") {},
                    PickerItem("Save") {},
                    PickerItem("Find") {},
                ),
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "13-go-to-line-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview13GoToLineDialog() {
        DynamicTheme(darkTheme = true) {
            GoToLineDialog(onGo = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "14-outline-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview14OutlineDialog() {
        DynamicTheme(darkTheme = true) {
            FuzzyPickerDialog(
                title = "Go to symbol",
                placeholder = "Search",
                items = listOf(
                    PickerItem("alpha", "function \u00B7 1") {},
                    PickerItem("beta", "function \u00B7 2") {},
                ),
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "15-merge-resolver-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview15MergeResolverDialog() {
        DynamicTheme(darkTheme = true) {
            MergeResolverDialog(
                text = "a\n<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> branch\nb",
                onResolve = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "16-problems-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview16ProblemsDialog() {
        DynamicTheme(darkTheme = true) {
            FuzzyPickerDialog(
                title = "Problems",
                placeholder = "Search",
                items = listOf(
                    PickerItem("Unresolved reference: resolver", "error \u00B7 41") {},
                ),
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "17-exit-guard-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview17ExitGuardDialog() {
        DynamicTheme(darkTheme = true) {
            ExitGuardDialog(onSaveAllAndExit = {}, onDiscardAndExit = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "18-discard-tab-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview18DiscardTabDialog() {
        DynamicTheme(darkTheme = true) {
            DiscardTabDialog(onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "19-new-file-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview19NewFileDialog() {
        DynamicTheme(darkTheme = true) {
            NameDialog(title = "New file", confirmLabel = "Create", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "20-new-folder-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview20NewFolderDialog() {
        DynamicTheme(darkTheme = true) {
            NameDialog(title = "New folder", confirmLabel = "Create", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "21-rename-node-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview21RenameNodeDialog() {
        DynamicTheme(darkTheme = true) {
            NameDialog(
                title = "Rename",
                confirmLabel = "Rename",
                initial = "DocumentStore.kt",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "22-delete-node-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview22DeleteNodeDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteNodeDialog(name = "DocumentStore.kt", onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "23-new-branch-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview23NewBranchDialog() {
        DynamicTheme(darkTheme = true) {
            NewBranchDialog(onCreate = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "24-theme-choice-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview24ThemeChoiceDialog() {
        DynamicTheme(darkTheme = true) {
            ChoiceDialog(
                title = "Theme",
                options = listOf(
                    EditorPrefs.THEME_SYSTEM to "System",
                    EditorPrefs.THEME_LIGHT to "Light",
                    EditorPrefs.THEME_DARK to "Dark",
                ),
                selected = EditorPrefs.THEME_DARK,
                onSelect = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "25-tab-width-choice-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview25TabWidthChoiceDialog() {
        DynamicTheme(darkTheme = true) {
            ChoiceDialog(
                title = "Tab width",
                options = listOf(2 to "2", 4 to "4", 8 to "8"),
                selected = 4,
                onSelect = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "26-editor-theme-choice-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview26EditorThemeChoiceDialog() {
        DynamicTheme(darkTheme = true) {
            ChoiceDialog(
                title = "Editor theme",
                options = EditorThemes.ALL,
                selected = EditorThemes.DEFAULT,
                onSelect = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "27-snippet-edit-dialog", device = PHONE, group = "phone")
    @Composable
    fun Preview27SnippetEditDialog() {
        DynamicTheme(darkTheme = true) {
            SnippetEditDialog(
                initial = UserSnippet("log", "console.log($0)"),
                onSave = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "28-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview28Loading() {
        DynamicTheme(darkTheme = true) {
            CodeLoadingScreen()
        }
    }

}
