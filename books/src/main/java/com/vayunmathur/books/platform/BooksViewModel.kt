package com.vayunmathur.books.platform

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.books.R
import com.vayunmathur.books.data.BookImportResult
import com.vayunmathur.books.data.BookStorage
import com.vayunmathur.books.data.BookmarkEntity
import com.vayunmathur.books.data.BooksPrefs
import com.vayunmathur.books.data.BooksRepository
import com.vayunmathur.books.data.EpubProgressUpdate
import com.vayunmathur.books.data.HighlightDraft
import com.vayunmathur.books.data.LibraryDisplayPrefs
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.BookItem
import com.vayunmathur.books.domain.CbzParseResult
import com.vayunmathur.books.domain.CbzParser
import com.vayunmathur.books.domain.ComicReadingMode
import com.vayunmathur.books.domain.EpubParseResult
import com.vayunmathur.books.domain.EpubParser
import com.vayunmathur.books.domain.LibraryFilter
import com.vayunmathur.books.domain.LibraryQuery
import com.vayunmathur.books.domain.LibrarySort
import com.vayunmathur.books.domain.LibraryViewMode
import com.vayunmathur.books.domain.ReaderSettings
import com.vayunmathur.books.domain.safeEnumValueOf
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * ViewModel owning offline bookshelf state, EPUB/CBZ reader state, bookmarks, highlights,
 * in-book full-text search, and SAF/intent imports.
 */
