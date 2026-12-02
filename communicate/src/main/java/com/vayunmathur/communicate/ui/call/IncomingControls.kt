package com.vayunmathur.communicate.ui.call

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconCallEnd
import com.vayunmathur.library.ui.MaterialTheme

/** Decline and answer, weighted equally but coloured oppositely so they cannot be confused. */
@Composable
internal fun IncomingControls(onAnswer: () -> Unit = { InAppCallRegistry.answer() }) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        CallAction(
            label = stringResource(R.string.call_decline),
            container = MaterialTheme.colorScheme.error,
            content = MaterialTheme.colorScheme.onError,
            size = PRIMARY_ACTION,
            onClick = { InAppCallRegistry.reject() },
        ) { IconCallEnd(tint = it) }
        CallAction(
            label = stringResource(R.string.call_answer),
            container = MaterialTheme.colorScheme.primary,
            content = MaterialTheme.colorScheme.onPrimary,
            size = PRIMARY_ACTION,
            onClick = onAnswer,
        ) { IconCall(tint = it) }
    }
}
