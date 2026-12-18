package com.vayunmathur.rewind

import android.Manifest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.library.ui.rememberPermissionRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.rewind.platform.RewindViewModel
import com.vayunmathur.rewind.sync.WearRewindBridge
import com.vayunmathur.rewind.ui.DayScreen
import com.vayunmathur.rewind.ui.JournalScreen
import com.vayunmathur.rewind.ui.WatchLogsScreen

@Composable
fun Navigation(vm: RewindViewModel) {
    val context = LocalContext.current
    val loaded by vm.hasLoaded.collectAsStateWithLifecycle()
    val segs by vm.segments.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val listening by vm.captureEnabled.collectAsStateWithLifecycle()
    val filtered = remember(segs, query) {
        if (query.isBlank()) segs else segs.filter { it.text.contains(query, true) || it.speaker.contains(query, true) }
    }
    val requestMic = rememberPermissionRequest(Manifest.permission.RECORD_AUDIO) { granted -> if (granted) vm.setCapture(true) }
    LaunchedEffect(Unit) { requestMic() }
    val stack = rememberLoadingNavBackStack<Route>(Route.Loading, loaded, { Route.Journal })
    MainNavigation(stack) {
        entry<Route.Loading>(metadata = LoadingPage()) { JournalScreen(emptyList(), "", {}, listening, vm::setCapture, {}, {}) }
        entry<Route.Journal>(metadata = ListPage()) {
            JournalScreen(filtered, query, vm::setQuery, listening, vm::setCapture, { stack.add(Route.Day(it)) }, { stack.add(Route.WatchLogs) })
        }
        entry<Route.Day>(metadata = DetailPage()) { DayScreen(it.epochDay, segs) { stack.pop() } }
        entry<Route.WatchLogs>(metadata = DetailPage()) { WatchLogsScreen(WearRewindBridge.readWatchLogs(context)) }
    }
}
