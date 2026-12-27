package com.vayunmathur.books.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.HighlightItem
import com.vayunmathur.books.domain.LibraryQuery
import com.vayunmathur.books.domain.ReaderSettings
import com.vayunmathur.books.platform.EpubReaderUiState
import com.vayunmathur.books.ui.components.BlockRenderStyle
import com.vayunmathur.books.ui.components.EpubContentBlockItem
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.IconBookmark
import com.vayunmathur.library.ui.IconBookmarkBorder
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFormatSize
import com.vayunmathur.library.ui.IconKeyboardArrowLeft
import com.vayunmathur.library.ui.IconKeyboardArrowRight
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

/** Callback bundle for [EpubReaderScreen] navigation and study tools. */
data class EpubReaderActions(
    val onBack: () -> Unit,
    val onOpenToc: () -> Unit,
    val onOpenSearch: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onAddBookmark: () -> Unit,
    val onSelectChapter: (Int) -> Unit,
    val onPositionChanged: (Int, Int) -> Unit,
    val onBlockHighlightClick: (Int, String, HighlightItem?) -> Unit,
    val loadImage: suspend (String) -> Bitmap?,
)

/** Reflowable EPUB reader screen with typography themes, chapter scrubber, bookmarks, and highlights. */
@Composable
fun EpubReaderScreen(
    state: EpubReaderUiState,
    settings: ReaderSettings,
    actions: EpubReaderActions,
) {
    val palette = resolveReaderPalette(settings.theme, isSystemInDarkTheme())
    val fontFamily = remember(settings.fontFamily) { resolveFontFamily(settings.fontFamily) }
    val renderStyle =
        remember(settings, palette, fontFamily) {
            BlockRenderStyle(settings = settings, palette = palette, fontFamily = fontFamily)
        }
    val listState = rememberLazyListState()
    val chapterHighlights =
        remember(state.highlights, state.currentChapter) {
            state.highlights
                .filter { it.chapterIndex == state.currentChapter }
                .associateBy { it.paragraphIndex }
        }
    val isCurrentBookmarked =
        remember(state.bookmarks, state.currentChapter, state.currentBlockOffset) {
            state.bookmarks.any {
                it.chapterIndex == state.currentChapter &&
                    kotlin.math.abs(it.offsetIndex - state.currentBlockOffset) <= 2
            }
        }

    LaunchedEffect(state.jumpTarget) {
        val jump = state.jumpTarget ?: return@LaunchedEffect
        if (jump.chapterIndex == state.currentChapter && state.chapterBlocks.isNotEmpty()) {
            listState.scrollToItem(jump.blockIndex.coerceIn(0, state.chapterBlocks.lastIndex))
        }
    }

    LaunchedEffect(state.currentChapter, state.chapterBlocks.size) {
        if (state.chapterBlocks.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { firstIdx ->
                actions.onPositionChanged(state.currentChapter, firstIdx)
            }
    }

    AppScaffold(
        title = state.book?.title ?: stringResource(R.string.app_name),
        onNavigateBack = actions.onBack,
        isRefreshing = state.isLoading,
        refreshEnabled = false,
        containerColor = palette.background,
        actions = {
            IconButton(onClick = actions.onOpenToc) { IconList() }
            IconButton(onClick = actions.onOpenSearch) { IconSearch() }
            IconButton(onClick = actions.onAddBookmark) {
                if (isCurrentBookmarked) IconBookmark() else IconBookmarkBorder()
            }
            IconButton(onClick = actions.onOpenSettings) { IconFormatSize() }
        },
        bottomBar = {
            if (state.spine.isNotEmpty()) {
                EpubBottomScrubber(
                    state = state,
                    palette = palette,
                    onSelectChapter = actions.onSelectChapter,
                )
            }
        },
    ) { padding ->
        EpubReaderBody(
            state = state,
            renderStyle = renderStyle,
            chapterHighlights = chapterHighlights,
            listState = listState,
            actions = actions,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
private fun EpubReaderBody(
    state: EpubReaderUiState,
    renderStyle: BlockRenderStyle,
    chapterHighlights: Map<Int, HighlightItem>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    actions: EpubReaderActions,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.TopCenter,
        modifier =
            modifier
                .fillMaxSize()
                .background(renderStyle.palette.background),
    ) {
        when {
            state.error != null ->
                ErrorState(
                    title = state.error,
                    retryLabel = stringResource(R.string.action_back_to_library),
                    onRetry = actions.onBack,
                )
            !state.isLoading && state.chapterBlocks.isEmpty() ->
                EmptyState(
                    title = stringResource(R.string.empty_chapter_message),
                )
            else ->
                LazyColumn(
                    state = listState,
                    contentPadding =
                        PaddingValues(
                            horizontal = renderStyle.settings.marginHorizontalDp.dp,
                            vertical = 16.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier =
                        Modifier
                            .widthIn(max = DesktopContentMaxWidth)
                            .fillMaxSize(),
                ) {
                    if (state.currentChapterTitle.isNotBlank()) {
                        item(key = "chapter_header") {
                            Text(
                                text = state.currentChapterTitle,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = renderStyle.palette.secondaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 10.dp),
                            )
                        }
                    }
                    itemsIndexed(
                        items = state.chapterBlocks,
                        key = { index, _ -> "${state.currentChapter}:$index" },
                    ) { index, block ->
                        val existingHighlight = chapterHighlights[index]
                        EpubContentBlockItem(
                            block = block,
                            style = renderStyle,
                            highlight = existingHighlight,
                            onHighlightClick = { excerpt ->
                                if (excerpt.isNotBlank()) {
                                    actions.onBlockHighlightClick(index, excerpt, existingHighlight)
                                }
                            },
                            loadImage = actions.loadImage,
                        )
                    }
                }
        }
    }
}

@Composable
private fun EpubBottomScrubber(
    state: EpubReaderUiState,
    palette: ReaderPalette,
    onSelectChapter: (Int) -> Unit,
) {
    val totalChapters = state.spine.size.coerceAtLeast(1)
    val percent =
        (
            LibraryQuery.epubProgressFraction(
                chapterIndex = state.currentChapter,
                chapterCount = totalChapters,
                blockIndex = state.currentBlockOffset,
                blockCount = state.chapterBlocks.size,
            ) * 100f
        ).roundToInt()

    Surface(color = palette.surface, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = { onSelectChapter((state.currentChapter - 1).coerceAtLeast(0)) },
                    enabled = state.currentChapter > 0,
                ) {
                    IconKeyboardArrowLeft(tint = palette.onBackground)
                }
                if (totalChapters > 1) {
                    Slider(
                        value = state.currentChapter.toFloat(),
                        onValueChange = { onSelectChapter(it.roundToInt().coerceIn(0, totalChapters - 1)) },
                        valueRange = 0f..(totalChapters - 1).toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Box(modifier = Modifier.weight(1f))
                }
                IconButton(
                    onClick = { onSelectChapter((state.currentChapter + 1).coerceAtMost(totalChapters - 1)) },
                    enabled = state.currentChapter < totalChapters - 1,
                ) {
                    IconKeyboardArrowRight(tint = palette.onBackground)
                }
            }
            Text(
                text = stringResource(R.string.chapter_progress, state.currentChapter + 1, totalChapters, percent),
                style = MaterialTheme.typography.labelSmall,
                color = palette.secondaryText,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}
