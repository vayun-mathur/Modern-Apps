package com.vayunmathur.communicate.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.SmsMessage
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconSms
import com.vayunmathur.library.ui.Text

@Composable
internal fun MessagesContent(padding: PaddingValues, rows: List<SmsMessage>?) {
    when (rows) {
        null -> androidx.compose.foundation.layout.Box(Modifier.padding(padding)) { Text("Loading\u2026") }
        emptyList<SmsMessage>() -> EmptyState(
            title = stringResource(R.string.empty_messages),
            icon = { IconSms() },
            modifier = Modifier.padding(padding),
        )
        else -> DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(rows, key = { it.id }) { message ->
                    MessageBubble(message)
                }
            }
        }
    }
}
