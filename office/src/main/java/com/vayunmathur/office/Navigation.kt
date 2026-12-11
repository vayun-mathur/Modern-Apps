package com.vayunmathur.office

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.office.platform.OfficeViewModel
import com.vayunmathur.office.platform.clearDocument
import com.vayunmathur.office.platform.initSync
import com.vayunmathur.office.platform.loadDocument
import com.vayunmathur.office.platform.openOnlineDocument
import com.vayunmathur.office.ui.OfficeAppTheme
import com.vayunmathur.office.ui.OfficeEditorContent
import com.vayunmathur.office.ui.OfficeTabs

/** Root navigation graph: home tabs plus the document editor routes. */
@Composable
fun Navigation(viewModel: OfficeViewModel, activity: MainActivity, intentUri: Uri?, intentSeq: Int = 0) {
    val startedWithIntent = rememberSaveable { intentUri != null }
    var documentUri by rememberSaveable { mutableStateOf(intentUri) }
    var handledIntentSeq by rememberSaveable { mutableIntStateOf(intentSeq) }
    val state by viewModel.state.collectAsState()
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.OfflineHome },
        extra = if (intentUri != null) listOf(Route.OfflineEditor(intentUri.toString())) else emptyList(),
    )

    LaunchedEffect(Unit) { viewModel.initSync() }
    LaunchedEffect(intentSeq, intentUri) {
        if (intentSeq != handledIntentSeq && intentUri != null) {
            handledIntentSeq = intentSeq
            documentUri = intentUri
            viewModel.loadDocument(intentUri, activity.resolveDisplayName(activity, intentUri))
            if (backStack.backStack.lastOrNull() is Route.OfflineEditor) {
                backStack.setLast(Route.OfflineEditor(intentUri.toString()))
            } else {
                backStack.add(Route.OfflineEditor(intentUri.toString()))
            }
        }
    }
    LaunchedEffect(documentUri, state) {
        val uri = documentUri
        if (uri != null && state is OfficeViewModel.ViewState.Empty) {
            viewModel.loadDocument(uri, activity.resolveDisplayName(activity, uri))
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            activity.persistUriGrant(it)
            documentUri = it
            viewModel.loadDocument(it, activity.resolveDisplayName(activity, it))
            backStack.add(Route.OfflineEditor(it.toString()))
        }
    }

    fun leaveEditor() {
        if (startedWithIntent) {
            activity.finish()
        } else {
            documentUri = null
            viewModel.clearDocument()
            if (backStack.backStack.size > 1) backStack.pop()
        }
    }

    OfficeAppTheme {
        OfficeTabs(
            backStack = backStack,
            viewModel = viewModel,
            onOpenDocument = { filePickerLauncher.launch(activity.odfMimeTypes) },
            onNavigateEditor = { backStack.add(Route.OfflineEditor()) },
            onOpenOnlineDoc = { meta ->
                viewModel.openOnlineDocument(meta)
                backStack.add(Route.OnlineEditor(meta.docId))
            },
            editorContent = { OfficeEditorContent(state, viewModel, activity, backStack, ::leaveEditor) },
        )
    }
}
