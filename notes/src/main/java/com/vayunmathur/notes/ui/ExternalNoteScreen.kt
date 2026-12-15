package com.vayunmathur.notes.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.OdfMarkdownEditor
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.notes.R
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.platform.NotesViewModel

private const val MAX_SAVEABLE_CONTENT_CHARS = 64_000

/**
 * Saves edited external markdown in the instance-state Bundle only when it fits comfortably
 * below the Binder transaction ceiling; larger files restore as null and reload from disk.
 */
private val boundedContentSaver = Saver<String?, String>(
    save = { value -> value?.takeIf { it.length <= MAX_SAVEABLE_CONTENT_CHARS } },
    restore = { it },
)

/**
 * Standalone markdown editor for a file opened from outside the app (VIEW/EDIT/SEND).
 *
 * The file is NOT added to the app database on open. It behaves like a normal
 * markdown file editor: edits are held in memory and written back to the original
 * file only when the user taps Save. An explicit "Add to app" action imports the
 * current content as a real note and opens it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExternalNoteScreen(
    backStack: NavBackStack<Route>,
    notesViewModel: NotesViewModel,
    uri: String,
) {
    val messenger = rememberMessenger()
    val readFailedMsg = stringResource(R.string.external_read_failed)
    val savedMsg = stringResource(R.string.external_saved)
    val saveFailedMsg = stringResource(R.string.external_save_failed)

    var title by rememberSaveable(uri) { mutableStateOf("") }
    var content by rememberSaveable(uri, stateSaver = boundedContentSaver) { mutableStateOf<String?>(null) }
    var isSaving by remember(uri) { mutableStateOf(false) }
    var isAdding by remember(uri) { mutableStateOf(false) }
    val loaded = content != null

    LaunchedEffect(uri) {
        if (content != null) return@LaunchedEffect
        val result = notesViewModel.readExternal(uri)
        if (result == null) {
            // Post via AppMessages so the snackbar survives the immediate pop below.
            AppMessages.show(readFailedMsg)
            if (backStack.backStack.lastOrNull() == Route.ExternalNote(uri)) {
                backStack.pop()
            }
            return@LaunchedEffect
        }
        title = result.title
        content = result.content
    }

    ExternalNoteContent(
        title = title,
        content = content,
        isSaving = isSaving,
        isAdding = isAdding,
        onNavigateBack = { backStack.pop() },
        onSave = {
            val body = content ?: return@ExternalNoteContent
            isSaving = true
            notesViewModel.saveExternal(uri, body) { ok ->
                isSaving = false
                messenger.show(if (ok) savedMsg else saveFailedMsg)
            }
        },
        onAddToApp = {
            val body = content ?: return@ExternalNoteContent
            isAdding = true
            notesViewModel.addExternalToApp(title, body) { id ->
                isAdding = false
                if (backStack.backStack.lastOrNull() == Route.ExternalNote(uri)) {
                    backStack.pop()
                    backStack.pushOrReplace(Route.Note(id))
                }
            }
        },
        onContentChange = { content = it },
    )
}

/**
 * Stateless body behind [ExternalNoteScreen] so Compose previews can render an
 * external markdown file without a ViewModel or content URI.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExternalNoteContent(
    title: String,
    content: String?,
    isSaving: Boolean,
    isAdding: Boolean,
    onNavigateBack: () -> Unit,
    onSave: () -> Unit,
    onAddToApp: () -> Unit,
    onContentChange: (String) -> Unit,
    snackbarHost: (@Composable () -> Unit)? = null,
) {
    val loaded = content != null
    AppScaffold(
        isRefreshing = !loaded,
        title = title.ifBlank { stringResource(R.string.title) },
        onNavigateBack = onNavigateBack,
        snackbarHost = snackbarHost,
        actions = {
            // Disabled until loaded so tapping Save mid-load never truncates
            // the external file to an empty string.
            IconButton(
                onClick = onSave,
                enabled = loaded && !isSaving,
            ) { IconSave() }
            IconButton(
                onClick = onAddToApp,
                enabled = loaded && !isAdding,
            ) { IconAdd() }
        },
    ) { paddingValues ->
        if (content != null) {
            DesktopMaxWidthContainer(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
                OdfMarkdownEditor(
                    initialMarkdown = content,
                    onMarkdownChanged = onContentChange,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            Box(Modifier.fillMaxSize().padding(paddingValues))
        }
    }
}
