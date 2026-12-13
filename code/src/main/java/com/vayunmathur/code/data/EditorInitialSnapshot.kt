package com.vayunmathur.code.data

import androidx.datastore.preferences.core.Preferences
import com.vayunmathur.code.domain.UserSnippet
import com.vayunmathur.code.domain.syntax.EditorThemes
import kotlinx.coroutines.flow.first

/**
 * Single-pass snapshot of all persisted editor settings, git credentials, saved folder, and
 * session state decoded from one DataStore read.
 */
data class EditorInitialSnapshot(
    val folderPath: String?,
    val softWrap: Boolean,
    val fontSize: Int,
    val tabWidth: Int,
    val themeMode: String,
    val autoIndent: Boolean,
    val autoCloseBrackets: Boolean,
    val autoSave: Boolean,
    val trimTrailingOnSave: Boolean,
    val finalNewlineOnSave: Boolean,
    val editorTheme: String,
    val experimentalEditor: Boolean,
    val showWhitespace: Boolean,
    val showIndentGuides: Boolean,
    val showMinimap: Boolean,
    val gitUsername: String,
    val gitToken: String,
    val gitAuthorName: String,
    val gitAuthorEmail: String,
    val recentFiles: List<String>,
    val userSnippets: List<UserSnippet>,
    val foldState: Map<String, List<Int>>,
    val sessionPaths: List<String>,
    val sessionCurrent: String?,
)

/** Reads all persisted preferences, folder, and session keys in one DataStore snapshot pass. */
suspend fun EditorPrefs.readInitialSnapshot(): EditorInitialSnapshot =
    safeData.first().toInitialSnapshot(decodeGitToken)

internal fun Preferences.toInitialSnapshot(decodeGitToken: (String) -> String): EditorInitialSnapshot =
    EditorInitialSnapshot(
        folderPath = this[EditorPrefs.FOLDER_PATH_KEY],
        softWrap = boolPref(EditorPrefs.SOFT_WRAP_KEY),
        fontSize = decodeFontSize(this[EditorPrefs.FONT_SIZE_KEY]),
        tabWidth = decodeTabWidth(this[EditorPrefs.TAB_WIDTH_KEY]),
        themeMode = decodeThemeMode(this[EditorPrefs.THEME_MODE_KEY]),
        autoIndent = boolPref(EditorPrefs.AUTO_INDENT_KEY, default = true),
        autoCloseBrackets = boolPref(EditorPrefs.AUTO_CLOSE_KEY, default = true),
        autoSave = boolPref(EditorPrefs.AUTO_SAVE_KEY),
        trimTrailingOnSave = boolPref(EditorPrefs.TRIM_TRAILING_KEY),
        finalNewlineOnSave = boolPref(EditorPrefs.FINAL_NEWLINE_KEY),
        editorTheme = decodeEditorTheme(this[EditorPrefs.EDITOR_THEME_KEY]),
        experimentalEditor = boolPref(EditorPrefs.EXPERIMENTAL_EDITOR_KEY),
        showWhitespace = boolPref(EditorPrefs.SHOW_WHITESPACE_KEY),
        showIndentGuides = boolPref(EditorPrefs.SHOW_INDENT_GUIDES_KEY),
        showMinimap = boolPref(EditorPrefs.SHOW_MINIMAP_KEY),
        gitUsername = stringPref(EditorPrefs.GIT_USERNAME_KEY),
        gitToken = decodeGitToken(stringPref(EditorPrefs.GIT_TOKEN_KEY)),
        gitAuthorName = stringPref(EditorPrefs.GIT_AUTHOR_NAME_KEY),
        gitAuthorEmail = stringPref(EditorPrefs.GIT_AUTHOR_EMAIL_KEY),
        recentFiles = decodePathList(this[EditorPrefs.RECENT_FILES_KEY]),
        userSnippets = decodeSnippets(this[EditorPrefs.USER_SNIPPETS_KEY]),
        foldState = decodeFoldState(this[EditorPrefs.FOLD_STATE_KEY]),
        sessionPaths = decodePathList(this[EditorPrefs.SESSION_PATHS_KEY]),
        sessionCurrent = this[EditorPrefs.SESSION_CURRENT_KEY],
    )

private fun Preferences.boolPref(
    key: Preferences.Key<Boolean>,
    default: Boolean = false,
): Boolean = this[key] ?: default

private fun Preferences.stringPref(key: Preferences.Key<String>): String = this[key].orEmpty()

internal fun decodeFontSize(raw: Int?): Int {
    val value = raw ?: EditorPrefs.DEFAULT_FONT_SIZE
    return if (value in EditorPrefs.MIN_FONT_SIZE..EditorPrefs.MAX_FONT_SIZE) {
        value
    } else {
        EditorPrefs.DEFAULT_FONT_SIZE
    }
}

internal fun decodeTabWidth(raw: Int?): Int {
    val value = raw ?: EditorPrefs.DEFAULT_TAB_WIDTH
    return if (value in EditorPrefs.VALID_TAB_WIDTHS) value else EditorPrefs.DEFAULT_TAB_WIDTH
}

internal fun decodeThemeMode(raw: String?): String {
    val value = raw ?: EditorPrefs.THEME_SYSTEM
    return if (value in EditorPrefs.VALID_THEME_MODES) value else EditorPrefs.THEME_SYSTEM
}

internal fun decodeEditorTheme(raw: String?): String {
    val value = raw ?: EditorThemes.DEFAULT
    return if (value in EditorPrefs.VALID_EDITOR_THEMES) value else EditorThemes.DEFAULT
}

internal fun decodePathList(raw: String?): List<String> = raw?.split("\n")?.filter { it.isNotEmpty() } ?: emptyList()
