package com.vayunmathur.openassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.wearlink.WearCurvedTitle
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.domain.WearQueryState

/**
 * The watch OpenAssistant's only screen: audio in, spoken answer out,
 * and no other interaction. One big filled circular mic button starts a
 * query; while listening the live partial transcript replaces the hint;
 * while the phone thinks the query captions the wait; the answer is
 * spoken and captioned small underneath, and tapping the button while
 * speaking stops the voice. There is deliberately no text field, no
 * reply affordance and no prompt list — voice is the only input.
 *
 * Stateless: the owning activity feeds it the pure query state plus the
 * conduit link state and takes the three possible taps back.
 */
@Composable
fun WearAssistantScreen(
    state: WearQueryState,
    linkState: WearLinkState,
    onMicTap: () -> Unit,
    onStopSpeakingTap: () -> Unit,
) {
    val speaking = state is WearQueryState.Speaking
    val busy = state is WearQueryState.Listening || state is WearQueryState.Thinking
    Scaffold(timeText = { WearCurvedTitle(title = stringResource(R.string.app_name)) }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = 34.dp, bottom = 20.dp, start = 20.dp, end = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = statusText(state, linkState),
                style = MaterialTheme.typography.body2,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            captionText(state)?.let { caption ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = caption,
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(14.dp))
            val buttonDesc = stringResource(if (speaking) R.string.cd_wear_stop else R.string.cd_wear_mic)
            Button(
                onClick = if (speaking) onStopSpeakingTap else onMicTap,
                enabled = !busy,
                colors = ButtonDefaults.primaryButtonColors(),
                modifier = Modifier
                    .size(72.dp)
                    .semantics { contentDescription = buttonDesc },
            ) {
                if (speaking) IconStop() else IconMic()
            }
        }
    }
}

@Composable
private fun statusText(
    state: WearQueryState,
    linkState: WearLinkState,
): String =
    when (state) {
        WearQueryState.Idle ->
            when (linkState) {
                is WearLinkState.Connected -> stringResource(R.string.wear_tap_to_talk)
                WearLinkState.NotInstalled -> stringResource(R.string.wear_watch_app_missing)
                else -> stringResource(R.string.wear_phone_unreachable)
            }
        is WearQueryState.Listening ->
            if (state.partial.isBlank()) stringResource(R.string.wear_listening) else state.partial
        is WearQueryState.Thinking -> stringResource(R.string.wear_thinking)
        is WearQueryState.Speaking -> stringResource(R.string.wear_speaking)
        is WearQueryState.Failed -> state.message
    }

/** Small on-screen caption: the query while thinking, the answer while/after speaking. */
private fun captionText(state: WearQueryState): String? =
    when (state) {
        is WearQueryState.Thinking -> state.query
        is WearQueryState.Speaking -> state.answer
        is WearQueryState.Failed -> state.answer
        else -> null
    }
