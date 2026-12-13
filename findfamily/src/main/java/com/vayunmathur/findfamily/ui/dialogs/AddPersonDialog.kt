package com.vayunmathur.findfamily.ui.dialogs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.findfamily.platform.Platform
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.util.NavBackStack
import kotlin.time.Clock

private const val MAX_SAVED_PHOTO_CHARS = 32_768

private val BoundedPhotoSaver: Saver<String?, String> = Saver(
    save = { value -> if (value != null && value.length <= MAX_SAVED_PHOTO_CHARS) value else "" },
    restore = { saved -> saved.ifEmpty { null } },
)

@Composable
fun AddPersonDialog(
    backStack: NavBackStack<Route>,
    ffViewModel: FindFamilyViewModel,
    platform: Platform,
    id: Long?,
    fingerprint: String? = null,
) {
    val usersByID by ffViewModel.usersById.collectAsState()
    var contactName: String? by rememberSaveable { mutableStateOf(null) }
    var contactPhoto: String? by rememberSaveable(stateSaver = BoundedPhotoSaver) { mutableStateOf(null) }
    val requestPickContact = platform.requestPickContact { name, photo ->
        contactName = name
        contactPhoto = photo
    }
    var showOutdatedPeer by rememberSaveable { mutableStateOf(false) }
    var showKeyMismatch by rememberSaveable { mutableStateOf(false) }

    Dialog({backStack.pop()}) {
        if (id == null) {
            // Share mode: the only way to add someone is the invite link.
            // No manual FFID entry, no ID display — just copy the link.
            ShareLinkContent(onCopyLink = {
                platform.copy(Networking.inviteLink())
                backStack.pop()
            })
        } else {
            // Receive mode: pick a name for the person, nothing else.
            // Their FFID is never shown.
            val userStatus = usersByID[id]?.requestStatus
            AcceptPersonContent(
                contactName = contactName,
                isRequest = userStatus == RequestStatus.AWAITING_REQUEST,
                connectEnabled = contactName != null &&
                    userStatus != RequestStatus.MUTUAL_CONNECTION &&
                    userStatus != RequestStatus.AWAITING_RESPONSE,
                onPickContact = { requestPickContact() },
                onConnect = {
                    val name = contactName ?: return@AcceptPersonContent
                    val userToAdd = User(
                        name,
                        contactPhoto,
                        "Unknown Location",
                        true,
                        if (userStatus == RequestStatus.AWAITING_REQUEST) RequestStatus.MUTUAL_CONNECTION else RequestStatus.AWAITING_RESPONSE,
                        Clock.System.now(),
                        null,
                        id
                    )
                    ffViewModel.connectUser(
                        userToAdd,
                        fingerprint = fingerprint,
                        onNeedsUpdate = { showOutdatedPeer = true },
                        onKeyMismatch = { showKeyMismatch = true },
                        onDone = { backStack.pop() },
                    )
                },
            )
        }
    }

    if (showOutdatedPeer) {
        OutdatedPeerDialog(onDismiss = { showOutdatedPeer = false })
    }
    if (showKeyMismatch) {
        KeyMismatchDialog(onDismiss = { showKeyMismatch = false })
    }

}

/** Share content: a single Copy link button, nothing else. */
@Composable
internal fun ShareLinkContent(onCopyLink: () -> Unit) {
    Card {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.add_person_title), style = MaterialTheme.typography.headlineMedium)
            Button(onCopyLink, Modifier.fillMaxWidth()) {
                IconCopy()
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.copy_link), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Receive content: pick a name for the person, then request/accept. No FFID is shown. */
@Composable
internal fun AcceptPersonContent(
    contactName: String?,
    isRequest: Boolean,
    connectEnabled: Boolean,
    onPickContact: () -> Unit,
    onConnect: () -> Unit,
) {
    Card {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.add_person_title), style = MaterialTheme.typography.headlineMedium)

            val pickContactLabel = stringResource(R.string.pick_contact_action)
            OutlinedTextField(
                contactName ?: "",
                {},
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        onClick(label = pickContactLabel) {
                            onPickContact()
                            true
                        }
                    },
                interactionSource = interactionSourceClickable {
                    onPickContact()
                },
                label = { Text(stringResource(R.string.contact_name_label)) },
                singleLine = true,
                readOnly = true,
            )

            Button(
                onConnect,
                modifier = Modifier.fillMaxWidth(),
                enabled = connectEnabled
            ) {
                if (isRequest) {
                    Text(stringResource(R.string.accept_location_request), maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(stringResource(R.string.request_location), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * Decodes an uppercase Base26 invite ID. Strict on purpose: characters outside
 * `A`–`Z`, a value that would overflow, or one above [Long.MAX_VALUE] all throw
 * [IllegalArgumentException] rather than wrapping or mapping onto some other
 * person's ID. Callers handling typed or deep-linked input must sanitize /
 * `runCatching` — see [AddPersonDialog] and `MainActivity.parseAddDeepLink`.
 */
fun String.decodeBase26(): Long {
    var acc = 0uL
    for (c in this) {
    require(c in 'A'..'Z') { "invalid Base26 character: $c" }
    val digit = (c.code - 65).toULong()
    require(acc <= (ULong.MAX_VALUE - digit) / 26uL) { "Base26 value overflows" }
    acc = acc * 26uL + digit
    }
    require(acc <= Long.MAX_VALUE.toULong()) { "Base26 value out of range" }
    return acc.toLong()
}

fun Long.encodeBase26(): String = buildString {
    var remaining = this@encodeBase26.toULong()
    while (remaining > 0uL) {
    insert(0, ((remaining % 26uL) + 65uL).toInt().toChar())
    remaining /= 26uL
    }
}


