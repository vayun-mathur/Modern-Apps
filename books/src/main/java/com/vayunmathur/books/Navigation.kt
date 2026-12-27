package com.vayunmathur.books

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.domain.BookItem
import com.vayunmathur.books.platform.BooksViewModel
import com.vayunmathur.books.ui.BooksLoadingScreen
import com.vayunmathur.books.ui.LibraryActions
import com.vayunmathur.books.ui.LibraryScreen
import com.vayunmathur.books.ui.dialogEntries
import com.vayunmathur.books.ui.readerEntries
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack

/** Navigation host wiring the bookshelf, EPUB/CBZ readers, in-book search, and all modal dialogs. */
@Composable
fun Navigation(
    viewModel: BooksViewModel,
    externalImportUri: Uri? = null,
    onExternalImportConsumed: () -> Unit = {},
) {
    val pickerUnavailableMessage = stringResource(R.string.error_file_picker_unavailable)
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Library },
        )

    fun openBook(book: BookItem) {
        val route = if (book.format == BookFormat.EPUB) Route.EpubReader(book.id) else Route.CbzReader(book.id)
        backStack.add(route)
    }

    val documentPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) viewModel.importBook(uri, ::openBook)
        }

    fun launchDocumentPicker() {
        try {
            documentPicker.launch(
                arrayOf(
                    "application/epub+zip",
                    "application/vnd.comicbook+zip",
                    "application/x-cbz",
                    "application/zip",
                    "application/octet-stream",
                ),
            )
        } catch (_: ActivityNotFoundException) {
            AppMessages.show(pickerUnavailableMessage)
        }
    }

    LaunchedEffect(externalImportUri, hasLoaded) {
        val uri = externalImportUri ?: return@LaunchedEffect
        if (!hasLoaded) return@LaunchedEffect
        onExternalImportConsumed()
        viewModel.importBook(uri, ::openBook)
    }

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) { BooksLoadingScreen() }
        entry<Route.Library>(metadata = ListPage()) {
            val libraryState by viewModel.libraryState.collectAsStateWithLifecycle()
            LibraryScreen(
                state = libraryState,
                actions =
                    LibraryActions(
                        onSearchQueryChange = viewModel::setSearchQuery,
                        onSelectFilter = viewModel::setFilter,
                        onSelectSort = viewModel::setSort,
                        onToggleViewMode = viewModel::toggleViewMode,
                        onImportClick = ::launchDocumentPicker,
                        onOpenBook = ::openBook,
                        onOpenBookDetails = { book -> backStack.add(Route.BookDetailsDialog(book.id)) },
                    ),
            )
        }
        readerEntries(viewModel, backStack)
        dialogEntries(viewModel, backStack)
    }
}
