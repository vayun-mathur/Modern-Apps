package com.vayunmathur.watch.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.service.ConduitService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Status screen: link state, registered apps, watch faces, and watch bug report relay. */
@Composable
fun WatchWearStatusScreen(onOpenFaces: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snapshot by ConduitRuntime.state.collectAsState()
    var bugReportStatus by remember { mutableStateOf<String?>(null) }
    WatchWearStatusContent(
        snapshot = snapshot,
        onOpenFaces = onOpenFaces,
        bugReportStatus = bugReportStatus,
        onSendBugReport = {
            scope.launch {
                val sent = withContext(Dispatchers.IO) { ConduitService.sendBugReport(context) }
                bugReportStatus =
                    context.getString(
                        if (sent) R.string.bug_report_sent else R.string.bug_report_not_connected,
                    )
            }
        },
    )
}
