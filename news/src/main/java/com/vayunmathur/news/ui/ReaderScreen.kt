package com.vayunmathur.news.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.IconBookmark
import com.vayunmathur.library.ui.IconBookmarkBorder
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconTextTool
import com.vayunmathur.library.ui.IconZoomIn
import com.vayunmathur.library.ui.IconZoomOut
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.news.R
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.domain.ArticleBlock
import com.vayunmathur.news.domain.ExtractedArticle
import com.vayunmathur.news.platform.NewsViewModel
import com.vayunmathur.library.ui.R as UiR

/**
 * First-class reader: the extracted clean article (title, byline, date,
 * comfortable measure, adjustable size, serif/sans). Reader-only: there
 * is no original-page WebView or open-in-browser affordance. The top
 * app bar is empty apart from back navigation (no generic title), and
 * bookmark, text size and serif live in an icon-only in-content action
 * row below the title.
 */
@Composable
fun ReaderScreen(
    viewModel: NewsViewModel,
    url: String,
    onBack: () -> Unit,
) {
    val body by viewModel.readerBody.collectAsStateWithLifecycle()
    val error by viewModel.readerError.collectAsStateWithLifecycle()
    val bookmarked by viewModel.readerBookmarked.collectAsStateWithLifecycle()
    val textSp by viewModel.readerTextSp.collectAsStateWithLifecycle()
    val serif by viewModel.readerSerif.collectAsStateWithLifecycle()
    LaunchedEffect(url) { viewModel.openArticle(url) }
    ReaderContent(
        body = body,
        error = error,
        bookmarked = bookmarked,
        textSp = textSp,
        serif = serif,
        onToggleBookmark = viewModel::toggleReaderBookmark,
        onTextSp = viewModel::setReaderTextSp,
        onSerif = viewModel::setReaderSerif,
        onRetry = { viewModel.openArticle(url) },
        onBack = onBack,
    )
}

/**
 * Stateless reader body behind [ReaderScreen]: every value is a parameter, so
 * Compose previews (src/screenshotTest) render the real screen from a literal
 * [ExtractedArticle] fixture.
 */
@Composable
internal fun ReaderContent(
    body: ExtractedArticle?,
    error: Boolean,
    bookmarked: Boolean,
    textSp: Int,
    serif: Boolean,
    onToggleBookmark: () -> Unit,
    onTextSp: (Int) -> Unit,
    onSerif: (Boolean) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit = {},
) {
    val listState = rememberLazyListState()
    var lastScrolledUrl by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(body?.url) {
        val loadedUrl = body?.url ?: return@LaunchedEffect
        if (lastScrolledUrl != loadedUrl) {
            listState.scrollToItem(0)
            lastScrolledUrl = loadedUrl
        }
    }
    AppScaffold(
        // No generic "Article" title: the article's own headline is in
        // the content, so the bar carries only back navigation (the
        // empty-title placement the feed uses for its search bar).
        title = "",
        onNavigateBack = onBack,
        isRefreshing = body == null && !error,
        refreshEnabled = false,
    ) { padding ->
        if (error) {
            ErrorState(
                title = stringResource(R.string.reader_loading_failed),
                retryLabel = stringResource(UiR.string.retry),
                onRetry = onRetry,
                modifier = Modifier.padding(padding),
            )
            return@AppScaffold
        }
        // Article text keeps a comfortable measure on wide windows instead
        // of stretching edge to edge; the scroll and actions are unchanged.
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            if (body != null) {
                val family = if (serif) FontFamily.Serif else FontFamily.SansSerif
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    item(key = "reader-header", contentType = "header") {
                        Text(
                            body.title,
                            style = MaterialTheme.typography.headlineMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        if (!body.byline.isNullOrBlank()) {
                            Text(
                                body.byline,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        ReaderActionRow(
                            bookmarked = bookmarked,
                            textSp = textSp,
                            serif = serif,
                            onToggleBookmark = onToggleBookmark,
                            onTextSp = onTextSp,
                            onSerif = onSerif,
                        )
                    }
                    itemsIndexed(
                        items = body.blocks,
                        key = { index, _ -> "block-$index" },
                        contentType = { _, block -> block::class.simpleName },
                    ) { _, block ->
                        ReaderBlockItem(block = block, family = family, textSp = textSp)
                    }
                }
            }
        }
    }
}

/**
 * In-content reader actions: bookmark, serif/sans, and text size.
 * Icon-only (no text labels); each button carries a single clear content
 * description for accessibility, and the serif toggle is tinted primary while
 * serif is active, mirroring the bookmark's filled state.
 */
@Composable
private fun ReaderActionRow(
    bookmarked: Boolean,
    textSp: Int,
    serif: Boolean,
    onToggleBookmark: () -> Unit,
    onTextSp: (Int) -> Unit,
    onSerif: (Boolean) -> Unit,
) {
    val bookmarkDescription =
        stringResource(
            if (bookmarked) R.string.bookmark_remove else R.string.bookmark_save,
        )
    val fontStyleLabel = stringResource(R.string.reader_font_style)
    val serifState = stringResource(if (serif) R.string.reader_serif else R.string.reader_sans)
    val smallerDescription = stringResource(R.string.reader_text_smaller)
    val largerDescription = stringResource(R.string.reader_text_larger)
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        IconButton(
            onClick = onToggleBookmark,
            modifier = Modifier.semantics { contentDescription = bookmarkDescription },
        ) {
            Box(modifier = Modifier.clearAndSetSemantics {}) {
                if (bookmarked) IconBookmark() else IconBookmarkBorder()
            }
        }
        IconButton(
            onClick = { onSerif(!serif) },
            modifier =
                Modifier.semantics {
                    contentDescription = fontStyleLabel
                    stateDescription = serifState
                },
        ) {
            Box(modifier = Modifier.clearAndSetSemantics {}) {
                IconTextTool(
                    tint =
                        if (serif) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
            }
        }
        IconButton(
            onClick = { onTextSp(textSp - 1) },
            enabled = textSp > NewsPrefs.MIN_TEXT_SP,
            modifier = Modifier.semantics { contentDescription = smallerDescription },
        ) {
            Box(modifier = Modifier.clearAndSetSemantics {}) {
                IconZoomOut()
            }
        }
        IconButton(
            onClick = { onTextSp(textSp + 1) },
            enabled = textSp < NewsPrefs.MAX_TEXT_SP,
            modifier = Modifier.semantics { contentDescription = largerDescription },
        ) {
            Box(modifier = Modifier.clearAndSetSemantics {}) {
                IconZoomIn()
            }
        }
    }
}

@Composable
private fun ReaderBlockItem(
    block: ArticleBlock,
    family: FontFamily,
    textSp: Int,
) {
    when (block) {
        is ArticleBlock.Heading ->
            Text(
                block.text,
                style = MaterialTheme.typography.titleLarge,
                modifier =
                    Modifier
                        .padding(top = 20.dp, bottom = 6.dp)
                        .semantics { heading() },
            )
        is ArticleBlock.Paragraph ->
            Text(
                block.text,
                fontFamily = family,
                fontSize = textSp.sp,
                lineHeight = (textSp * 1.55f).sp,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        is ArticleBlock.Image ->
            AsyncImage(
                model = block.url,
                contentDescription = block.caption,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                contentScale = ContentScale.FillWidth,
            )
    }
}
