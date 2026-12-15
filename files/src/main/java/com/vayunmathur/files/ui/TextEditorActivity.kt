package com.vayunmathur.files.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.os.BundleCompat
import com.vayunmathur.files.R
import com.vayunmathur.files.intents.TextEditorIntentContract
import com.vayunmathur.files.intents.isSafeDocumentUri
import com.vayunmathur.files.platform.TextEditorViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

private const val KEY_ACTIVE_URI = "active_uri"
private val EDITOR_MAX_WIDTH = 840.dp

/** Built-in text editor for a single file Uri, with view/edit toggling and save-on-exit from edit mode. */
class TextEditorActivity : ComponentActivity() {
    private val viewModel: TextEditorViewModel by viewModels()
    private var activeUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val restoredUri =
            savedInstanceState
                ?.let {
                    BundleCompat.getParcelable(it, KEY_ACTIVE_URI, Uri::class.java)
                }?.takeIf { isSafeDocumentUri(this, it) }
        val uri = restoredUri ?: TextEditorIntentContract.parse(this, intent)?.uri
        if (uri == null) {
            finish()
            return
        }
        activeUri = uri
        viewModel.loadIfNeeded(uri)
        enableEdgeToEdge()
        setContent {
            DynamicTheme {
                activeUri?.let { currentUri ->
                    TextEditorScreen(currentUri, viewModel)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        activeUri?.let { outState.putParcelable(KEY_ACTIVE_URI, it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val uri = TextEditorIntentContract.parse(this, intent)?.uri ?: return
        setIntent(intent)
        if (uri != activeUri) {
            activeUri = uri
            viewModel.load(uri)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextEditorScreen(
    uri: Uri,
    viewModel: TextEditorViewModel,
) {
    val initialContent by viewModel.initialContent.collectAsState()
    val loadFailed by viewModel.loadFailed.collectAsState()
    val content = initialContent
    val title = uri.lastPathSegment ?: stringResource(R.string.type_file)
    if (loadFailed) {
        // Never present a failed read as an editable empty file: saving from
        // here would overwrite the unread original with whatever is typed.
        TextEditorLoadFailedScreen(title = title)
    } else if (content == null) {
        // Loading: render the bar only so the screen isn't blank during async read.
        AppScaffold(
            title = title,
        ) { }
    } else {
        key(uri) {
            TextEditorLoaded(uri, title, content, viewModel)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TextEditorLoadFailedScreen(title: String) {
    AppScaffold(
        title = title,
    ) { paddingValues ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(paddingValues),
            maxWidth = EDITOR_MAX_WIDTH,
        ) {
            ErrorState(
                title = stringResource(R.string.editor_load_failed),
            )
        }
    }
}

@Composable
private fun TextEditorLoaded(
    uri: Uri,
    title: String,
    initialContent: String,
    viewModel: TextEditorViewModel,
) {
    val saveFailed by viewModel.saveFailed.collectAsState()
    TextEditorLoadedContent(
        title = title,
        initialContent = initialContent,
        saveFailed = saveFailed,
        stateKey = uri.toString(),
        onSave = { viewModel.save(uri, it) },
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TextEditorLoadedContent(
    title: String,
    initialContent: String,
    saveFailed: Boolean,
    onSave: (String) -> Unit,
    stateKey: String = title,
    initialEditing: Boolean = false,
) {
    val state = rememberTextFieldState(initialText = initialContent)
    var isEditing by rememberSaveable(stateKey) { mutableStateOf(initialEditing) }
    val doneEditingLabel = stringResource(R.string.cd_done_editing)

    AppScaffold(
        title = title,
        actions = {
            val isUnchangedInEdit = isEditing && initialContent == state.text.toString()
            IconButton(
                onClick = {
                    if (isEditing && state.text.toString() != initialContent) {
                        onSave(state.text.toString())
                    }
                    isEditing = !isEditing
                },
                modifier =
                    if (isUnchangedInEdit) {
                        Modifier.semantics { contentDescription = doneEditingLabel }
                    } else {
                        Modifier
                    },
            ) {
                if (isEditing) {
                    if (initialContent == state.text.toString()) {
                        IconVisible()
                    } else {
                        IconSave()
                    }
                } else {
                    IconEdit()
                }
            }
        },
    ) { paddingValues ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(paddingValues),
            maxWidth = EDITOR_MAX_WIDTH,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (saveFailed) {
                    Text(
                        stringResource(R.string.editor_save_failed),
                        color = MaterialTheme.colorScheme.error,
                        modifier =
                            Modifier
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
                BasicTextField(
                    state = state,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                    readOnly = !isEditing,
                    textStyle =
                        MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    lineLimits = TextFieldLineLimits.Default,
                    scrollState = rememberScrollState(),
                )
            }
        }
    }
}
