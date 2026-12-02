package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.R
import androidx.compose.runtime.Composable
import com.vayunmathur.findfamily.notifications.FindFamilyNotificationChannels
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.PersonActions
import com.vayunmathur.findfamily.platform.PersonUiState

@Composable
fun PersonDetailSheet(
    state: PersonUiState,
    actions: PersonActions,
    onShowNoShowAlert: () -> Unit = {},
) {
    val user = state.user
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp)) {
        UserCard(user, state.location, true) {}
        Spacer(Modifier.height(8.dp))
        // No per-person hide/sharing toggle on this page: people cannot be
        // hidden or removed from here. Use the Quick Settings tile to pause
        // sharing globally.
        if (user.id != Networking.userid) {
            // Per-person arrival/departure notification settings (issue #618). Each opens the
            // system channel settings so sound/vibration/DND can be tuned independently.
            val context = LocalContext.current
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    {
                        FindFamilyNotificationChannels.openChannelSettings(
                            context, user.id, user.name, arrival = true
                        )
                    },
                    Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.notification_settings_arrival))
                }
                OutlinedButton(
                    {
                        FindFamilyNotificationChannels.openChannelSettings(
                            context, user.id, user.name, arrival = false
                        )
                    },
                    Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.notification_settings_departure))
                }
            }
            Spacer(Modifier.height(4.dp))
            // No-show watch (issue 702): expected arrival that never happens.
            OutlinedButton(
                onShowNoShowAlert,
                Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.noshow_watch_button))
            }
            Spacer(Modifier.height(4.dp))
        }
        OutlinedButton(
            { actions.changeConnectedContact() },
            Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.change_connected_contact))
        }
    }
}
