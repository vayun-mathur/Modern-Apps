package com.vayunmathur.communicate.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateCallLogEntry
import com.vayunmathur.communicate.data.CommunicateCallType
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.data.deviceCountryIso
import com.vayunmathur.communicate.data.formatUnsavedCallerDetails
import com.vayunmathur.communicate.domain.callDurationParts
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.launch
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconPersonAdd
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Call-log list, stateless: rows only. Split out so screenshot previews can
 * render entries without the call-log provider, the polling tick, or the
 * permission gates above. Deleting is navigation: [onDelete] asks the host
 * to push the `DeleteCallLogDialog` route for the entry — the confirmation
 * (and the delete itself) lives in that dialog destination, never in
 * `pendingDelete` state here.
 */
@Composable
fun CallLogsContent(
    entries: List<CommunicateCallLogEntry>,
    modifier: Modifier = Modifier,
    onCall: (CommunicateCallLogEntry) -> Unit,
    onDelete: (CommunicateCallLogEntry) -> Unit,
) {
    val context = LocalContext.current
    val defaultRegion = remember(context) { deviceCountryIso(context) }
    DesktopMaxWidthContainer(modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            items(entries, key = { it.id }) { entry ->
                CallLogRow(
                    entry = entry,
                    defaultRegion = defaultRegion,
                    onClick = { onCall(entry) },
                    onDelete = { onDelete(entry) },
                )
            }
        }
    }
}

@Composable
private fun CallLogRow(
    entry: CommunicateCallLogEntry,
    defaultRegion: String,
    onClick: () -> Unit,
    onDelete: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val title = entry.displayName ?: entry.phoneNumber
    val unsavedDetails = remember(entry.displayName, entry.phoneNumber, defaultRegion) {
        if (entry.displayName == null) {
            formatUnsavedCallerDetails(context, entry.phoneNumber, defaultRegion)
        } else {
            null
        }
    }
    val callBackLabel = stringResource(R.string.call_back, title)
    ListItem(
        content = {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(
                    title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (entry.type == CommunicateCallType.Missed) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false),
                )
                LineBadge(entry.line, modifier = Modifier.padding(start = 6.dp), subscriptionId = entry.subscriptionId)
            }
        },
        supportingContent = {
            val metaColor = if (entry.type == CommunicateCallType.Missed) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            Column {
                val subtitleLine = if (entry.displayName != null) entry.phoneNumber else unsavedDetails
                if (!subtitleLine.isNullOrBlank()) {
                    Text(
                        subtitleLine,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row {
                    Text(
                        entry.type.label(),
                        style = MaterialTheme.typography.labelSmall,
                        color = metaColor,
                        maxLines = 1,
                    )
                    Text(
                        " · ${formatDateTime(context, entry.timestampMillis)} · ",
                        style = MaterialTheme.typography.labelSmall,
                        color = metaColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        callDurationLabel(entry.durationSeconds),
                        style = MaterialTheme.typography.labelSmall,
                        color = metaColor,
                        maxLines = 1,
                    )
                }
            }
        },
        leadingContent = { IconForCallType(entry.type) },
        trailingContent = {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                com.vayunmathur.library.ui.IconButton(
                    onClick = onClick,
                    modifier = Modifier.semantics { contentDescription = callBackLabel },
                ) { IconCall() }
                com.vayunmathur.library.ui.OverflowMenu(icon = { IconMoreVert() }) {
                    // The provider already resolved a cached name for anyone saved, and withheld calls
                    // arrive as a placeholder with no digits — neither can be turned into a contact.
                    if (entry.displayName == null && entry.phoneNumber.any { it.isDigit() }) {
                        Item(
                            text = stringResource(R.string.contact_create_new),
                            leadingIcon = { IconPersonAdd() },
                            onClick = { ContactIntents.createNew(context, entry.phoneNumber) },
                        )
                        Item(
                            text = stringResource(R.string.contact_add_to_existing),
                            leadingIcon = { IconPerson() },
                            onClick = { ContactIntents.addToExisting(context, entry.phoneNumber) },
                        )
                    }
                    // Block this number (#955): individually blocked numbers
                    // are listed on the settings page, where they can be
                    // unblocked. Hidden callers have no number to block.
                    if (entry.phoneNumber.any { it.isDigit() }) {
                        Item(
                            text = stringResource(R.string.block_number),
                            onClick = {
                                scope.launch {
                                    val prefs = CommunicatePrefs.get(context)
                                    val stored = prefs.addBlockedNumber(entry.phoneNumber)
                                    if (stored != null) {
                                        AppMessages.show(context.getString(R.string.block_number_added, stored))
                                    }
                                }
                            },
                        )
                    }
                    Item(
                        text = stringResource(R.string.delete),
                        leadingIcon = { IconDelete() },
                        onClick = onDelete,
                    )
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun IconForCallType(type: CommunicateCallType) {
    val tint = if (type == CommunicateCallType.Missed) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    IconCall(tint = tint)
}

@Composable
private fun callDurationLabel(durationSeconds: Long): String {
    val parts = callDurationParts(durationSeconds)
    val shown = listOfNotNull(
        parts.hours?.let { pluralStringResource(R.plurals.duration_hours, it, it) },
        parts.minutes?.let { pluralStringResource(R.plurals.duration_minutes, it, it) },
        parts.seconds?.let { pluralStringResource(R.plurals.duration_seconds, it, it) },
    )
    return if (shown.size == 2) {
        stringResource(R.string.duration_two_units, shown[0], shown[1])
    } else {
        shown.first()
    }
}

@Composable
private fun CommunicateCallType.label(): String = when (this) {
    CommunicateCallType.Incoming -> stringResource(R.string.incoming_call)
    CommunicateCallType.Outgoing -> stringResource(R.string.outgoing_call)
    CommunicateCallType.Missed -> stringResource(R.string.missed_call)
    CommunicateCallType.Rejected -> stringResource(R.string.rejected_call)
    CommunicateCallType.Blocked -> stringResource(R.string.blocked_call)
    CommunicateCallType.Voicemail -> stringResource(R.string.voicemail_call)
    CommunicateCallType.Unknown -> stringResource(R.string.unknown_call)
}
