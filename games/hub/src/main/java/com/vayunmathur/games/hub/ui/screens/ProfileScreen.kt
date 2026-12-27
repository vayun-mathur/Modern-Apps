package com.vayunmathur.games.hub.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.entities.encode
import com.vayunmathur.games.hub.ui.components.AvatarBadge
import com.vayunmathur.games.hub.ui.components.AvatarIcon
import com.vayunmathur.games.hub.ui.components.StatCard
import com.vayunmathur.games.hub.ui.components.XpProgressBar
import com.vayunmathur.games.hub.ui.components.YuuPortrait
import com.vayunmathur.games.hub.ui.components.YuuPoseGallery
import com.vayunmathur.games.hub.ui.yuu.PROFILE_SURFACE_ID
import com.vayunmathur.games.hub.util.ProfileActions
import com.vayunmathur.games.hub.util.ProfileUiState
import com.vayunmathur.games.hub.util.XpLevelCalculator
import com.vayunmathur.games.hub.util.formatPlaytime
import com.vayunmathur.library.avatar.components.YuuAvatar3D
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth

private val PROFILE_MAX_WIDTH = 1040.dp

private data class AvatarOption(
    val symbol: String,
    @StringRes val labelRes: Int,
)

private val avatarOptions =
    listOf(
        AvatarOption("person", R.string.avatar_person),
        AvatarOption("stadia_controller", R.string.avatar_controller),
        AvatarOption("emoji_events", R.string.avatar_trophy),
        AvatarOption("military_tech", R.string.avatar_shield),
        AvatarOption("star", R.string.avatar_star),
        AvatarOption("bolt", R.string.avatar_bolt),
        AvatarOption("local_fire_department", R.string.avatar_fire),
        AvatarOption("rocket", R.string.avatar_rocket),
        AvatarOption("diamond", R.string.avatar_diamond),
        AvatarOption("psychology", R.string.avatar_face),
        AvatarOption("lightbulb", R.string.avatar_idea),
        AvatarOption("school", R.string.avatar_book),
        AvatarOption("workspace_premium", R.string.avatar_badge),
        AvatarOption("king_bed", R.string.avatar_rest),
    )

/**
 * The profile screen, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview`.
 */
