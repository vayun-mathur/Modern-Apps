package com.vayunmathur.communicate.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import com.vayunmathur.communicate.data.SmsMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MessagesList(padding: PaddingValues, refresh: Int, load: suspend () -> List<SmsMessage>) {
    val messages = produceState<List<SmsMessage>?>(initialValue = null, refresh) {
        value = withContext(Dispatchers.IO) { load() }
    }
    MessagesContent(padding, messages.value)
}
