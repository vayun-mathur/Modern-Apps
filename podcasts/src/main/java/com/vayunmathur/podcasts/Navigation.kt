package com.vayunmathur.podcasts

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.PodcastsViewModel
import com.vayunmathur.podcasts.ui.PodcastsSafLaunchers
import com.vayunmathur.podcasts.ui.registerPodcastDetailEntries
import com.vayunmathur.podcasts.ui.registerPodcastDialogEntries
import com.vayunmathur.podcasts.ui.registerPodcastTabEntries

@Composable
fun Navigation(viewModel: PodcastsViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<Route>(Route.Loading, hasLoaded, target = { Route.Latest })

    // SAF pickers owned at Navigation level so Shows, Audiobooks, and Settings share one contract.
    val pickAudioFile =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) viewModel.dispatch(PodcastAction.ImportAudiobookFile(uri))
        }
    val pickAudioFolder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) viewModel.dispatch(PodcastAction.ImportAudiobookFolder(uri))
        }
    val pickOpmlImport =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) viewModel.dispatch(PodcastAction.ImportOpml(uri))
        }
    val pickOpmlExport =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
            if (uri != null) viewModel.dispatch(PodcastAction.ExportOpml(uri))
        }

    val launchers =
        PodcastsSafLaunchers(
            onImportAudiobookFile = { pickAudioFile.launch(arrayOf("audio/*", "application/octet-stream")) },
            onImportAudiobookFolder = { pickAudioFolder.launch(null) },
            onImportOpml = { pickOpmlImport.launch(arrayOf("text/xml", "application/xml", "text/x-opml", "*/*")) },
            onExportOpml = { pickOpmlExport.launch("podcasts-subscriptions.opml") },
        )

    MainNavigation(backStack) {
        registerPodcastTabEntries(backStack, state, viewModel::dispatch, launchers)
        registerPodcastDetailEntries(backStack, viewModel, state, viewModel::dispatch, launchers)
        registerPodcastDialogEntries(backStack, state, viewModel::dispatch)
    }
}
