package com.vayunmathur.books.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.books.Route
import com.vayunmathur.books.domain.HighlightColor
import com.vayunmathur.books.platform.BooksViewModel
import com.vayunmathur.books.platform.HighlightSaveRequest
import com.vayunmathur.books.ui.dialogs.BookDetailsDialog
import com.vayunmathur.books.ui.dialogs.CbzSettingsDialog
import com.vayunmathur.books.ui.dialogs.DeleteBookDialog
import com.vayunmathur.books.ui.dialogs.EpubHighlightDialog
import com.vayunmathur.books.ui.dialogs.EpubSettingsDialog
import com.vayunmathur.books.ui.dialogs.EpubTocActions
import com.vayunmathur.books.ui.dialogs.EpubTocContent
import com.vayunmathur.books.ui.dialogs.EpubTocDialog
import com.vayunmathur.books.ui.dialogs.HighlightDialogActions
import com.vayunmathur.books.ui.dialogs.HighlightDialogState
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.NavBackStack

private const val MAX_HIGHLIGHT_EXCERPT_CHARS = 280
private const val EPUB_IMAGE_MAX_DIM_PX = 1600
private const val CBZ_PAGE_MAX_DIM_PX = 2048

/** Reader and in-book search destination entries for [com.vayunmathur.books.Navigation]. */
internal fun EntryProviderScope<Route>.readerEntries(
    viewModel: BooksViewModel,
    backStack: NavBackStack<Route>,
) {
    entry<Route.EpubReader>(metadata = DetailPage()) { route ->
        LaunchedEffect(route.bookId) { viewModel.openEpub(route.bookId) }
        val epubState by viewModel.epubState.collectAsStateWithLifecycle()
        val settings by viewModel.readerSettings.collectAsStateWithLifecycle()
        EpubReaderScreen(
            state = epubState,
            settings = settings,
            actions =
                EpubReaderActions(
                    onBack = backStack::pop,
                    onOpenToc = { backStack.add(Route.EpubTocDialog(route.bookId, epubState.currentChapter)) },
                    onOpenSearch = { backStack.add(Route.EpubSearch(route.bookId)) },
                    onOpenSettings = { backStack.add(Route.EpubSettingsDialog) },
                    onAddBookmark = viewModel::addCurrentBookmark,
                    onSelectChapter = { idx -> viewModel.goToEpubChapter(idx, 0) },
                    onPositionChanged = viewModel::onEpubScrollPositionChanged,
                    onBlockHighlightClick = { blockIdx, excerpt, existing ->
                        backStack.add(
                            Route.EpubHighlightDialog(
                                bookId = route.bookId,
                                chapterIndex = epubState.currentChapter,
                                paragraphIndex = blockIdx,
                                excerpt = excerpt.take(MAX_HIGHLIGHT_EXCERPT_CHARS),
                                highlightId = existing?.id ?: 0L,
                            ),
                        )
                    },
                    loadImage = { path -> viewModel.loadEpubImageBitmap(route.bookId, path, EPUB_IMAGE_MAX_DIM_PX) },
                ),
        )
    }
    entry<Route.EpubSearch>(metadata = DetailPage()) { _ ->
        val searchState by viewModel.searchState.collectAsStateWithLifecycle()
        EpubSearchScreen(
            state = searchState,
            onQueryChange = viewModel::searchInActiveEpub,
            onSelectHit = { hit ->
                viewModel.goToEpubChapter(hit.chapterIndex, hit.paragraphIndex)
                backStack.pop()
            },
            onBack = backStack::pop,
        )
    }
    entry<Route.CbzReader>(metadata = FullscreenPage()) { route ->
        LaunchedEffect(route.bookId) { viewModel.openCbz(route.bookId) }
        val cbzState by viewModel.cbzState.collectAsStateWithLifecycle()
        CbzReaderScreen(
            state = cbzState,
            actions =
                CbzReaderActions(
                    onBack = backStack::pop,
                    onOpenSettings = { backStack.add(Route.CbzSettingsDialog(route.bookId)) },
                    onPageChanged = viewModel::onCbzPageChanged,
                    loadPage = { path -> viewModel.loadCbzPageBitmap(route.bookId, path, CBZ_PAGE_MAX_DIM_PX) },
                ),
        )
    }
}

