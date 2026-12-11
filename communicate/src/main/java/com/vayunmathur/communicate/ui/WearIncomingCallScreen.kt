package com.vayunmathur.communicate.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.WearCommunicateStore
import com.vayunmathur.library.ui.IconCallEnd
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.wearlink.WearDeleteButton
import com.vayunmathur.library.wearlink.communicate.WearIncomingCall

/**
 * Incoming-call alert. Decline only: answering on the watch is not offered
 * because watch audio routing is not guaranteed for these lines, so no
 * Answer control is shown at all. Dismiss closes the watch overlay without
 * rejecting the call on the phone.
 */
@Composable
fun WearIncomingCallScreen(
    store: WearCommunicateStore,
    call: WearIncomingCall,
    onDone: () -> Unit,
) {
    WearIncomingCallContent(
        call = call,
        onDecline = {
            store.queueDeclineCall(call)
            onDone()
        },
        onDone = onDone,
    )
}

/** Stateless incoming-call behind [WearIncomingCallScreen]: call is a parameter for previews. */
@Composable
internal fun WearIncomingCallContent(call: WearIncomingCall, onDecline: () -> Unit, onDone: () -> Unit) {
    ScalingLazyColumn(
        state = rememberScalingLazyListState(),
        autoCentering = AutoCenteringParams(itemIndex = 0),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Text(
                stringResource(R.string.wear_incoming_call),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .semantics {
                        heading()
                        liveRegion = LiveRegionMode.Assertive
                    },
            )
        }
        item {
            Text(
                call.displayName.ifBlank { call.line.name },
                style = MaterialTheme.typography.body1,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        item {
            Text(
                stringResource(R.string.wear_answer_on_phone),
                style = MaterialTheme.typography.body2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        item {
            Chip(
                onClick = onDone,
                label = { Text(stringResource(R.string.wear_dismiss), maxLines = 1) },
                icon = { IconClose(tint = LocalContentColor.current) },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
        item {
            WearDeleteButton(
                label = stringResource(R.string.wear_decline),
                onClick = onDecline,
                icon = { IconCallEnd(tint = LocalContentColor.current) },
            )
        }
    }
}
