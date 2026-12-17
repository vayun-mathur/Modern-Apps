package com.vayunmathur.rewind.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.rewind.R
import com.vayunmathur.rewind.data.Segment
import com.vayunmathur.rewind.domain.DiarizedSegment
import com.vayunmathur.rewind.domain.Journal
import java.time.LocalDate

@Composable
fun JournalScreen(
    segments: List<Segment>,
    query: String,
    onQuery: (String) -> Unit,
    listening: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenDay: (Long) -> Unit,
    onOpenLogs: () -> Unit = {},
) {
    LazyListScaffold(
        title = stringResource(R.string.app_name),
        search = ScaffoldSearch(query, onQuery, stringResource(R.string.search)),
        floatingActionButton = {
            FloatingActionButton(onClick = { onToggle(!listening) }) {
                if (listening) IconStop() else IconMic()
            }
        },
    ) {
        item { androidx.compose.material3.TextButton(onClick = onOpenLogs) { Text("Watch logs") } }
        if (segments.isEmpty()) {
            item {
                EmptyState(
                    title = stringResource(if (query.isBlank()) R.string.journal_empty else R.string.no_matching),
                    message = if (query.isBlank()) stringResource(R.string.journal_empty_hint) else null,
                    modifier = Modifier.fillParentMaxSize(),
                )
            }
        }
        val days = Journal.group(segments.map { DiarizedSegment(it.startedAt, it.text, it.speaker, it.conversationId) })
            .toSortedMap(compareByDescending { it })
        items(days.entries.toList(), key = { it.key }) { entry ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(Spacing.md),
                onClick = { onOpenDay(entry.key) },
            ) {
                Column(Modifier.padding(Spacing.lg)) {
                    Text(LocalDate.ofEpochDay(entry.key).toString(), style = MaterialTheme.typography.titleMedium)
                    Text(entry.value.sumOf { it.size }.toString() + " segments", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

