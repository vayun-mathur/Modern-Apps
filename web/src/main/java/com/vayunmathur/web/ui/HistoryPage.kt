package com.vayunmathur.web.ui

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.Route
import com.vayunmathur.web.data.HistoryEntry
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.externalIntentUrl
import java.util.Date
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** History host: groups entries by date and renders [HistoryContent]. */
@Composable
fun HistoryPage(
    viewModel: WebViewModel,
    backStack: NavBackStack<Route>,
    onRequestClearHistory: () -> Unit = { backStack.add(Route.ClearHistoryDialog) },
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoadedHistory.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val grouped = remember(history, context) {
        groupHistoryByDate(context, history)
    }
    HistoryContent(
        grouped = grouped,
        historyEmpty = history.isEmpty(),
        hasLoaded = hasLoaded,
        onNavigateBack = { backStack.pop() },
        onOpen = { entry ->
            viewModel.externalIntentUrl(entry.url)
            backStack.pop()
        },
        onRequestClearHistory = onRequestClearHistory,
    )
}

private fun groupHistoryByDate(context: Context, entries: List<HistoryEntry>): List<Pair<String, List<HistoryEntry>>> {
    val tz = TimeZone.currentSystemDefault()
    val now = Instant.fromEpochMilliseconds(System.currentTimeMillis()).toLocalDateTime(tz).date
    return entries.groupBy { entry ->
        val date = Instant.fromEpochMilliseconds(entry.visitedAt).toLocalDateTime(tz).date
        when (now.toEpochDays() - date.toEpochDays()) {
            0L, 1L -> DateUtils.getRelativeTimeSpanString(
                entry.visitedAt,
                System.currentTimeMillis(),
                DateUtils.DAY_IN_MILLIS,
            ).toString()
            else -> DateFormat.getMediumDateFormat(context).format(Date(entry.visitedAt))
        }
    }.toList()
}
