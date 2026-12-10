package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDragHandle
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconStyle
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ReorderableItem
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedDp
import com.vayunmathur.library.ui.rememberReorderableLazyListState
import com.vayunmathur.library.ui.reorderDragHandle
import com.vayunmathur.library.util.sharedText
import kotlin.math.roundToInt

/**
 * The deck list, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DeckListScreen(
    state: DeckListUiState,
    actions: DeckListActions,
) {
    val listState = rememberLazyListState()
    var localDecks by remember { mutableStateOf(state.decks) }
    var hasDragged by remember { mutableStateOf(false) }
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        if (from.index in localDecks.indices && to.index in localDecks.indices) {
            localDecks = localDecks.toMutableList().apply { add(to.index, removeAt(from.index)) }
            hasDragged = true
        }
    }
    LaunchedEffect(state.decks) {
        if (!reorderState.isAnyItemDragging) localDecks = state.decks
    }
    LaunchedEffect(reorderState.isAnyItemDragging) {
        if (!reorderState.isAnyItemDragging && hasDragged) {
            actions.reorder(localDecks.mapIndexed { index, s -> s.deck.withPosition(index.toDouble()) })
            hasDragged = false
        }
    }

    AppScaffold(
        isRefreshing = !state.hasLoaded,
        title = stringResource(R.string.app_name),
        floatingActionButton = {
            FloatingActionButton(onClick = { actions.openAddDeckDialog() }) { IconAdd() }
        },
    ) { paddingValues ->
        if (!state.hasLoaded && localDecks.isEmpty()) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().padding(paddingValues))
            return@AppScaffold
        }
        if (localDecks.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.no_decks),
                message = stringResource(R.string.no_decks_hint),
                icon = { IconStyle() },
                modifier = Modifier.fillMaxSize().padding(paddingValues),
            )
            return@AppScaffold
        }
        val layoutDirection = LocalLayoutDirection.current
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = paddingValues.calculateStartPadding(layoutDirection),
                top = paddingValues.calculateTopPadding(),
                end = paddingValues.calculateEndPadding(layoutDirection),
                bottom = paddingValues.calculateBottomPadding() + 88.dp,
            ),
        ) {
            items(localDecks, key = { it.deck.id }) { summary ->
                val dragging = reorderState.draggingKey == summary.deck.id
                val itemModifier = if (dragging) {
                    Modifier.zIndex(1f).graphicsLayer { translationY = reorderState.draggingItemTranslation }
                } else {
                    Modifier.animateItem()
                }
                ReorderableItem(reorderState, key = summary.deck.id, modifier = itemModifier) { isDragging ->
                    val elevation = animatedDp(if (isDragging) 8.dp else 0.dp)
                    Surface(shadowElevation = elevation) {
                        DeckRow(
                            summary = summary,
                            onOpen = { actions.openDeck(summary.deck.id) },
                            onLongPress = {
                                actions.openDeleteDeckDialog(summary.deck.id, summary.deck.name)
                            },
                            onReview = { actions.startReview(summary.deck.id) },
                            modifier = Modifier.reorderDragHandle(reorderState, key = summary.deck.id),
                        )
                    }
                }
            }
        }
    }

}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeckRow(
    summary: DeckSummary,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onReview: () -> Unit,
    modifier: Modifier,
) {
    ListItem(
        leadingContent = {
            MetricRing(
                progress = summary.mastery,
                label = "",
                value = "${(summary.mastery * 100).roundToInt()}%",
                modifier = Modifier.size(48.dp),
            )
        },
        headlineContent = {
            Text(
                summary.deck.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("flashcards-deck-name-${summary.deck.id}"),
            )
        },
        supportingContent = {
            Text(
                pluralStringResource(
                    R.plurals.deck_summary,
                    summary.totalCount,
                    summary.dueCount,
                    summary.newCount,
                    summary.totalCount,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (summary.dueCount > 0 || summary.newCount > 0) {
                    IconButton(onClick = onReview) { IconPlay() }
                }
                // Drag grip: not a button — the reorder modifier owns the gesture.
                Box(
                    modifier = modifier.size(48.dp),
                    contentAlignment = Alignment.Center,
                ) { IconDragHandle() }
            }
        },
        modifier = Modifier.combinedClickable(onClick = onOpen, onLongClick = onLongPress),
    )
}
