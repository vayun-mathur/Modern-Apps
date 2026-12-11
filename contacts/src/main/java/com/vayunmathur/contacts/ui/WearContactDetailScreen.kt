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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.platform.PackageUtils
import com.vayunmathur.contacts.platform.WearDeviceCapabilities
import com.vayunmathur.library.log.Log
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
    var confirmingDelete by rememberSaveable(contact.id) { mutableStateOf(false) }
    LaunchedEffect(capabilities.phoneReachable) {
        if (!capabilities.phoneReachable) confirmingDelete = false
    }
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
                    text = contact.name.ifBlank {
                        contact.phones.firstOrNull() ?: stringResource(R.string.no_name)
                    },
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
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
                val secondary = actionSecondaryLabel(option)
                Chip(
                    onClick = {
                        runAction(context, option, contact) { request ->
                            scope.launch {
                                WearWatchStatePublisher.requestHandoff(context, request)
                            }
                        }
                    },
                    label = {
                        Text(
                            actionPrimaryLabel(option),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = secondary?.let { sub ->
                        { Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    },
                    icon = { actionIcon(option) },
                    colors = ChipDefaults.primaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            if (capabilities.phoneReachable) {
                wearOpenOnPhoneItem(
                    onClick = {
                        scope.launch {
                            WearLinkBridge.get(context)
                                .sendMessage(
                                    "/contacts/open-on-phone",
                                    contact.id.toString().encodeToByteArray(),
                                )
                        }
                    },
                    icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
                )
                if (confirmingDelete) {
                    item {
                        Chip(
                            onClick = { confirmingDelete = false },
                            label = { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        )
                    }
                    wearDeleteItem(
                        label = "Confirm delete",
                        onClick = {
                            WearLinkBridge.dispatchDelete(context, contact.id)
                            onDeleted()
                        },
                        icon = { IconDelete(tint = LocalContentColor.current) },
                    )
                } else {
                    wearDeleteItem(
                        label = "Delete contact",
                        onClick = { confirmingDelete = true },
                        icon = { IconDelete(tint = LocalContentColor.current) },
                    )
                }
            } else {
                item {
                    Text(
                        text = "Phone offline",
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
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

/** Concise primary chip label so round screens never clip the action verb. */
internal fun actionPrimaryLabel(option: WearActionOption): String = when (option.action) {
    WearAction.CALL_ON_WATCH, WearAction.CALL_VIA_PHONE -> "Call"
    WearAction.MESSAGE_ON_WATCH, WearAction.MESSAGE_VIA_PHONE -> "Message"
    WearAction.VIDEO_ON_WATCH, WearAction.VIDEO_VIA_PHONE -> "Video call"
    WearAction.EMAIL_ON_WATCH, WearAction.EMAIL_VIA_PHONE -> "Email"
}

/**
 * Secondary chip label naming the messenger platform first (so Signal,
 * WhatsApp, Telegram and Meet stay distinguishable on narrow round screens)
 * and whether the action hands off to the phone.
 */
internal fun actionSecondaryLabel(option: WearActionOption): String? {
    val platform = platformLabel(option.platform)
    val viaPhone = when (option.action) {
        WearAction.CALL_VIA_PHONE,
        WearAction.MESSAGE_VIA_PHONE,
        WearAction.VIDEO_VIA_PHONE,
        WearAction.EMAIL_VIA_PHONE -> true
        else -> false
    }
    return when {
        platform != null && viaPhone -> "$platform · phone"
        platform != null -> platform
        viaPhone -> "On phone"
        else -> null
    }
}

private fun runAction(
    context: android.content.Context,
    option: WearActionOption,
    contact: WearContact,
    onHandoff: (WearHandoffRequest) -> Unit,
) {
    val phone = contact.phones.firstOrNull().orEmpty()
    val nowMillis = System.currentTimeMillis()
    when (option.action) {
        WearAction.CALL_ON_WATCH -> {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.CALL_PHONE,
            ) == PackageManager.PERMISSION_GRANTED
            val uri = Uri.fromParts("tel", phone, null)
            val intent = Intent(
                if (granted) Intent.ACTION_CALL else Intent.ACTION_DIAL,
                uri,
            )
            runCatching { context.startActivity(intent) }
                .onFailure { err ->
                    Log.status("WearContactDetailScreen", "Watch call start failed", err)
                    if (granted) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, uri)) }
                            .onFailure { Log.status("WearContactDetailScreen", "Watch dial fallback failed", it) }
                    }
                }
        }
        WearAction.MESSAGE_ON_WATCH -> runCatching {
            context.startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", phone, null)),
            )
        }.onFailure {
            Log.status("WearContactDetailScreen", "Watch SMS start failed", it)
        }
        WearAction.VIDEO_ON_WATCH -> runCatching {
            // Policy emits this only for Meet with a probed handler.
            context.startActivity(
                Intent("com.google.android.apps.tachyon.action.CALL").apply {
                    data = Uri.fromParts("tel", phone, null)
                    setPackage(PackageUtils.GOOGLE_MEET_PACKAGE)
                },
            )
        }.onFailure {
            Log.status("WearContactDetailScreen", "Watch Meet call failed", it)
        }
        WearAction.EMAIL_ON_WATCH -> runCatching {
            context.startActivity(
                Intent(
                    Intent.ACTION_SENDTO,
                    Uri.fromParts("mailto", contact.emails.firstOrNull().orEmpty(), null),
                ),
            )
        }.onFailure {
            Log.status("WearContactDetailScreen", "Watch email start failed", it)
        }
        WearAction.CALL_VIA_PHONE -> onHandoff(
            WearHandoffRequest(
                WearHandoffRequest.KIND_CALL, phone, option.platform, contact.id, nowMillis,
            ),
        )
        WearAction.MESSAGE_VIA_PHONE -> onHandoff(
            WearHandoffRequest(
                WearHandoffRequest.KIND_MESSAGE, phone, option.platform, contact.id, nowMillis,
            ),
        )
        WearAction.VIDEO_VIA_PHONE -> onHandoff(
            WearHandoffRequest(
                WearHandoffRequest.KIND_VIDEO, phone, option.platform, contact.id, nowMillis,
            ),
        )
        WearAction.EMAIL_VIA_PHONE -> onHandoff(
            WearHandoffRequest(
                WearHandoffRequest.KIND_EMAIL,
                contact.emails.firstOrNull().orEmpty(),
                option.platform,
                contact.id,
                nowMillis,
            ),
        )
    }
}
