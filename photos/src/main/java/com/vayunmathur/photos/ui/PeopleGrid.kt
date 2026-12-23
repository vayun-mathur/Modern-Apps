package com.vayunmathur.photos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconLinkOff
import com.vayunmathur.library.ui.IconMerge
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Motion
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.animatedFloat
import com.vayunmathur.library.ui.invisibleClickable
import com.vayunmathur.library.ui.itemMotion
import com.vayunmathur.library.ui.rememberHaptics
import com.vayunmathur.photos.R
import com.vayunmathur.photos.domain.reorderList
import com.vayunmathur.photos.platform.PersonCluster
import kotlinx.coroutines.launch

@Composable
internal fun PeopleGrid(
    people: List<PersonCluster>,
    modifier: Modifier = Modifier,
    faceThumbnail: @Composable (PersonCluster, Modifier) -> Unit,
    onNameClick: (PersonCluster) -> Unit,
    onMerge: (sourceId: Long, targetId: Long) -> Unit = { _, _ -> },
    onUngroup: (groupId: Long) -> Unit = {},
    onReorder: (orderedIds: List<Long>) -> Unit = {},
    onClick: (PersonCluster) -> Unit,
) {
    val gridState = rememberLazyGridState()
    val dragState = remember(gridState) { PeopleGridDragState(gridState) }
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var menuPersonId by rememberSaveable { mutableStateOf<Long?>(null) }
    var workingOrder by remember { mutableStateOf<List<Long>?>(null) }

    LaunchedEffect(people, dragState.draggingKey) {
        if (dragState.draggingKey == null) workingOrder = null
    }

    val displayedPeople = remember(people, workingOrder) {
        val order = workingOrder ?: return@remember people
        val byId = people.associateBy { it.id }
        val ordered = order.mapNotNull { byId[it] }
        if (ordered.size == people.size) ordered else ordered + people.filter { it.id !in order }
    }

    LazyVerticalGrid(
        state = gridState,
        columns = adaptiveGridCells(100.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxSize().padding(8.dp),
    ) {
        items(displayedPeople, key = { it.id }) { person ->
            val isDragging = dragState.draggingKey == person.id
            val isMergeTarget = dragState.mergeTargetKey == person.id
            val itemScale = animatedFloat(
                target = when {
                    isDragging -> 1.06f
                    isMergeTarget -> 1.08f
                    else -> 1f
                },
                spec = MaterialTheme.motionScheme.fastSpatialSpec(),
            )
            val tileModifier = if (isDragging) {
                Modifier
                    .zIndex(1f)
                    .graphicsLayer {
                        val delta = dragState.draggingItemTranslation
                        translationX = delta.x
                        translationY = delta.y
                        scaleX = itemScale
                        scaleY = itemScale
                        alpha = 0.92f
                    }
            } else {
                itemMotion(Motion.reorder())
                    .graphicsLayer {
                        scaleX = itemScale
                        scaleY = itemScale
                    }
            }

            PeopleTile(
                person = person,
                isMergeTarget = isMergeTarget,
                menuExpanded = menuPersonId == person.id,
                faceThumbnail = faceThumbnail,
                onOpenMenu = { menuPersonId = person.id },
                onDismissMenu = { menuPersonId = null },
                onUngroup = {
                    menuPersonId = null
                    onUngroup(person.id)
                },
                onNameClick = { onNameClick(person) },
                onClick = { onClick(person) },
                modifier = tileModifier,
                dragModifier = Modifier.peopleDragGesture(
                    dragState = dragState,
                    key = person.id,
                    onDragStarted = {
                        menuPersonId = null
                        workingOrder = people.map { it.id }
                        haptics.longPress()
                    },
                    onReorderSwap = { from, to ->
                        val current = workingOrder ?: people.map { it.id }
                        workingOrder = reorderList(current, from, to)
                        if (gridState.firstVisibleItemIndex == 0 &&
                            gridState.firstVisibleItemScrollOffset == 0 &&
                            (from == 0 || to == 0)
                        ) {
                            scope.launch { gridState.scrollToItem(0, 0) }
                        }
                    },
                    onMergeTargetEntered = { haptics.tick() },
                    onReordered = { haptics.tick() },
                    onDragReleased = { committed ->
                        val mergeTarget = dragState.mergeTargetKey
                        val finalOrder = workingOrder
                        dragState.clear()
                        if (!committed) {
                            workingOrder = null
                        } else if (mergeTarget != null && mergeTarget != person.id) {
                            workingOrder = null
                            haptics.confirm()
                            onMerge(person.id, mergeTarget)
                        } else if (finalOrder != null && finalOrder != people.map { it.id }) {
                            haptics.confirm()
                            onReorder(finalOrder)
                        } else {
                            workingOrder = null
                        }
                    },
                ),
            )
        }
    }
}

@Composable
private fun PeopleTile(
    person: PersonCluster,
    isMergeTarget: Boolean,
    menuExpanded: Boolean,
    faceThumbnail: @Composable (PersonCluster, Modifier) -> Unit,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onUngroup: () -> Unit,
    onNameClick: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dragModifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .invisibleClickable { onClick() },
        ) {
            // Drag gesture sits inside the avatar click surface and beneath the
            // merged-group overflow button, matching ReorderableGrid's event order.
            Box(modifier = Modifier.fillMaxSize().then(dragModifier)) {
                val ringModifier = if (isMergeTarget) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape)
                } else {
                    Modifier
                }
                faceThumbnail(
                    person,
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .then(ringModifier),
                )
                if (isMergeTarget) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                IconMerge(tint = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                    }
                }
            }
            if (person.isMergedGroup) {
                Box(Modifier.align(Alignment.TopEnd)) {
                    IconButton(onClick = onOpenMenu) {
                        IconMoreVert()
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = onDismissMenu,
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.people_ungroup)) },
                            leadingIcon = { IconLinkOff() },
                            onClick = onUngroup,
                        )
                    }
                }
            }
        }
        // The name is its own tap target: the avatar opens the person's photos,
        // and tapping "Unnamed" or an existing name opens the contact picker.
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .invisibleClickable { onNameClick() },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = person.name ?: stringResource(R.string.people_unnamed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Text(
            text = pluralStringResource(R.plurals.people_photo_count, person.photos.size, person.photos.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