/** Dialog destination entries for [com.vayunmathur.books.Navigation]. */
internal fun EntryProviderScope<Route>.dialogEntries(
    viewModel: BooksViewModel,
    backStack: NavBackStack<Route>,
) {
    entry<Route.BookDetailsDialog>(metadata = DialogPage()) { route ->
        val booksById by viewModel.booksById.collectAsStateWithLifecycle()
        val book = booksById[route.bookId]
        if (book == null) {
            LaunchedEffect(route.bookId) { backStack.pop() }
        } else {
            BookDetailsDialog(
                book = book,
                onToggleFinished = { finished -> viewModel.setBookFinished(book.id, finished) },
                onRequestDelete = {
                    backStack.pop()
                    backStack.add(Route.DeleteBookDialog(book.id, book.title))
                },
                onDismiss = backStack::pop,
            )
        }
    }
    entry<Route.DeleteBookDialog>(metadata = DialogPage()) { route ->
        DeleteBookDialog(
            bookTitle = route.title,
            onConfirm = {
                viewModel.deleteBook(route.bookId)
                backStack.pop()
            },
            onDismiss = backStack::pop,
        )
    }
    entry<Route.EpubSettingsDialog>(metadata = DialogPage()) {
        val settings by viewModel.readerSettings.collectAsStateWithLifecycle()
        EpubSettingsDialog(
            settings = settings,
            onUpdateSettings = viewModel::updateReaderSettings,
            onDismiss = backStack::pop,
        )
    }
    entry<Route.EpubTocDialog>(metadata = DialogPage()) { route ->
        val epubState by viewModel.epubState.collectAsStateWithLifecycle()
        EpubTocDialog(
            content =
                EpubTocContent(
                    toc = epubState.toc,
                    currentChapter = route.currentChapter,
                    bookmarks = epubState.bookmarks,
                    highlights = epubState.highlights,
                ),
            actions =
                EpubTocActions(
                    onSelectChapter = { chapter, offset ->
                        viewModel.goToEpubChapter(chapter, offset)
                        backStack.pop()
                    },
                    onDeleteBookmark = viewModel::deleteBookmark,
                    onDeleteHighlight = viewModel::deleteHighlight,
                    onDismiss = backStack::pop,
                ),
        )
    }
    entry<Route.EpubHighlightDialog>(metadata = DialogPage()) { route ->
        val epubState by viewModel.epubState.collectAsStateWithLifecycle()
        val existing = epubState.highlights.firstOrNull { it.id == route.highlightId && route.highlightId > 0L }
        EpubHighlightDialog(
            state =
                HighlightDialogState(
                    excerpt = route.excerpt,
                    initialColor = existing?.color ?: HighlightColor.YELLOW,
                    initialNote = existing?.note.orEmpty(),
                    canDelete = existing != null,
                ),
            actions =
                HighlightDialogActions(
                    onSave = { color, note ->
                        viewModel.saveHighlight(
                            HighlightSaveRequest(
                                id = existing?.id ?: 0L,
                                bookId = route.bookId,
                                chapterIndex = route.chapterIndex,
                                paragraphIndex = route.paragraphIndex,
                                excerpt = route.excerpt,
                                note = note,
                                color = color,
                            ),
                        )
                        backStack.pop()
                    },
                    onDelete = {
                        existing?.let { viewModel.deleteHighlight(it.id) }
                        backStack.pop()
                    },
                    onDismiss = backStack::pop,
                ),
        )
    }
    entry<Route.CbzSettingsDialog>(metadata = DialogPage()) { route ->
        val cbzState by viewModel.cbzState.collectAsStateWithLifecycle()
        CbzSettingsDialog(
            selectedMode = cbzState.readingMode,
            onSelectMode = { mode -> viewModel.setComicReadingMode(route.bookId, mode) },
            onDismiss = backStack::pop,
        )
    }
}
