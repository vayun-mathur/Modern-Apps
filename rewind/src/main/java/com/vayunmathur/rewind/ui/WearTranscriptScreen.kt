package com.vayunmathur.rewind.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.ScalingLazyColumn
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.items
import com.vayunmathur.rewind.data.WearRewindStore

@Composable
fun WearTranscriptScreen(store: WearRewindStore) {
    val segments by store.segments.collectAsState()
    ScalingLazyColumn(Modifier.fillMaxSize()) {
        items(segments.takeLast(30).reversed()) { segment ->
            Text(segment.speaker + ": " + segment.text, style = MaterialTheme.typography.body2)
        }
    }
}
