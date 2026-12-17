package com.vayunmathur.rewind.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.Text
import com.vayunmathur.rewind.R
import com.vayunmathur.rewind.data.Segment

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

class MetadataPreviews {
    private val sample = Segment(id = 1, syncId = "a", startedAt = 1_792_782_600_000L, text = "Lets ship Rewind today.", speaker = "Speaker 1", conversationId = "conversation-0")

    @PreviewTest
    @Preview(name = "0-app-name", device = PHONE, group = "phone")
    @Composable
    fun PreviewAppName() { DynamicTheme(darkTheme = true) { Text(stringResource(R.string.app_name)) } }

    @PreviewTest
    @Preview(name = "1-journal", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewJournal() {
        DynamicTheme(darkTheme = true) {
            JournalScreen(listOf(sample), "", {}, false, {}, {}, {})
        }
    }

    @PreviewTest
    @Preview(name = "2-day", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewDay() {
        DynamicTheme(darkTheme = true) {
            DayScreen(20460, listOf(sample)) {}
        }
    }

    @PreviewTest
    @Preview(name = "4-watch-logs", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewWatchLogs() { DynamicTheme(darkTheme = true) { WatchLogsScreen(listOf(com.vayunmathur.library.wearlink.rewind.WearRewindLog(1_792_782_600_000L, "Capture", "segment speaker=Speaker 1 battery=80 wifi=wifi"))) } }

    @PreviewTest
    @Preview(name = "3-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun PreviewLoading() {
        DynamicTheme(darkTheme = true) {
            JournalScreen(emptyList(), "", {}, false, {}, {}, {})
        }
    }
}
