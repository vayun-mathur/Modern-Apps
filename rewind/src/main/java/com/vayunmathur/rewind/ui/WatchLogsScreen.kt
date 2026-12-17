package com.vayunmathur.rewind.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.wearlink.rewind.WearRewindLog
import java.time.Instant
import java.time.ZoneId

/** Phone-side watch diagnostics: logs forwarded from the watch over the conduit (may ride Wi-Fi). */
@Composable
fun WatchLogsScreen(logs: List<WearRewindLog>) {
    LazyListScaffold(title = "Watch logs") {
        if (logs.isEmpty()) {
            item { Text("No watch logs yet", modifier = Modifier.padding(Spacing.lg)) }
        }
        items(logs.reversed(), key = { it.atMillis }) { entry ->
            androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs)) {
                Text(
                    Instant.ofEpochMilli(entry.atMillis).atZone(ZoneId.systemDefault()).toLocalTime().toString() + " " + entry.tag,
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(entry.message, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