@Composable
fun ProfileScreen(
    state: ProfileUiState,
    actions: ProfileActions,
    modifier: Modifier = Modifier,
) {
    var showEditDialog by rememberSaveable { mutableStateOf(false) }
    var editName by rememberSaveable { mutableStateOf("") }
    var selectedAvatar by rememberSaveable { mutableStateOf<String?>(null) }
    val expanded = isExpandedWidth()

    // Initialised from saved state when the dialog is opened (see the edit
    // IconButton below); while open, editName is purely local so clearing the
    // field stays empty until save, which validates with isNotBlank().

    AppScaffold(
        title = {},
        actions = {
            IconButton(onClick = {
                editName = state.playerName ?: ""
                selectedAvatar =
                    if (state.avatarSymbol == "sports_esports") "stadia_controller" else state.avatarSymbol
                showEditDialog = true
            }) { IconEdit() }
        },
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = modifier.padding(padding),
            maxWidth = PROFILE_MAX_WIDTH,
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(24.dp).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            if (state.profileYuu != null) {
                                var profileYaw by remember(state.profileYuu.id) { mutableFloatStateOf(0f) }
                                YuuAvatar3D(
                                    configJson = state.profileYuu.config.encode(),
                                    poseId = state.profileYuu.config.poseId,
                                    surfaceId = PROFILE_SURFACE_ID,
                                    modifier = Modifier.size(120.dp).clip(RoundedCornerShape(20.dp)),
                                    fallback = {
                                        YuuPortrait(
                                            config = state.profileYuu.config,
                                            yawRadians = profileYaw,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    },
                                    enableDragRotate = true,
                                    onDragYaw = { delta -> profileYaw += delta },
                                )
                                YuuPoseGallery(
                                    selectedPoseId = state.profileYuu.config.poseId,
                                    onSelect = actions::updateProfilePose,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                AvatarBadge(symbol = state.avatarSymbol, large = true)
                            }
                            Text(
                                text = state.playerName ?: stringResource(R.string.player),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            // Level and title are shown once, in XpProgressBar's "Level N • <title>"
                            // header; separate title and "Level N" lines repeated both (#ux-audit).
                            XpProgressBar(totalXp = state.totalXp, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.stats),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                if (expanded) {
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatCard(
                                label = stringResource(R.string.playtime),
                                value = formatPlaytime(state.stats.totalPlaytimeMs),
                                modifier = Modifier.weight(1f),
                            )
                            StatCard(
                                label = stringResource(R.string.sessions),
                                value = "${state.stats.totalSessions}",
                                modifier = Modifier.weight(1f),
                            )
                            StatCard(
                                label = stringResource(R.string.achievements_for),
                                value = "${state.stats.totalAchievementsUnlocked}/${state.stats.totalAchievements}",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatCard(
                                label = stringResource(R.string.tab_games),
                                value = "${state.stats.totalGames}",
                                modifier = Modifier.weight(1f),
                            )
                            StatCard(
                                label = stringResource(R.string.xp_2),
                                value = "${state.totalXp}",
                                modifier = Modifier.weight(1f),
                            )
                            StatCard(
                                label = stringResource(R.string.best_streak),
                                value = "${state.stats.longestStreak}d",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } else {
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatCard(
                                label = stringResource(R.string.playtime),
                                value = formatPlaytime(state.stats.totalPlaytimeMs),
                                modifier = Modifier.weight(1f),
                            )
                            StatCard(
                                label = stringResource(R.string.sessions),
                                value = "${state.stats.totalSessions}",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatCard(
                                label = stringResource(R.string.achievements_for),
                                value = "${state.stats.totalAchievementsUnlocked}/${state.stats.totalAchievements}",
                                modifier = Modifier.weight(1f),
                            )
                            StatCard(
                                label = stringResource(R.string.tab_games),
                                value = "${state.stats.totalGames}",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatCard(
                                label = stringResource(R.string.xp_2),
                                value = "${state.totalXp}",
                                modifier = Modifier.weight(1f),
                            )
                            StatCard(
                                label = stringResource(R.string.best_streak),
                                value = "${state.stats.longestStreak}d",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.level_table),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                val levels = (1..maxOf(state.level + 2, 10)).toList()
                if (expanded) {
                    items(levels.chunked(2), key = { row -> row.joinToString("-") }) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            for (lvl in pair) {
                                LevelTableRow(lvl = lvl, isCurrent = lvl == state.level, modifier = Modifier.weight(1f))
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    items(levels, key = { it }) { lvl ->
                        LevelTableRow(lvl = lvl, isCurrent = lvl == state.level, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        if (showEditDialog) {
            val closeDialog = {
                showEditDialog = false
                editName = ""
                selectedAvatar = null
            }
            val saveProfile = {
                actions.updateProfile(
                    displayName = editName.trim().takeIf { it.isNotEmpty() },
                    avatarSymbol = selectedAvatar,
                )
                closeDialog()
            }
            AlertDialog(
                onDismissRequest = closeDialog,
                title = { Text(stringResource(R.string.edit_profile)) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedTextField(
                            value = editName,
                            onValueChange = { editName = it },
                            label = { Text(stringResource(R.string.display_name)) },
                            singleLine = true,
                            keyboardOptions =
                                KeyboardOptions(
                                    keyboardType = KeyboardType.PersonName,
                                    imeAction = ImeAction.Done,
                                ),
                            keyboardActions = KeyboardActions(onDone = { saveProfile() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(stringResource(R.string.avatar), style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(avatarOptions, key = { it.symbol }) { option ->
                                FilterChip(
                                    selected = selectedAvatar == option.symbol,
                                    onClick = {
                                        selectedAvatar = if (selectedAvatar == option.symbol) null else option.symbol
                                    },
                                    label = { Text(stringResource(option.labelRes)) },
                                    leadingIcon = { AvatarIcon(symbol = option.symbol) },
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = saveProfile) { Text(stringResource(R.string.save)) }
                },
                dismissButton = { TextButton(onClick = closeDialog) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}

@Composable
private fun LevelTableRow(
    lvl: Int,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
) {
    val lvlXp = XpLevelCalculator.xpForLevel(lvl)
    Card(
        modifier = modifier,
        colors =
            if (isCurrent) {
                CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            } else {
                CardDefaults.cardColors()
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text =
                    stringResource(
                        R.string.level_2,
                        lvl,
                        XpLevelCalculator.title(lvl),
                        if (isCurrent) " ${stringResource(R.string.you).trimStart()}" else "",
                    ),
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(R.string.xp, lvlXp),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}
