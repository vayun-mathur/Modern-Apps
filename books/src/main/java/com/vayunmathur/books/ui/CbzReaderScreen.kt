package com.vayunmathur.books.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.books.platform.CbzReaderUiState
import com.vayunmathur.books.ui.components.CbzPageDescriptor
import com.vayunmathur.books.ui.components.CbzPageView
import com.vayunmathur.books.ui.components.ComicTapZone
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFullscreen
import com.vayunmathur.library.ui.IconFullscreenExit
import com.vayunmathur.library.ui.IconKeyboardArrowLeft
import com.vayunmathur.library.ui.IconKeyboardArrowRight
import com.vayunmathur.library.ui.IconTune
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Callback bundle for [CbzReaderScreen] navigation and page decoding. */
data class CbzReaderActions(
    val onBack: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onPageChanged: (Int) -> Unit,
    val loadPage: suspend (String) -> Bitmap?,
)

/**
 * Offline CBZ comic and manga reader supporting LTR paged, RTL manga, and vertical webtoon modes,
 * pinch-to-zoom, pan, tap zones, page scrubbing, and automatic resume.
 */
@Composable
fun CbzReaderScreen(
    state: CbzReaderUiState,
    actions: CbzReaderActions,
    previewPageDecodeError: Boolean = false,
) {
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    val pageCount = state.pageEntries.size

    AppScaffold(
        title = state.book?.title ?: stringResource(R.string.app_name),
        onNavigateBack = actions.onBack,
        isRefreshing = state.isLoading,
        refreshEnabled = false,
        containerColor = Color.Black,
        actions = {
            IconButton(onClick = actions.onOpenSettings) { IconTune() }
            IconButton(onClick = { chromeVisible = !chromeVisible }) {
                if (chromeVisible) IconFullscreen() else IconFullscreenExit()
            }
        },
        bottomBar = {
            if (chromeVisible && pageCount > 0) {
                CbzPageScrubberBar(
                    currentPage = state.currentPage,
                    pageCount = pageCount,
                    onJumpToPage = actions.onPageChanged,
                )
            }
        },
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .padding(padding),
        ) {
            when {
                state.error != null ->
                    ErrorState(
                        title = state.error,
                        retryLabel = stringResource(R.string.action_back_to_library),
                        onRetry = actions.onBack,
                    )
                pageCount == 0 -> Box(modifier = Modifier.fillMaxSize())
                state.readingMode == ComicReadingMode.VERTICAL_WEBTOON ->
                    WebtoonPageStream(
                        state = state,
                        actions = actions,
                        onToggleChrome = { chromeVisible = !chromeVisible },
                    )
                else ->
                    PagedComicViewer(
                        state = state,
                        actions = actions,
                        previewPageDecodeError = previewPageDecodeError,
                        onToggleChrome = { chromeVisible = !chromeVisible },
                    )
            }
        }
    }
}

@Composable
private fun PagedComicViewer(
    state: CbzReaderUiState,
    actions: CbzReaderActions,
    previewPageDecodeError: Boolean,
    onToggleChrome: () -> Unit,
) {
    val pageCount = state.pageEntries.size
    val isRtl = state.readingMode == ComicReadingMode.RTL_MANGA
    val pagerState =
        rememberPagerState(
            initialPage = state.currentPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0)),
            pageCount = { pageCount },
        )
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.currentPage) {
        val target = state.currentPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        if (pagerState.currentPage != target) {
            pagerState.scrollToPage(target)
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { page -> actions.onPageChanged(page) }
    }

    HorizontalPager(
        state = pagerState,
        reverseLayout = isRtl,
        beyondViewportPageCount = 1,
        modifier = Modifier.fillMaxSize(),
    ) { pageIndex ->
        val entry = state.pageEntries[pageIndex]
        CbzPageView(
            page =
                CbzPageDescriptor(
                    entryPath = entry,
                    pageNumber = pageIndex + 1,
                    fillWidthOnly = false,
                    initialDecodeFailed = previewPageDecodeError,
                ),
            loadPage = actions.loadPage,
            onTapZone = { zone ->
                when (zone) {
                    ComicTapZone.CENTER -> onToggleChrome()
                    ComicTapZone.LEFT -> {
                        val delta = if (isRtl) 1 else -1
                        val next = (pagerState.currentPage + delta).coerceIn(0, pageCount - 1)
                        scope.launch { pagerState.animateScrollToPage(next) }
                    }
                    ComicTapZone.RIGHT -> {
                        val delta = if (isRtl) -1 else 1
                        val next = (pagerState.currentPage + delta).coerceIn(0, pageCount - 1)
                        scope.launch { pagerState.animateScrollToPage(next) }
                    }
                }
            },
        )
    }
}

@Composable
private fun WebtoonPageStream(
    state: CbzReaderUiState,
    actions: CbzReaderActions,
    onToggleChrome: () -> Unit,
) {
    val listState =
        rememberLazyListState(
            initialFirstVisibleItemIndex = state.currentPage.coerceIn(0, (state.pageEntries.size - 1).coerceAtLeast(0)),
        )

    LaunchedEffect(state.currentPage) {
        val target = state.currentPage.coerceIn(0, (state.pageEntries.size - 1).coerceAtLeast(0))
        if (listState.firstVisibleItemIndex != target) {
            listState.scrollToItem(target)
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { idx -> actions.onPageChanged(idx) }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(state.pageEntries, key = { index, path -> "$index:$path" }) { index, entry ->
            CbzPageView(
                page = CbzPageDescriptor(entryPath = entry, pageNumber = index + 1, fillWidthOnly = true),
                loadPage = actions.loadPage,
                onTapZone = { onToggleChrome() },
            )
        }
    }
}

@Composable
private fun CbzPageScrubberBar(
    currentPage: Int,
    pageCount: Int,
    onJumpToPage: (Int) -> Unit,
) {
    Surface(
        color = Color.Black.copy(alpha = 0.85f),
        modifier = Modifier.fillMaxWidth(),
    ) {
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
                    onClick = { onJumpToPage((currentPage - 1).coerceAtLeast(0)) },
                    enabled = currentPage > 0,
                ) {
                    IconKeyboardArrowLeft(tint = Color.White)
                }
                if (pageCount > 1) {
                    Slider(
                        value = currentPage.toFloat(),
                        onValueChange = { onJumpToPage(it.roundToInt().coerceIn(0, pageCount - 1)) },
                        valueRange = 0f..(pageCount - 1).toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Box(modifier = Modifier.weight(1f))
                }
                IconButton(
                    onClick = { onJumpToPage((currentPage + 1).coerceAtMost(pageCount - 1)) },
                    enabled = currentPage < pageCount - 1,
                ) {
                    IconKeyboardArrowRight(tint = Color.White)
                }
            }
            Text(
                text = stringResource(R.string.page_progress, currentPage + 1, pageCount),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}