class BooksViewModel internal constructor(
    app: Application,
    private val savedStateHandle: SavedStateHandle,
    private val repository: BooksRepository,
    private val prefs: BooksPrefs,
    private val storage: BookStorage,
    private val ioDispatcher: CoroutineDispatcher,
) : AndroidViewModel(app) {
    constructor(
        app: Application,
        savedStateHandle: SavedStateHandle,
    ) : this(
        app = app,
        savedStateHandle = savedStateHandle,
        repository = BooksRepository.get(app),
        prefs = BooksPrefs(app),
        storage = BookStorage(app),
        ioDispatcher = Dispatchers.IO,
    )

    private val pageCache = ComicPageCache()
    private val jumpToken = AtomicLong(1L)
    private var epubObserveJob: Job? = null
    private var searchJob: Job? = null

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once initial Room catalog and DataStore preferences have emitted. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val isImporting = MutableStateFlow(false)
    private val searchQuery = savedStateHandle.getStateFlow(KEY_SEARCH_QUERY, "")
    private val activeFilterName = savedStateHandle.getStateFlow(KEY_FILTER, LibraryFilter.ALL.name)

    /** Live normalized reader typography and theme settings. */
    val readerSettings: StateFlow<ReaderSettings> =
        prefs.readerSettings
            .stateIn(viewModelScope, SharingStarted.Eagerly, ReaderSettings())

    private val allBooks: StateFlow<List<BookItem>> =
        repository.books
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val displayPrefs: StateFlow<LibraryDisplayPrefs> =
        prefs.libraryDisplay
            .stateIn(viewModelScope, SharingStarted.Eagerly, LibraryDisplayPrefs())

    /** Lookup map for resolving a book by primary key in dialogs and routes. */
    val booksById: StateFlow<Map<Long, BookItem>> =
        allBooks
            .map { list -> list.associateBy { it.id } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Filtered, sorted bookshelf UI state. */
    val libraryState: StateFlow<LibraryUiState> =
        combine(
            allBooks,
            searchQuery,
            activeFilterName,
            displayPrefs,
            isImporting,
        ) { books, query, filterName, display, importing ->
            val filter = safeEnumValueOf(filterName, LibraryFilter.ALL)
            LibraryUiState(
                books = LibraryQuery.filterAndSort(books, query, filter, display.sort),
                totalBookCount = books.size,
                searchQuery = query,
                filter = filter,
                sort = display.sort,
                viewMode = display.viewMode,
                isImporting = importing,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryUiState())

    private val _epubState = MutableStateFlow(EpubReaderUiState())

    /** Active EPUB reader session state. */
    val epubState: StateFlow<EpubReaderUiState> = _epubState.asStateFlow()

    private val _cbzState = MutableStateFlow(CbzReaderUiState())

    /** Active CBZ comic/manga reader session state. */
    val cbzState: StateFlow<CbzReaderUiState> = _cbzState.asStateFlow()

    private val _searchState = MutableStateFlow(BookSearchUiState())

    /** Active in-book EPUB full-text search state. */
    val searchState: StateFlow<BookSearchUiState> = _searchState.asStateFlow()

    init {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                repository.books.first()
                prefs.libraryDisplay.first()
            }
            _hasLoaded.value = true
        }
    }

    /** Updates the bookshelf search query. */
    fun setSearchQuery(query: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = query
    }

    /** Updates the bookshelf filter chip selection. */
    fun setFilter(filter: LibraryFilter) {
        savedStateHandle[KEY_FILTER] = filter.name
    }

    /** Persists the bookshelf sort order. */
    fun setSort(sort: LibrarySort) {
        viewModelScope.launch(ioDispatcher) { prefs.setSort(sort) }
    }

    /** Toggles between grid and list bookshelf layouts. */
    fun toggleViewMode() {
        val next =
            if (displayPrefs.value.viewMode == LibraryViewMode.GRID) {
                LibraryViewMode.LIST
            } else {
                LibraryViewMode.GRID
            }
        viewModelScope.launch(ioDispatcher) { prefs.setViewMode(next) }
    }

    /** Imports an EPUB or CBZ from [uri] into app-private storage and invokes [onImported] on success. */
    fun importBook(
        uri: Uri,
        onImported: (BookItem) -> Unit = {},
    ) {
        viewModelScope.launch {
            isImporting.value = true
            val result =
                withContext(ioDispatcher) {
                    storage.importFromUri(uri, readerSettings.value.defaultComicMode)
                }
            when (result) {
                is BookImportResult.Success -> {
                    val insertedId = withContext(ioDispatcher) { repository.insertBook(result.entity) }
                    val item = withContext(ioDispatcher) { repository.getBookById(insertedId) }
                    AppMessages.show(getApplication<Application>().getString(R.string.status_book_imported))
                    if (item != null) onImported(item)
                }
                is BookImportResult.Failure -> {
                    AppMessages.show(getApplication<Application>().getString(R.string.error_import_failed))
                }
            }
            isImporting.value = false
        }
    }

    /** Opens an EPUB book by [bookId], restores its last chapter/offset, and observes bookmarks/highlights. */
    fun openEpub(bookId: Long) {
        if (_epubState.value.book?.id == bookId && _epubState.value.spine.isNotEmpty() && !_epubState.value.isLoading) {
            return
        }
        epubObserveJob?.cancel()
        _epubState.value = EpubReaderUiState(isLoading = true)
        viewModelScope.launch {
            val book = withContext(ioDispatcher) { repository.getBookById(bookId) }
            val file = book?.let { storage.resolveBookFile(it.fileName) }
            if (book == null || book.format != BookFormat.EPUB || file == null) {
                _epubState.value =
                    EpubReaderUiState(
                        error = getApplication<Application>().getString(R.string.error_book_open_failed),
                    )
                return@launch
            }
            val parsed = withContext(ioDispatcher) { EpubParser.parseMetadata(file, book.title) }
            if (parsed !is EpubParseResult.Success) {
                _epubState.value =
                    EpubReaderUiState(
                        book = book,
                        error = getApplication<Application>().getString(R.string.error_book_open_failed),
                    )
                return@launch
            }
            val chapterIdx = book.currentChapter.coerceIn(0, (parsed.book.spine.size - 1).coerceAtLeast(0))
            val blocks =
                withContext(ioDispatcher) {
                    EpubParser.loadChapter(file, parsed.book.spine[chapterIdx].entryPath)
                }
            val offset = book.currentOffset.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
            _epubState.value =
                EpubReaderUiState(
                    book = book,
                    spine = parsed.book.spine,
                    toc = parsed.book.toc,
                    currentChapter = chapterIdx,
                    currentBlockOffset = offset,
                    chapterBlocks = blocks,
                    isLoading = false,
                    jumpTarget = EpubJumpTarget(chapterIdx, offset, jumpToken.incrementAndGet()),
                )
            _searchState.value = BookSearchUiState(bookId = book.id, bookTitle = book.title)
            observeEpubAnnotations(bookId)
        }
    }

    /** Navigates the active EPUB reader to [chapterIndex] and optional [blockOffset]. */
    fun goToEpubChapter(
        chapterIndex: Int,
        blockOffset: Int = 0,
    ) {
        val current = _epubState.value
        val book = current.book ?: return
        val spineItem = current.spine.getOrNull(chapterIndex) ?: return
        val file = storage.resolveBookFile(book.fileName) ?: return
        viewModelScope.launch {
            val blocks =
                if (chapterIndex == current.currentChapter && current.chapterBlocks.isNotEmpty()) {
                    current.chapterBlocks
                } else {
                    _epubState.update { it.copy(isLoading = true) }
                    withContext(ioDispatcher) { EpubParser.loadChapter(file, spineItem.entryPath) }
                }
            val clampedOffset = blockOffset.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
            _epubState.update {
                it.copy(
                    currentChapter = chapterIndex,
                    currentBlockOffset = clampedOffset,
                    chapterBlocks = blocks,
                    isLoading = false,
                    jumpTarget = EpubJumpTarget(chapterIndex, clampedOffset, jumpToken.incrementAndGet()),
                )
            }
            persistEpubPosition(book.id, chapterIndex, clampedOffset, current.spine.size, blocks.size)
        }
    }

    /** Records scroll progress for automatic EPUB resume persistence. */
    fun onEpubScrollPositionChanged(
        chapterIndex: Int,
        blockIndex: Int,
    ) {
        val current = _epubState.value
        val book = current.book ?: return
        if (chapterIndex != current.currentChapter) return
        val safeBlock = blockIndex.coerceIn(0, (current.chapterBlocks.size - 1).coerceAtLeast(0))
        if (safeBlock == current.currentBlockOffset) return
        _epubState.update { it.copy(currentBlockOffset = safeBlock) }
        viewModelScope.launch(ioDispatcher) {
            persistEpubPosition(book.id, chapterIndex, safeBlock, current.spine.size, current.chapterBlocks.size)
        }
    }

    /** Adds a bookmark at the active EPUB chapter and block offset. */
    fun addCurrentBookmark() {
        val current = _epubState.value
        val book = current.book ?: return
        val chapterTitle =
            current.currentChapterTitle.ifBlank {
                getApplication<Application>().getString(R.string.chapter_fallback, current.currentChapter + 1)
            }
        viewModelScope.launch(ioDispatcher) {
            repository.addBookmark(
                BookmarkEntity(
                    bookId = book.id,
                    chapterIndex = current.currentChapter,
                    offsetIndex = current.currentBlockOffset,
                    label = chapterTitle,
                    createdAtMillis = System.currentTimeMillis(),
                ),
            )
            AppMessages.show(getApplication<Application>().getString(R.string.status_bookmark_added))
        }
    }

    /** Deletes a bookmark by [bookmarkId]. */
    fun deleteBookmark(bookmarkId: Long) {
        viewModelScope.launch(ioDispatcher) { repository.deleteBookmark(bookmarkId) }
    }

    /** Saves or updates an EPUB highlight and optional study note. */
    fun saveHighlight(request: HighlightSaveRequest) {
        viewModelScope.launch(ioDispatcher) {
            repository.saveHighlight(
                HighlightDraft(
                    id = request.id,
                    bookId = request.bookId,
                    chapterIndex = request.chapterIndex,
                    paragraphIndex = request.paragraphIndex,
                    excerpt = request.excerpt,
                    note = request.note,
                    color = request.color,
                    createdAtMillis = System.currentTimeMillis(),
                ),
            )
            AppMessages.show(getApplication<Application>().getString(R.string.status_highlight_saved))
        }
    }

    /** Deletes an EPUB highlight by [highlightId]. */
    fun deleteHighlight(highlightId: Long) {
        viewModelScope.launch(ioDispatcher) { repository.deleteHighlight(highlightId) }
    }

    /** Updates reader typography, margins, font family, or theme in DataStore. */
    fun updateReaderSettings(transform: (ReaderSettings) -> ReaderSettings) {
        val updated = transform(readerSettings.value).normalized()
        viewModelScope.launch(ioDispatcher) { prefs.updateReaderSettings(updated) }
    }

    /** Runs full-text search across the active EPUB book's chapters. */
    fun searchInActiveEpub(query: String) {
        val current = _epubState.value
        val book = current.book ?: return
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _searchState.value = BookSearchUiState(bookId = book.id, bookTitle = book.title, query = query)
            return
        }
        val file = storage.resolveBookFile(book.fileName) ?: return
        _searchState.value =
            BookSearchUiState(
                bookId = book.id,
                bookTitle = book.title,
                query = query,
                isSearching = true,
            )
        searchJob =
            viewModelScope.launch {
                val hits = withContext(ioDispatcher) { EpubParser.searchBook(file, current.spine, trimmed) }
                _searchState.update { it.copy(hits = hits, isSearching = false) }
            }
    }

    /** Opens a CBZ comic by [bookId] and restores its last page and reading direction mode. */
    fun openCbz(bookId: Long) {
        val current = _cbzState.value
        if (current.book?.id == bookId && current.pageEntries.isNotEmpty() && !current.isLoading) {
            return
        }
        _cbzState.value = CbzReaderUiState(isLoading = true)
        viewModelScope.launch {
            val book = withContext(ioDispatcher) { repository.getBookById(bookId) }
            val file = book?.let { storage.resolveBookFile(it.fileName) }
            if (book == null || book.format != BookFormat.CBZ || file == null) {
                _cbzState.value =
                    CbzReaderUiState(
                        error = getApplication<Application>().getString(R.string.error_book_open_failed),
                    )
                return@launch
            }
            val parsed = withContext(ioDispatcher) { CbzParser.parse(file, book.title) }
            if (parsed !is CbzParseResult.Success) {
                _cbzState.value =
                    CbzReaderUiState(
                        book = book,
                        error = getApplication<Application>().getString(R.string.error_book_open_failed),
                    )
                return@launch
            }
            val page = book.currentPage.coerceIn(0, (parsed.comic.pageEntryPaths.size - 1).coerceAtLeast(0))
            _cbzState.value =
                CbzReaderUiState(
                    book = book,
                    pageEntries = parsed.comic.pageEntryPaths,
                    currentPage = page,
                    readingMode = book.comicMode,
                    isLoading = false,
                )
        }
    }

    /** Persists active CBZ page index for automatic resume. */
    fun onCbzPageChanged(pageIndex: Int) {
        val current = _cbzState.value
        val book = current.book ?: return
        val maxIdx = (current.pageEntries.size - 1).coerceAtLeast(0)
        val clamped = pageIndex.coerceIn(0, maxIdx)
        if (clamped == current.currentPage) return
        _cbzState.update { it.copy(currentPage = clamped) }
        val progress = LibraryQuery.cbzProgressFraction(clamped, current.pageEntries.size)
        viewModelScope.launch(ioDispatcher) {
            repository.updateCbzProgress(book.id, clamped, progress, System.currentTimeMillis())
        }
    }

    /** Updates reading direction mode for a CBZ comic and saves it as the default preference. */
    fun setComicReadingMode(
        bookId: Long,
        mode: ComicReadingMode,
    ) {
        if (_cbzState.value.book?.id == bookId) {
            _cbzState.update { it.copy(readingMode = mode) }
        }
        viewModelScope.launch(ioDispatcher) {
            repository.updateComicMode(bookId, mode)
            prefs.updateReaderSettings(readerSettings.value.copy(defaultComicMode = mode))
        }
    }

    /** Decodes and caches one downsampled CBZ comic page bitmap off the main thread. */
    suspend fun loadCbzPageBitmap(
        bookId: Long,
        entryPath: String,
        maxDimensionPx: Int,
    ): Bitmap? {
        val key = "cbz:$bookId:$entryPath:$maxDimensionPx"
        pageCache.get(key)?.let { return it }
        val file = resolveBookFileFor(bookId) ?: return null
        return withContext(ioDispatcher) {
            val bytes = CbzParser.readPageBytes(file, entryPath) ?: return@withContext null
            BookStorage.decodeDownsampledBitmap(bytes, maxDimensionPx)?.also { pageCache.put(key, it) }
        }
    }

    /** Decodes and caches one downsampled embedded EPUB illustration off the main thread. */
    suspend fun loadEpubImageBitmap(
        bookId: Long,
        entryPath: String,
        maxDimensionPx: Int,
    ): Bitmap? {
        val key = "epub:$bookId:$entryPath:$maxDimensionPx"
        pageCache.get(key)?.let { return it }
        val file = resolveBookFileFor(bookId) ?: return null
        return withContext(ioDispatcher) {
            val bytes = EpubParser.extractEntryBytes(file, entryPath) ?: return@withContext null
            BookStorage.decodeDownsampledBitmap(bytes, maxDimensionPx)?.also { pageCache.put(key, it) }
        }
    }

    /** Toggles finished state for a book in the library. */
    fun setBookFinished(
        bookId: Long,
        finished: Boolean,
    ) {
        viewModelScope.launch(ioDispatcher) { repository.updateFinished(bookId, finished) }
    }

    /** Deletes a book and its private archive/cover files from storage. */
    fun deleteBook(bookId: Long) {
        viewModelScope.launch(ioDispatcher) {
            repository.deleteBook(bookId)
            AppMessages.show(getApplication<Application>().getString(R.string.status_book_deleted))
        }
    }

    private fun observeEpubAnnotations(bookId: Long) {
        epubObserveJob =
            viewModelScope.launch {
                combine(
                    repository.bookmarksFlow(bookId),
                    repository.highlightsFlow(bookId),
                ) { bookmarks, highlights -> bookmarks to highlights }
                    .collect { (bookmarks, highlights) ->
                        _epubState.update { it.copy(bookmarks = bookmarks, highlights = highlights) }
                    }
            }
    }

    private suspend fun persistEpubPosition(
        bookId: Long,
        chapterIndex: Int,
        blockOffset: Int,
        chapterCount: Int,
        blockCount: Int,
    ) {
        val progress = LibraryQuery.epubProgressFraction(chapterIndex, chapterCount, blockOffset, blockCount)
        repository.updateEpubProgress(
            EpubProgressUpdate(
                bookId = bookId,
                chapterIndex = chapterIndex,
                blockOffset = blockOffset,
                progressFraction = progress,
                openedAtMillis = System.currentTimeMillis(),
            ),
        )
    }

    private suspend fun resolveBookFileFor(bookId: Long): File? {
        val known = booksById.value[bookId] ?: withContext(ioDispatcher) { repository.getBookById(bookId) }
        return known?.let { storage.resolveBookFile(it.fileName) }
    }

    override fun onCleared() {
        pageCache.clear()
    }

    private companion object {
        private const val KEY_SEARCH_QUERY = "books_search_query"
        private const val KEY_FILTER = "books_filter"
    }
}
