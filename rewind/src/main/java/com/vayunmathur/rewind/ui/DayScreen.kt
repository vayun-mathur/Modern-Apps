package com.vayunmathur.rewind.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.rewind.data.Segment
import com.vayunmathur.rewind.domain.DiarizedSegment
import com.vayunmathur.rewind.domain.Journal
import java.time.LocalDate

@Composable
fun DayScreen(epochDay: Long, segments: List<Segment>, onBack: () -> Unit) {
    val conversations = Journal.group(segments.map { DiarizedSegment(it.startedAt, it.text, it.speaker, it.conversationId) })[epochDay].orEmpty()
    LazyListScaffold(title = LocalDate.ofEpochDay(epochDay).toString()) {
        conversations.forEachIndexed { index, conversation ->
            item(key = "c$index") { Text("Conversation ${index + 1}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(Spacing.lg)) }
            items(conversation, key = { it.startedAt }) { segment ->
                Column(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs)) {
                    Text(segment.speaker, style = MaterialTheme.typography.labelMedium)
                    Text(segment.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
