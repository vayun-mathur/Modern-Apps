package com.vayunmathur.findfamily.ui.dialogs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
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
    val selfUserId by Networking.useridFlow.collectAsState()
    val myEncodedId = selfUserId.encodeBase26()

    var userid: String by rememberSaveable(id) { mutableStateOf(id?.encodeBase26() ?: "") }
    var contactName: String? by rememberSaveable { mutableStateOf(null) }
    var contactPhoto: String? by rememberSaveable(stateSaver = BoundedPhotoSaver) { mutableStateOf(null) }
    val requestPickContact2 = platform.requestPickContact { name, photo ->
        contactName = name
        contactPhoto = photo
    }

    // Typed input is sanitized to uppercase A-Z below, but a value can still be
    // out of range (too long); never let decoding throw during composition.
    val parsedUserId = runCatching { userid.decodeBase26() }.getOrNull()
    val userStatus = parsedUserId?.let { usersByID[it]?.requestStatus }
    val context = LocalContext.current
    val shareInviteChooser = stringResource(R.string.share_invite_link_chooser)
    var showOutdatedPeer by rememberSaveable { mutableStateOf(false) }
    var showKeyMismatch by rememberSaveable { mutableStateOf(false) }

    Dialog({backStack.pop()}) {
        AddPersonContent(
            myId = myEncodedId,
            userid = userid,
            contactName = contactName,
            userStatus = userStatus,
            inviteReadOnly = id != null,
            onUseridChange = { userid = it.uppercase().filter { c -> c in 'A'..'Z' } },
            onCopyMyId = { platform.copy(myEncodedId) },
            onShareInvite = {
                ExternalIntents.shareText(context, Networking.inviteLink(), shareInviteChooser)
            },
            onPickContact = { requestPickContact2() },
            onConnect = {
                val targetId = parsedUserId ?: return@AddPersonContent
                val name = contactName ?: return@AddPersonContent
                val userToAdd = User(
                    name,
                    contactPhoto,
                    "Unknown Location",
                    true,
                    if (userStatus == RequestStatus.AWAITING_REQUEST) RequestStatus.MUTUAL_CONNECTION else RequestStatus.AWAITING_RESPONSE,
                    Clock.System.now(),
                    null,
                    targetId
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

    if (showOutdatedPeer) {
        OutdatedPeerDialog(onDismiss = { showOutdatedPeer = false })
    }
    if (showKeyMismatch) {
        KeyMismatchDialog(onDismiss = { showKeyMismatch = false })
    }

}

/**
 * Stateless add-person content: the route entry supplies the form values, the
 * typed id's request status, and callbacks, so previews render it with literals.
 */
@Composable
internal fun AddPersonContent(
    myId: String,
    userid: String,
    contactName: String?,
    userStatus: RequestStatus?,
    inviteReadOnly: Boolean,
    onUseridChange: (String) -> Unit,
    onCopyMyId: () -> Unit,
    onShareInvite: () -> Unit,
    onPickContact: () -> Unit,
    onConnect: () -> Unit,
) {
    val parsedUserId = runCatching { userid.decodeBase26() }.getOrNull()
    Card {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.add_person_title), style = MaterialTheme.typography.headlineMedium)

            val copyYourIdLabel = stringResource(R.string.copy_your_id_action)
            OutlinedTextField(
                myId,
                {},
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        onClick(label = copyYourIdLabel) {
                            onCopyMyId()
                            true
                        }
                    },
                interactionSource = interactionSourceClickable {
                    onCopyMyId()
                },
                label = { Text(stringResource(R.string.your_findfamily_id)) },
                trailingIcon = {
                    IconCopy()
                },
                singleLine = true,
                readOnly = true,
            )

            // Share sheet instead of copy/paste: sends an https link that bounces to
            // findfamily://add/<myId>, which prefills the recipient's Add
            // Person dialog. The web hop exists because many messengers won't linkify a bare
            // custom scheme. The id rides in the fragment, which browsers never send, so
            // the server sees only that some share page was opened.
            OutlinedButton(
                onShareInvite,
                Modifier.fillMaxWidth()
            ) {
                IconShare()
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.share_invite_link), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            OutlinedTextField(
                userid,
                // Invite IDs are uppercase Base26; normalize typed/pasted
                // input instead of decoding lowercase or symbols into a
                // different person's ID.
                onUseridChange,
                modifier = Modifier.fillMaxWidth(),
                readOnly = inviteReadOnly,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    imeAction = ImeAction.Done,
                ),
                label = { Text(stringResource(R.string.contact_findfamily_id)) },
                isError = userStatus == RequestStatus.MUTUAL_CONNECTION || userStatus == RequestStatus.AWAITING_RESPONSE,
                supportingText =
                    when (userStatus) {
                        RequestStatus.AWAITING_REQUEST -> { @Composable {Text(stringResource(R.string.status_awaiting_request))}}
                        RequestStatus.MUTUAL_CONNECTION -> {
                            if (userid == myId)
                                {@Composable {Text(stringResource(R.string.status_cannot_share_self))}}
                            else {@Composable {Text(stringResource(R.string.status_already_sharing))}}
                        }
                        RequestStatus.AWAITING_RESPONSE -> {@Composable {Text(stringResource(R.string.status_already_requested)) } }
                        else -> null
                    }
                )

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
                enabled = parsedUserId != null && userid.isNotBlank() && contactName != null && !(userStatus == RequestStatus.MUTUAL_CONNECTION || userStatus == RequestStatus.AWAITING_RESPONSE)
            ) {
                if (userStatus == RequestStatus.AWAITING_REQUEST) {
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


