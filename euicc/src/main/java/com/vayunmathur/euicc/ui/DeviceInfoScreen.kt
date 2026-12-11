package com.vayunmathur.euicc.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.Route
import com.vayunmathur.euicc.platform.EuiccScreenState
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.ui.R as UiR

/**
 * The eUICC's own identity - EID and SGP.22 version - plus any notifications it is still
 * holding.
 *
 * Notifications live here rather than on the home screen because they are a protocol
 * detail: the eUICC queues one per install/enable/disable/delete for delivery back to the
 * SM-DP+, and a user reading a list of their SIMs has no use for them. They are surfaced
 * at all because a stuck notification is worth being able to see and clear.
 */
@Composable
fun DeviceInfoScreen(state: EuiccScreenState, backStack: NavBackStack<Route>, onRemoveNotification: (Int) -> Unit) {
    val eid = state.eid

    DetailScaffold(
        title = stringResource(R.string.device_info_title),
        backStack = backStack,
        isRefreshing = state.loading,
    ) {
        state.error?.let { error ->
            Text(
                error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(vertical = Spacing.sm)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        SettingsSection(title = stringResource(R.string.euicc_info_title)) {
            SettingsRow(
                title = stringResource(R.string.eid_number),
                supportingText = eid ?: stringResource(R.string.eid_not_found),
                enabled = eid != null,
                onClick = if (eid != null) ({ backStack.add(Route.EidDialog(eid)) }) else null,
            )
            SettingsRow(
                title = stringResource(R.string.sgp22_version),
                supportingText = state.info?.svn?.ifEmpty { null }
                    ?: stringResource(UiR.string.unknown),
            )
        }
        SettingsSection(title = stringResource(R.string.notifications_title)) {
            if (state.notifications.isEmpty()) {
                SettingsRow(title = stringResource(R.string.no_notifications), enabled = false)
            } else {
                for (note in state.notifications) {
                    val removeDescription = stringResource(
                        R.string.remove_notification_description,
                        note.seqNumber,
                        note.operation,
                    )
                    SettingsRow(
                        title = stringResource(R.string.notification_title, note.seqNumber, note.operation),
                        supportingText = note.address.ifBlank { null },
                        trailingContent = {
                            TextButton(
                                onClick = { onRemoveNotification(note.seqNumber) },
                                enabled = !state.loading,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics { contentDescription = removeDescription },
                            ) { Text(stringResource(UiR.string.remove)) }
                        },
                    )
                }
            }
        }
    }
}
