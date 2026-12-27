package com.vayunmathur.games.hub.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.YuuUiModel
import com.vayunmathur.games.hub.data.entities.encode
import com.vayunmathur.games.hub.ui.components.YuuPortrait
import com.vayunmathur.games.hub.ui.yuu.YuuListActions
import com.vayunmathur.games.hub.ui.yuu.YuuListUiState
import com.vayunmathur.games.hub.ui.yuu.YuuSurfaceIds
import com.vayunmathur.library.avatar.components.YuuAvatar3D
import com.vayunmathur.library.avatar.yuu.yuuPoseName
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconPaste
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth

/**
 * The Yuu Plaza: grid of saved 3D avatars with favorite/active player star badge,
 * interactive turntable preview, pose label, offline share-code import/export,
 * edit, duplicate, and confirmed delete.
 */
@Composable
fun YuuScreen(
    state: YuuListUiState,
    actions: YuuListActions,
    modifier: Modifier = Modifier,
) {
    AppScaffold(
        title = { Text(stringResource(R.string.tab_yuu), fontWeight = FontWeight.Bold) },
        actions = {
            IconButton(onClick = actions::onImportCode) { IconPaste() }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = actions::onCreate) { IconAdd() }
        },
    ) { padding ->
        if (state.yuus.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.yuu_empty_title),
                message = stringResource(R.string.yuu_empty_body),
                modifier = modifier.fillMaxSize().padding(padding),
            )
        } else {
            val minCellSize = if (isExpandedWidth()) 172.dp else 148.dp
            LazyVerticalGrid(
                columns = adaptiveGridCells(minCellSize),
                modifier = modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.yuus, key = { it.id }) { yuu ->
                    YuuCard(
                        yuu = yuu,
                        isProfile = yuu.id == state.profileYuuId,
                        actions = actions,
                    )
                }
            }
        }
    }
}

@Composable
private fun YuuCard(
    yuu: YuuUiModel,
    isProfile: Boolean,
    actions: YuuListActions,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var cardYaw by remember(yuu.id) { mutableFloatStateOf(0f) }

    Card(
        onClick = { actions.onEdit(yuu) },
        border = if (isProfile) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp)),
            ) {
                val surfaceId = YuuSurfaceIds.forYuu(yuu.id)
                if (YuuSurfaceIds.isLive(surfaceId)) {
                    YuuAvatar3D(
                        configJson = yuu.config.encode(),
                        poseId = yuu.config.poseId,
                        surfaceId = surfaceId,
                        modifier = Modifier.fillMaxSize(),
                        fallback = {
                            YuuPortrait(
                                config = yuu.config,
                                yawRadians = cardYaw,
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                        enableDragRotate = true,
                        onDragYaw = { delta -> cardYaw += delta },
                    )
                } else {
                    YuuPortrait(
                        config = yuu.config,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (isProfile) {
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(6.dp)
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconStar(
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Box(modifier = Modifier.align(Alignment.TopEnd)) {
                    IconButton(onClick = { menuOpen = true }) { IconMoreVert() }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.yuu_edit)) },
                            onClick = {
                                menuOpen = false
                                actions.onEdit(yuu)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.duplicate)) },
                            onClick = {
                                menuOpen = false
                                actions.onDuplicate(yuu)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.yuu_share_code_action)) },
                            onClick = {
                                menuOpen = false
                                actions.onShareCode(yuu)
                            },
                        )
                        if (isProfile) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.remove_profile_avatar)) },
                                onClick = {
                                    menuOpen = false
                                    actions.onClearProfile()
                                },
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.set_as_profile_avatar)) },
                                onClick = {
                                    menuOpen = false
                                    actions.onSetAsProfile(yuu)
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete)) },
                            onClick = {
                                menuOpen = false
                                actions.onDelete(yuu)
                            },
                        )
                    }
                }
            }
            Text(
                text = yuu.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = yuuPoseName(yuu.config.poseId),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isProfile) {
                    Text(
                        text = stringResource(R.string.profile_avatar),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
