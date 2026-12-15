package com.vayunmathur.games.voxels.ui

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.vayunmathur.games.voxels.R
import com.vayunmathur.games.voxels.data.WorldInfo
import com.vayunmathur.games.voxels.data.WorldMode
import com.vayunmathur.games.voxels.network.VoxelsRoles
import com.vayunmathur.games.voxels.network.VoxelsSync
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth

@Composable
fun MenuScreen(
    worlds: List<WorldInfo>,
    onlineWorlds: List<WorldInfo>,
    deviceId: String,
    isOnline: Boolean,
    onPlay: (WorldInfo) -> Unit,
    onDelete: (WorldInfo) -> Unit,
    onCreate: () -> Unit,
    onHostOnline: () -> Unit,
    onRefresh: () -> Unit,
    onCopyDeviceId: () -> Unit,
    onShare: (WorldInfo) -> Unit,
    requests: List<VoxelsSync.JoinRequest> = emptyList(),
    onApprove: (VoxelsSync.JoinRequest) -> Unit = {},
    onDeny: (VoxelsSync.JoinRequest) -> Unit = {},
) {
    // Deleting a world is permanent, so the trash button only asks; the dialog names the world.
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingDelete = worlds.firstOrNull { it.id == pendingDeleteId }
        ?: onlineWorlds.firstOrNull { it.id == pendingDeleteId }
    pendingDelete?.let { doomed ->
        ConfirmDialog(
            title = stringResource(R.string.delete_world_title, doomed.meta.name),
            message = stringResource(R.string.delete_world_message),
            confirmLabel = stringResource(R.string.delete),
            dismissLabel = stringResource(R.string.cancel),
            destructive = true,
            onConfirm = { onDelete(doomed) },
            onDismiss = { pendingDeleteId = null },
        )
    }
    val expanded = isExpandedWidth()
    val medium = isMediumWidth()
    AppScaffold(topBar = {}) { pad ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(pad),
            maxWidth = if (expanded) 1080.dp else 720.dp,
        ) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    stringResource(R.string.select_a_world),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(20.dp))

                if (expanded) {
                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        LazyColumn(
                            Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            localWorldsSection(
                                worlds = worlds,
                                twoColumns = false,
                                onPlay = onPlay,
                                onDelete = { pendingDeleteId = it.id },
                            )
                        }
                        LazyColumn(
                            Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            onlineWorldsSection(
                                onlineWorlds = onlineWorlds,
                                deviceId = deviceId,
                                isOnline = isOnline,
                                twoColumns = false,
                                leadingSpacer = false,
                                onPlay = onPlay,
                                onDelete = { pendingDeleteId = it.id },
                                onRefresh = onRefresh,
                                onCopyDeviceId = onCopyDeviceId,
                                onShare = onShare,
                                requests = requests,
                                onApprove = onApprove,
                                onDeny = onDeny,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        localWorldsSection(
                            worlds = worlds,
                            twoColumns = medium,
                            onPlay = onPlay,
                            onDelete = { pendingDeleteId = it.id },
                        )
                        onlineWorldsSection(
                            onlineWorlds = onlineWorlds,
                            deviceId = deviceId,
                            isOnline = isOnline,
                            twoColumns = medium,
                            leadingSpacer = true,
                            onPlay = onPlay,
                            onDelete = { pendingDeleteId = it.id },
                            onRefresh = onRefresh,
                            onCopyDeviceId = onCopyDeviceId,
                            onShare = onShare,
                            requests = requests,
                            onApprove = onApprove,
                            onDeny = onDeny,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))

                Row(
                    Modifier.fillMaxWidth().widthIn(max = 560.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(onClick = onCreate, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.create_new_world), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = onHostOnline, enabled = isOnline, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.host_online_world), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private fun LazyListScope.localWorldsSection(
    worlds: List<WorldInfo>,
    twoColumns: Boolean,
    onPlay: (WorldInfo) -> Unit,
    onDelete: (WorldInfo) -> Unit,
) {
    if (worlds.isEmpty()) {
        item {
            Box(
                Modifier.fillMaxWidth().padding(vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.no_worlds_yet_create_one_to_start),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else if (twoColumns) {
        items(worlds.chunked(2), key = { row -> row.joinToString("|") { it.id } }) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (world in pair) {
                    Box(Modifier.weight(1f)) {
                        WorldRow(
                            world = world,
                            enabled = true,
                            requiresInternet = false,
                            onPlay = { onPlay(world) },
                            onDelete = { onDelete(world) },
                            onShare = null,
                        )
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    } else {
        items(worlds, key = { it.id }) { world ->
            WorldRow(
                world = world,
                enabled = true,
                requiresInternet = false,
                onPlay = { onPlay(world) },
                onDelete = { onDelete(world) },
                onShare = null,
            )
        }
    }
}

@Suppress("LongParameterList")
private fun LazyListScope.onlineWorldsSection(
    onlineWorlds: List<WorldInfo>,
    deviceId: String,
    isOnline: Boolean,
    twoColumns: Boolean,
    leadingSpacer: Boolean,
    onPlay: (WorldInfo) -> Unit,
    onDelete: (WorldInfo) -> Unit,
    onRefresh: () -> Unit,
    onCopyDeviceId: () -> Unit,
    onShare: (WorldInfo) -> Unit,
    requests: List<VoxelsSync.JoinRequest>,
    onApprove: (VoxelsSync.JoinRequest) -> Unit,
    onDeny: (VoxelsSync.JoinRequest) -> Unit,
) {
    item {
        if (leadingSpacer) Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.online_worlds),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!isOnline) {
                Text(
                    stringResource(R.string.requires_internet),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(onClick = onRefresh, enabled = isOnline) {
                Text(stringResource(R.string.refresh), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(8.dp))
        DeviceIdRow(deviceId = deviceId, onCopy = onCopyDeviceId)
        Spacer(Modifier.height(8.dp))
    }

    if (onlineWorlds.isEmpty()) {
        item {
            Text(
                stringResource(R.string.no_online_worlds),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            )
        }
    } else if (twoColumns) {
        items(onlineWorlds.chunked(2), key = { row -> "on-" + row.joinToString("|") { it.id } }) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (world in pair) {
                    val owner = world.meta.role == VoxelsRoles.OWNER
                    Box(Modifier.weight(1f)) {
                        WorldRow(
                            world = world,
                            enabled = isOnline,
                            requiresInternet = !isOnline,
                            subtitle = if (owner) stringResource(R.string.hosted_by_you) else stringResource(R.string.shared_with_you),
                            onPlay = { if (isOnline) onPlay(world) },
                            onDelete = { onDelete(world) },
                            onShare = if (owner) ({ onShare(world) }) else null,
                        )
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    } else {
        items(onlineWorlds, key = { it.id }) { world ->
            val owner = world.meta.role == VoxelsRoles.OWNER
            WorldRow(
                world = world,
                enabled = isOnline,
                requiresInternet = !isOnline,
                subtitle = if (owner) stringResource(R.string.hosted_by_you) else stringResource(R.string.shared_with_you),
                onPlay = { if (isOnline) onPlay(world) },
                onDelete = { onDelete(world) },
                onShare = if (owner) ({ onShare(world) }) else null,
            )
        }
    }

    if (requests.isNotEmpty()) {
        item {
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.requests_header),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))
        }
        items(requests, key = { "req-${it.worldId}-${it.requesterId}" }) { req ->
            val worldName = onlineWorlds.firstOrNull { it.meta.worldId == req.worldId }?.meta?.name ?: req.worldId.take(8)
            val requester = req.name.ifBlank { req.requesterId.take(8) }
            RequestRow(
                text = stringResource(R.string.request_wants_to_join, requester, worldName),
                onApprove = { onApprove(req) },
                onDeny = { onDeny(req) },
            )
        }
    }
}

@Composable
private fun DeviceIdRow(deviceId: String, onCopy: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.your_device_id),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                deviceId.ifEmpty { "…" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = onCopy, enabled = deviceId.isNotEmpty()) {
                Text(stringResource(R.string.copy), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun WorldRow(
    world: WorldInfo,
    enabled: Boolean = true,
    requiresInternet: Boolean = false,
    subtitle: String? = null,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    onShare: (() -> Unit)? = null,
) {
    val alpha = if (enabled) 1f else 0.5f
    val cardModifier = Modifier.fillMaxWidth().let {
        if (enabled) it.clickable(role = Role.Button) { onPlay() } else it
    }
    Card(modifier = cardModifier) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    world.meta.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val last = DateUtils.getRelativeTimeSpanString(world.meta.lastPlayed).toString()
                Text(
                    stringResource(R.string.seed_2, world.meta.seed, last),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f * alpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (requiresInternet) {
                    Text(
                        stringResource(R.string.requires_internet),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onShare != null) {
                val shareDesc = stringResource(R.string.cd_share_world, world.meta.name)
                IconButton(onClick = onShare, modifier = Modifier.semantics { contentDescription = shareDesc }) {
                    IconShare(tint = MaterialTheme.colorScheme.primary)
                }
            }
            val deleteDesc = stringResource(R.string.cd_delete_world, world.meta.name)
            IconButton(onClick = onDelete, modifier = Modifier.semantics { contentDescription = deleteDesc }) {
                IconDelete(tint = MaterialTheme.colorScheme.error)
            }
            val playDesc = stringResource(R.string.cd_play_world, world.meta.name)
            IconButton(
                onClick = onPlay,
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = playDesc },
            ) {
                IconPlay(tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha))
            }
        }
    }
}

@Composable
private fun RequestRow(text: String, onApprove: () -> Unit, onDeny: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = onDeny) { Text(stringResource(R.string.deny), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Button(onClick = onApprove) { Text(stringResource(R.string.approve), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

// Owner-only dialog: invite a device by id. Voxels worlds have no viewers — everyone invited can
// build — so there's no role choice. Mirrors office's ShareOnlineDialog.
@Composable
fun ShareOnlineDialog(
    world: WorldInfo,
    onDismiss: () -> Unit,
    onSend: (recipient: String) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        ShareOnlineDialogContent(world = world, onDismiss = onDismiss, onSend = onSend)
    }
}

@Composable
internal fun ShareOnlineDialogContent(
    world: WorldInfo,
    onDismiss: () -> Unit,
    onSend: (recipient: String) -> Unit,
) {
    var recipient by rememberSaveable(world.id) { mutableStateOf("") }
    val context = LocalContext.current
    val shareLinkChooser = stringResource(R.string.share_link_chooser)
    Card(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(8.dp)) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.share_world),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    world.meta.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // Share sheet: sends an https link that bounces to voxels://join/<worldId>?owner=<ownerId>
                // (public ids only) so the invitee can request access without you typing their device id.
                // The ids ride in the fragment, which browsers never send to the server.
                OutlinedButton(
                    onClick = {
                        val link = "https://maproj.org/vx/share#id=${world.meta.worldId}&owner=${world.meta.ownerDeviceId}"
                        ExternalIntents.shareText(context, link, shareLinkChooser)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    IconShare()
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.share_link), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    stringResource(R.string.or_add_by_device_id),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                )
                OutlinedTextField(
                    value = recipient,
                    onValueChange = { recipient = it },
                    label = { Text(stringResource(R.string.recipient_device_id)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (recipient.isNotBlank()) onSend(recipient.trim()) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.cancel), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(onClick = { onSend(recipient.trim()) }, enabled = recipient.isNotBlank(), modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.send_invite), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
}

@Composable
fun WorldCreatorScreen(
    onBack: () -> Unit,
    onCreate: (name: String, seedText: String, mode: String) -> Unit,
    initialMode: String = WorldMode.CREATIVE,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var seed by rememberSaveable { mutableStateOf("") }
    // Creative is preselected: it's how every world played before modes existed.
    var mode by rememberSaveable(initialMode) { mutableStateOf(initialMode) }
    val wide = isMediumWidth()
    DetailScaffold(title = stringResource(R.string.create_world), onNavigateBack = onBack) {
        if (wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WorldNameField(name = name, onNameChange = { name = it }, modifier = Modifier.weight(1f))
                WorldSeedField(
                    seed = seed,
                    onSeedChange = { seed = it },
                    onDone = { onCreate(name.trim(), seed.trim(), mode) },
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            WorldNameField(name = name, onNameChange = { name = it }, modifier = Modifier.fillMaxWidth())
            WorldSeedField(
                seed = seed,
                onSeedChange = { seed = it },
                onDone = { onCreate(name.trim(), seed.trim(), mode) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            stringResource(R.string.game_mode),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((m, label) in listOf(WorldMode.CREATIVE to R.string.mode_creative, WorldMode.SURVIVAL to R.string.mode_survival)) {
                val isSelected = mode == m
                val btnModifier = Modifier.weight(1f).semantics { selected = isSelected }
                if (isSelected) {
                    Button(onClick = { mode = m }, modifier = btnModifier) {
                        Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    OutlinedButton(onClick = { mode = m }, modifier = btnModifier) {
                        Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Text(
            stringResource(if (mode == WorldMode.SURVIVAL) R.string.mode_survival_hint else R.string.mode_creative_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.cancel), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(onClick = { onCreate(name.trim(), seed.trim(), mode) }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.create_play), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun WorldNameField(name: String, onNameChange: (String) -> Unit, modifier: Modifier) {
    OutlinedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text(stringResource(R.string.world_name)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.PersonName, imeAction = ImeAction.Next),
        modifier = modifier,
    )
}

@Composable
private fun WorldSeedField(seed: String, onSeedChange: (String) -> Unit, onDone: () -> Unit, modifier: Modifier) {
    OutlinedTextField(
        value = seed,
        onValueChange = onSeedChange,
        label = { Text(stringResource(R.string.seed)) },
        placeholder = { Text(stringResource(R.string.leave_blank_for_random)) },
        supportingText = { Text(stringResource(R.string.a_number_or_any_text_hashed_to_a_seed)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier,
    )
}
