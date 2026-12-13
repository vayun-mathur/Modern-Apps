package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.findfamily.notifications.FindFamilyNotificationChannels
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.PersonActions
import com.vayunmathur.findfamily.platform.PersonUiState

@Composable
fun PersonDetailSheet(
    state: PersonUiState,
    actions: PersonActions,
    onShowNoShowAlert: () -> Unit = {},
    onShowSecurityCode: () -> Unit = {},
    onDeletePerson: () -> Unit = {},
) {
    val user = state.user
    val selfUserId by Networking.useridFlow.collectAsState()
    // No navigationBarsPadding: the host sheet counts the navigation bar
    // once in its height and the panel's outer column (PersonSheet) owns
    // the single bottom inset; padding for it here counted it a second time.
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        // Header card is display-only here: the person is already selected, so
        // tapping it must not look like a dead button.
        UserCard(user, state.location, true, onClick = null)
        Spacer(Modifier.height(8.dp))
        // No per-person hide/sharing toggle on this page: people cannot be
        // hidden or removed from here. Use the Quick Settings tile to pause
        // sharing globally.
        if (selfUserId != 0L && user.id == selfUserId) {
            WatchDeviceCard(
                watchLocation = state.watchLocation,
                ringing = state.isRinging,
                onRingWatch = { actions.ringWatch() },
                onStopRinging = { actions.stopRinging() },
                onFindWatch = { actions.findWatch() },
            )
            Spacer(Modifier.height(4.dp))
        }
        if (user.id != selfUserId) {
            // No-show watch (issue 702): expected arrival that never happens.
            OutlinedButton(
                onShowNoShowAlert,
                Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.noshow_watch_button), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(4.dp))
        }
        OutlinedButton(
            { actions.changeConnectedContact() },
            Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.change_connected_contact), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (user.id != selfUserId) {
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onShowSecurityCode, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.security_code_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onDeletePerson, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.delete_person), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
