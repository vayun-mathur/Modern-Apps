package com.vayunmathur.contacts.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.vayunmathur.contacts.platform.PackageUtils
import com.vayunmathur.contacts.platform.WearDeviceCapabilities
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconMail
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.ui.IconSms
import com.vayunmathur.library.ui.IconVideoCamera
import com.vayunmathur.library.wearlink.wearDeleteItem
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.contacts.sync.WearLinkBridge
import com.vayunmathur.contacts.sync.WearWatchStatePublisher
import com.vayunmathur.library.wearlink.contacts.WearAction
import com.vayunmathur.library.wearlink.contacts.WearActionOption
import com.vayunmathur.library.wearlink.contacts.WearActionPolicy
import com.vayunmathur.library.wearlink.contacts.WearContact
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import com.vayunmathur.library.wearlink.contacts.WearHandoffRequest
import kotlinx.coroutines.launch

/**
 * Contact detail from the local copy: photo (letter avatar fallback),
 * phones/emails as text, plus only the call/message/video/email actions
 * this watch can actually complete (see [WearActionPolicy]) — the same
 * four actions and messenger platforms as the phone detail header. A
 * contact with no completable action shows no buttons — never a dead tap.
 */
@Composable
fun WearContactDetailScreen(
    contact: WearContact,
    capabilities: WearDeviceCapabilities,
    onDeleted: () -> Unit = {},
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val actions = WearActionPolicy.actionsFor(
        contact = contact,
        hasTelephony = capabilities.canCallOnWatch,
        hasSmsHandler = capabilities.hasSmsHandler,
        hasEmailHandler = capabilities.hasEmailHandler,
        phoneReachable = capabilities.phoneReachable,
        hasVideoHandler = capabilities.hasVideoHandler,
    )
    Scaffold(timeText = { TimeText() }) {
        ScalingLazyColumn {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    WearContactAvatar(contact, Modifier.size(56.dp))
                }
            }
            item {
                Text(
                    text = contact.name,
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            // Phones/emails are display text, not chips: a Chip with an empty
            // onClick looks tappable but does nothing (this screen's own rule
            // is "never a dead tap"). Long values wrap instead of truncating.
            items(contact.phones) { phone ->
                Text(
                    text = phone,
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
            items(contact.emails) { email ->
                Text(
                    text = email,
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
            items(actions) { option ->
                Chip(
                    onClick = {
                        runAction(context, option, contact) { request ->
                            scope.launch {
                                WearWatchStatePublisher.requestHandoff(context, request)
                            }
                        }
                    },
                    label = { Text(actionLabel(option), maxLines = 1) },
                    icon = { actionIcon(option) },
                    colors = ChipDefaults.primaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            wearOpenOnPhoneItem(
                onClick = {
                    scope.launch {
                        WearLinkBridge.get(context)
                            .sendMessage("/contacts/open-on-phone", ByteArray(0))
                    }
                },
                icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
            )
            if (confirmingDelete) {
                item {
                    Chip(
                        onClick = {
                            scope.launch {
                                WearWatchStatePublisher.requestDelete(context, contact.id)
                            }
                            onDeleted()
                        },
                        label = { Text("Confirm delete", maxLines = 1) },
                        icon = { IconDelete(tint = LocalContentColor.current) },
                        colors = ChipDefaults.primaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                }
                item {
                    Chip(
                        onClick = { confirmingDelete = false },
                        label = { Text("Cancel", maxLines = 1) },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                }
            } else {
                wearDeleteItem(
                    label = "Delete contact",
                    onClick = { confirmingDelete = true },
                    icon = { IconDelete(tint = LocalContentColor.current) },
                )
            }
        }
    }
}

/** Leading glyph for one comm action; tinted with the chip's content color by the caller seam. */
@Composable
private fun actionIcon(option: WearActionOption) {
    val tint = LocalContentColor.current
    when (option.action) {
        WearAction.CALL_ON_WATCH, WearAction.CALL_VIA_PHONE -> IconCall(tint = tint)
        WearAction.MESSAGE_ON_WATCH, WearAction.MESSAGE_VIA_PHONE -> IconSms(tint = tint)
        WearAction.VIDEO_ON_WATCH, WearAction.VIDEO_VIA_PHONE -> IconVideoCamera(tint = tint)
        WearAction.EMAIL_ON_WATCH, WearAction.EMAIL_VIA_PHONE -> IconMail(tint = tint)
    }
}

private fun platformLabel(platform: String): String? = when (platform) {
    WearContactsProtocol.PLATFORM_SIGNAL -> "Signal"
    WearContactsProtocol.PLATFORM_WHATSAPP -> "WhatsApp"
    WearContactsProtocol.PLATFORM_TELEGRAM -> "Telegram"
    WearContactsProtocol.PLATFORM_MEET -> "Meet"
    else -> null
}

private fun actionLabel(option: WearActionOption): String {
    val platform = platformLabel(option.platform)
    val base = when (option.action) {
        WearAction.CALL_ON_WATCH -> "Call"
        WearAction.CALL_VIA_PHONE -> "Call via phone"
        WearAction.MESSAGE_ON_WATCH -> "Message"
        WearAction.MESSAGE_VIA_PHONE -> "Message via phone"
        WearAction.VIDEO_ON_WATCH -> "Video call"
        WearAction.VIDEO_VIA_PHONE -> "Video via phone"
        WearAction.EMAIL_ON_WATCH -> "Email"
        WearAction.EMAIL_VIA_PHONE -> "Email via phone"
    }
    // System actions read plainly; a messenger platform is named so the
    // watch user knows which app will open on the phone (or here).
    return if (platform == null) base else "$base · $platform"
}

private fun runAction(
    context: android.content.Context,
    option: WearActionOption,
    contact: WearContact,
    onHandoff: (WearHandoffRequest) -> Unit,
) {
    val phone = contact.phones.firstOrNull().orEmpty()
    when (option.action) {
        WearAction.CALL_ON_WATCH -> {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.CALL_PHONE,
            ) == PackageManager.PERMISSION_GRANTED
            val intent = Intent(
                if (granted) Intent.ACTION_CALL else Intent.ACTION_DIAL,
                Uri.parse("tel:${Uri.encode(phone)}"),
            )
            runCatching { context.startActivity(intent) }
        }
        WearAction.MESSAGE_ON_WATCH -> runCatching {
            context.startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(phone)}")),
            )
        }
        WearAction.VIDEO_ON_WATCH -> runCatching {
            // Policy emits this only for Meet with a probed handler.
            context.startActivity(
                Intent("com.google.android.apps.tachyon.action.CALL").apply {
                    data = Uri.parse("tel:${Uri.encode(phone)}")
                    setPackage(PackageUtils.GOOGLE_MEET_PACKAGE)
                },
            )
        }
        WearAction.EMAIL_ON_WATCH -> runCatching {
            context.startActivity(
                Intent(
                    Intent.ACTION_SENDTO,
                    Uri.parse("mailto:${contact.emails.firstOrNull().orEmpty()}"),
                ),
            )
        }
        WearAction.CALL_VIA_PHONE -> onHandoff(
            WearHandoffRequest(
                WearHandoffRequest.KIND_CALL, phone, option.platform, contact.id,
            ),
        )
        WearAction.MESSAGE_VIA_PHONE -> onHandoff(
            WearHandoffRequest(
                WearHandoffRequest.KIND_MESSAGE, phone, option.platform, contact.id,
            ),
        )
        WearAction.VIDEO_VIA_PHONE -> onHandoff(
            WearHandoffRequest(
                WearHandoffRequest.KIND_VIDEO, phone, option.platform, contact.id,
            ),
        )
        WearAction.EMAIL_VIA_PHONE -> onHandoff(
            WearHandoffRequest(
                WearHandoffRequest.KIND_EMAIL,
                contact.emails.firstOrNull().orEmpty(),
                option.platform,
                contact.id,
            ),
        )
    }
}
