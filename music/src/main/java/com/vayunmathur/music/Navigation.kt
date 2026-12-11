package com.vayunmathur.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.music.platform.MusicViewModel
import com.vayunmathur.music.platform.SyncWorker
import com.vayunmathur.music.ui.registerMusicDetailEntries
import com.vayunmathur.music.ui.registerMusicDialogEntries
import com.vayunmathur.music.ui.registerMusicTabEntries

@Composable
fun Navigation(musicViewModel: MusicViewModel) {
    val context = LocalContext.current

    // Single kickoff for all four tabs, hoisted out of MusicTabsScreen now
    // that each tab is its own entry (doing it per-tab would fire it on
    // every tab switch).
    //
    // The refresh runs here rather than being left to WorkManager because this is the first point
    // at which the audio permission is definitely granted - PermissionsChecker gates the whole
    // navigation graph - and because going through the scheduler would put the list behind a job
    // dispatch for no reason. `enqueue` only registers the content-URI triggers that notice later
    // changes to the library.
    LaunchedEffect(Unit) {
        musicViewModel.refreshLibrary()
        SyncWorker.enqueue(context)
    }

    // Keep the songs StateFlow active while loading so transitioning from
    // Route.Loading to Route.Home sees populated rows on its very first frame.
    musicViewModel.music.collectAsState()
    val hasLoaded by musicViewModel.hasLoaded.collectAsState()

    // Start on Route.Loading until the first MediaStore read lands, then resolve
    // in place to Route.Home (the Songs tab).
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Home },
        )
    MainNavigation(backStack) {
        registerMusicTabEntries(backStack, musicViewModel)
        registerMusicDetailEntries(backStack, musicViewModel)
        registerMusicDialogEntries(backStack, musicViewModel)
    }
}
