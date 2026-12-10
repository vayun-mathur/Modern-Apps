package com.vayunmathur.code

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

// SCREENSHOT COVERAGE EXCEPTION: Preview: file preview renders the current file in a WebView (rendered Markdown/HTML or executed JS); Layoutlib cannot render the WebView surface
/** Navigation destinations for the Code editor workspace. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination shown while preferences, saved folder, and session tabs load. */
    @Serializable
    data object Loading : Route

    /** Main code-editor destination. */
    @Serializable
    data object Editor : Route

    /** Editor settings destination. */
    @Serializable
    data object Settings : Route

    /** Project-wide search destination. */
    @Serializable
    data object Search : Route

    /** One directory level of the folder picker; Back pops one level. */
    @Serializable
    data class FolderBrowser(val path: String) : Route

    /** Git panel destination. */
    @Serializable
    data object Git : Route

    /** Terminal destination. */
    @Serializable
    data object Terminal : Route

    /** File preview destination. */
    @Serializable
    data object Preview : Route

    /** Snippets destination. */
    @Serializable
    data object Snippets : Route

    /** Quick-open fuzzy file picker dialog over the editor. */
    @Serializable
    data object QuickOpenDialog : Route

    /** Command-palette fuzzy picker dialog over the editor. */
    @Serializable
    data object CommandPaletteDialog : Route

    /** Go-to-line number entry dialog over the editor. */
    @Serializable
    data object GoToLineDialog : Route

    /** Go-to-symbol fuzzy picker dialog over the editor. */
    @Serializable
    data object OutlineDialog : Route

    /** Merge-conflict resolver dialog for the active tab. */
    @Serializable
    data object MergeResolverDialog : Route

    /** Diagnostics (problems) fuzzy picker dialog over the editor. */
    @Serializable
    data object ProblemsDialog : Route

    /** Unsaved-changes exit guard dialog shown on Back from the editor. */
    @Serializable
    data object ExitGuardDialog : Route

    /** Discard-changes confirmation for closing the dirty tab at [index]. */
    @Serializable
    data class DiscardTabDialog(val index: Int) : Route

    /** New-file name entry for the tree node at [parentIndex] (null = project root). */
    @Serializable
    data class NewFileDialog(val parentIndex: Int?) : Route

    /** New-folder name entry for the tree node at [parentIndex] (null = project root). */
    @Serializable
    data class NewFolderDialog(val parentIndex: Int?) : Route

    /** Rename entry for the tree node at [index], seeded with its [current] name. */
    @Serializable
    data class RenameNodeDialog(val index: Int, val current: String) : Route

    /** Delete confirmation for the tree node at [index], named [name]. */
    @Serializable
    data class DeleteNodeDialog(val index: Int, val name: String) : Route

    /** New-branch name entry dialog over the git panel. */
    @Serializable
    data object NewBranchDialog : Route

    /** App-theme single-choice dialog over settings. */
    @Serializable
    data object ThemeChoiceDialog : Route

    /** Tab-width single-choice dialog over settings. */
    @Serializable
    data object TabWidthChoiceDialog : Route

    /** Editor-theme single-choice dialog over settings. */
    @Serializable
    data object EditorThemeChoiceDialog : Route

    /** Snippet add/edit dialog; [index] is -1 for a new snippet, else the edited index. */
    @Serializable
    data class SnippetEditDialog(val index: Int) : Route
}
