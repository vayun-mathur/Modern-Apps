package com.vayunmathur.news.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconBookmark
import com.vayunmathur.library.ui.IconBookmarkBorder
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconOpenInNew
import com.vayunmathur.library.ui.IconTextTool
import com.vayunmathur.library.ui.IconZoomIn
import com.vayunmathur.library.ui.IconZoomOut
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.news.R
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.domain.ArticleBlock
import com.vayunmathur.news.domain.ExtractedArticle
import com.vayunmathur.news.domain.isValidBrowserUrl
import com.vayunmathur.news.platform.NewsViewModel

/**
 * First-class reader: the extracted clean article (title, byline, date,
 * comfortable measure, adjustable size, serif/sans), plus an external
 * browser fallback whenever extraction fails (and a subtle top-bar action).
 * The top app bar carries no generic title (the headline is in the content).
 */
@Composable
fun ReaderScreen(
    viewModel: NewsViewModel,
    url: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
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
        canOpenInBrowser = isValidBrowserUrl(url),
        onToggleBookmark = viewModel::toggleReaderBookmark,
        onTextSp = viewModel::setReaderTextSp,
        onSerif = viewModel::setReaderSerif,
        onRetry = { viewModel.openArticle(url) },
        onOpenInBrowser = { launchArticleInBrowser(context, url) },
        onBack = onBack,
    )
}

/** Launches [url] in an external browser after strictly validating the HTTP(S) scheme. */
internal fun launchArticleInBrowser(
    context: Context,
    url: String,
): Boolean {
    val failureMessage = context.getString(R.string.reader_open_in_browser_failed)
    val trimmed = url.trim()
    if (!isValidBrowserUrl(trimmed)) {
        AppMessages.show(failureMessage)
        return false
    }
    return ExternalIntents.launch(
        context = context,
        intent = Intent(Intent.ACTION_VIEW, trimmed.toUri()),
        failureMessage = failureMessage,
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
    canOpenInBrowser: Boolean = true,
    onOpenInBrowser: () -> Unit = {},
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
        title = "",
        onNavigateBack = onBack,
        actions = {
            ReaderActionButtons(
                bookmarked = bookmarked,
                textSp = textSp,
                serif = serif,
                canOpenInBrowser = canOpenInBrowser,
                onToggleBookmark = onToggleBookmark,
                onTextSp = onTextSp,
                onSerif = onSerif,
                onOpenInBrowser = onOpenInBrowser,
            )
        },
        isRefreshing = body == null && !error,
        refreshEnabled = false,
    ) { padding ->
        if (error) {
            ReaderErrorFallback(
                canOpenInBrowser = canOpenInBrowser,
                onRetry = onRetry,
                onOpenInBrowser = onOpenInBrowser,
                modifier = Modifier.padding(padding),
            )
            return@AppScaffold
        }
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

@Composable
private fun ReaderErrorFallback(
    canOpenInBrowser: Boolean,
    onRetry: () -> Unit,
    onOpenInBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DesktopMaxWidthContainer(modifier = modifier) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.reader_loading_failed),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = onRetry) {
                        Text(stringResource(R.string.retry), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = onOpenInBrowser, enabled = canOpenInBrowser) {
                        Text(
                            stringResource(R.string.reader_open_in_browser),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Reader app-bar actions: bookmark, serif/sans, text size, and open in browser. */
@Composable
private fun ReaderActionButtons(
    bookmarked: Boolean,
    textSp: Int,
    serif: Boolean,
    canOpenInBrowser: Boolean,
    onToggleBookmark: () -> Unit,
    onTextSp: (Int) -> Unit,
    onSerif: (Boolean) -> Unit,
    onOpenInBrowser: () -> Unit,
) {
    val bookmarkDesc = stringResource(if (bookmarked) R.string.bookmark_remove else R.string.bookmark_save)
    val fontStyleLabel = stringResource(R.string.reader_font_style)
    val serifState = stringResource(if (serif) R.string.reader_serif else R.string.reader_sans)
    val smallerDesc = stringResource(R.string.reader_text_smaller)
    val largerDesc = stringResource(R.string.reader_text_larger)
    val openInBrowserDesc = stringResource(R.string.reader_open_in_browser)
    val serifTint =
        if (serif) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    IconButton(
        onClick = onToggleBookmark,
        modifier = Modifier.semantics { contentDescription = bookmarkDesc },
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
        Box(modifier = Modifier.clearAndSetSemantics {}) { IconTextTool(tint = serifTint) }
    }
    IconButton(
        onClick = { onTextSp(textSp - 1) },
        enabled = textSp > NewsPrefs.MIN_TEXT_SP,
        modifier = Modifier.semantics { contentDescription = smallerDesc },
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}) { IconZoomOut() }
    }
    IconButton(
        onClick = { onTextSp(textSp + 1) },
        enabled = textSp < NewsPrefs.MAX_TEXT_SP,
        modifier = Modifier.semantics { contentDescription = largerDesc },
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}) { IconZoomIn() }
    }
    IconButton(
        onClick = onOpenInBrowser,
        enabled = canOpenInBrowser,
        modifier = Modifier.semantics { contentDescription = openInBrowserDesc },
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}) { IconOpenInNew() }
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
                modifier = Modifier.padding(top = 20.dp, bottom = 6.dp).semantics { heading() },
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
