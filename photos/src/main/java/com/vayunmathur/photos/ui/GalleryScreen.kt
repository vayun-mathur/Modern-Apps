package com.vayunmathur.photos.ui

// SCAFFOLD SEARCH EXCEPTION: expandable SearchBar supplied as the AppScaffold topBar; its expanded overlay is the search-results photo grid

import com.vayunmathur.library.util.DateNameStyle
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SearchBar
import com.vayunmathur.library.ui.SearchBarDefaults
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.invisibleClickable
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.photos.ui.LocalColumnCount
import com.vayunmathur.photos.ui.NavigationBar
import com.vayunmathur.photos.platform.pushPhoto
import com.vayunmathur.photos.R
import com.vayunmathur.photos.Route
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.domain.FavoriteRule
import com.vayunmathur.photos.platform.GalleryActions
import com.vayunmathur.photos.platform.GalleryUiState
import com.vayunmathur.photos.platform.GalleryViewModel
import com.vayunmathur.photos.platform.ImageLoader
import com.vayunmathur.photos.platform.SearchAiState
import com.vayunmathur.photos.platform.SecureFolderViewModel
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import com.vayunmathur.library.util.localizedMonthNames
import kotlin.math.roundToInt
import kotlin.time.Instant
import com.vayunmathur.library.R as LibraryR

/**
 * The gallery grid, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    backStack: NavBackStack<Route>,
    state: GalleryUiState,
    actions: GalleryActions,
    /**
     * Seed for the screen's own UI-only state (whether the search bar is expanded). The app
     * always takes the default; a preview sets it to capture that view without driving the UI.
     */
    initialSearchActive: Boolean = false,
    /**
     * How a grid tile paints its photo. Previews pass a placeholder, because Layoutlib has
     * neither MediaStore nor the [ImageLoader] singleton MainActivity initialises.
     */
    thumbnail: @Composable (Photo, Modifier) -> Unit = { photo, modifier -> ImageLoader.PhotoItem(photo, modifier) },
) {
    var columnCount by LocalColumnCount.current
    val gridColumns = adaptivePhotoGridColumns(columnCount)
    var searchActive by rememberSaveable { mutableStateOf(initialSearchActive) }
    val isSelectionMode = state.selectedIds.isNotEmpty()
    val allFavorite = remember(state.photos, state.selectedIds) {
        !FavoriteRule.targetValue(state.photos.filter { it.id in state.selectedIds }.map { it.isFavorite })
    }

    // Grouping is O(library) with a timezone conversion per photo, so it runs on
    // Dispatchers.Default. The initial value is computed inline so the very first
    // composition (and a @Preview, which never gets to run the producer) still has
    // a populated grid; every later change is computed off the main thread while
    // the previous grouping stays on screen.
    //
    // Only the list actually being displayed is grouped — with the search bar
    // closed, search results are not grouped at all.
    val resources = LocalResources.current
    // The expanded search bar draws its results *over* the main grid, which stays composed
    // underneath. A photo in both would be one morph key with two origins, so while the results
    // are up they are the only keyed copy.
    val searchResultsShown = searchActive && state.searchQuery.isNotEmpty()
    val visiblePhotos = if (searchResultsShown) state.searchResults else state.photos
    // Computed exactly once (no remember keys), for the first frame only — and for a
    // @Preview, which never gets to run the producer below. It has to be a remember:
    // produceState's initialValue is an ordinary eagerly-evaluated argument, so
    // calling groupPhotosByMonth inline there would run the whole grouping on the
    // main thread on every recomposition and throw the result away.
    val initialGrouping = remember { groupPhotosByMonth(visiblePhotos, resources) }
    val groupedPhotos by produceState(
        initialValue = initialGrouping,
        visiblePhotos,
        resources,
    ) {
        value = withContext(Dispatchers.Default) { groupPhotosByMonth(visiblePhotos, resources) }
    }

    // Custom topBar AppScaffold overload: top bar is an expandable SearchBar (with
    // in-bar search results) swapped for a selection TopAppBar, and the body is a
    // pinch-to-zoom photo grid. Refresh is driven by the scaffold, not a nested box.
    AppScaffold(
        isRefreshing = state.isLoading || state.isRefreshing,
        onRefresh = { actions.runSync() },
        topBar = {
            Column {
                if (isSelectionMode) {
                    TopAppBar(
                        title = {
                            Text(
                                pluralStringResource(R.plurals.items_selected, state.selectedIds.size, state.selectedIds.size),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { actions.clearSelection() }) {
                                IconClose()
                            }
                        },
                        actions = {
                            GallerySelectionActions(allFavorite, actions, onAddToAlbum = { backStack.add(Route.AlbumPickerDialog) })
                        }
                    )
                } else {
                    SearchBar(
                        inputField = {
                            SearchBarDefaults.InputField(
                                query = state.searchQuery,
                                onQueryChange = { actions.setSearchQuery(it) },
                                onSearch = { searchActive = false },
                                expanded = searchActive,
                                onExpandedChange = { searchActive = it },
                                placeholder = { Text(stringResource(UiR.string.search)) },
                                leadingIcon = {
                                    IconSearch()
                                },
                                trailingIcon = {
                                    if (searchActive) {
                                        IconButton(onClick = {
                                            if (state.searchQuery.isNotEmpty()) {
                                                actions.setSearchQuery("")
                                            } else {
                                                searchActive = false
                                            }
                                        }) {
                                            IconClose()
                                        }
                                    }
                                },
                            )
                        },
                        expanded = searchActive,
                        onExpandedChange = { searchActive = it },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        // Search bar expanded content
                        if (state.searchQuery.isNotEmpty()) {
                            // Semantic search runs on-device; if the bundled model failed to
                            // load, say so (OCR/filename results, if any, still show below).
                            val aiMessage = when (state.searchAiState) {
                                SearchAiState.UNAVAILABLE ->
                                    stringResource(R.string.semantic_search_unavailable)
                                SearchAiState.READY -> null
                            }
                            if (aiMessage != null) {
                                ListItem(
                                    content = { Text(aiMessage) },
                                    leadingContent = { IconSearch() },
                                )
                            }
                            // Show search results as a photo grid
                            LazyVerticalGrid(
                                adaptiveGridCells(100.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.fillMaxSize().padding(4.dp)
                            ) {
                                items(state.searchResults, key = { it.id }, contentType = { "photo_thumbnail" }) { photo ->
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                            .invisibleClickable {
                                                searchActive = false
                                                backStack.pushPhoto(Route.PhotoPage(photo.id, com.vayunmathur.photos.domain.PhotoSource.Search))
                                            }
                                            .sharedContainer("photo-image-${photo.id}")
                                    ) {
                                        thumbnail(photo, Modifier.fillMaxSize())
                                    }
                                }
                            }
                        } else {
                            DesktopMaxWidthContainer {
                                Column {
                                    // Show on-device indexing progress (text + visual).
                                    if (state.ocrTargetCount > 0) {
                                        val pct = state.ocrCount * 100 / state.ocrTargetCount
                                        ListItem(
                                            content = { Text(stringResource(R.string.of_photos_processed, pct)) },
                                            supportingContent = {
                                                Column {
                                                    Text(pluralStringResource(R.plurals.photos_indexed_for_text_search, state.ocrTargetCount, state.ocrCount, state.ocrTargetCount))
                                                    LinearProgressIndicator(
                                                        progress = { state.ocrCount.toFloat() / state.ocrTargetCount },
                                                        modifier = Modifier.fillMaxWidth(),
                                                    )
                                                }
                                            }
                                        )
                                    }
                                    if (state.clipTargetCount > 0) {
                                        val pct = state.clipCount * 100 / state.clipTargetCount
                                        ListItem(
                                            content = { Text(stringResource(R.string.of_photos_processed, pct)) },
                                            supportingContent = {
                                                Column {
                                                    Text(pluralStringResource(R.plurals.photos_indexed_for_visual_search, state.clipTargetCount, state.clipCount, state.clipTargetCount))
                                                    LinearProgressIndicator(
                                                        progress = { state.clipCount.toFloat() / state.clipTargetCount },
                                                        modifier = Modifier.fillMaxWidth(),
                                                    )
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        bottomBar = { if (!isSelectionMode) NavigationBar(Route.Gallery, backStack) }
    ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .pinchToZoomColumns({ columnCount }, { columnCount = it })
            ) {
                if (state.isLoading) {
                    // First library emission still in flight: content stays
                    // composed under the scaffold's refresh indicator; an
                    // empty box here, never the premature empty state.
                    Box(modifier = Modifier.fillMaxSize())
                } else if (state.photos.isEmpty() && !state.isRefreshing) {
                    EmptyState(
                        title = stringResource(R.string.gallery_empty_title),
                        message = stringResource(R.string.gallery_empty_message),
                    )
                } else LazyVerticalGrid(
                    GridCells.Fixed(gridColumns),
                    Modifier,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    groupedPhotos.forEach { (month, photosInMonth) ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                month,
                                Modifier.padding(top = 16.dp, bottom = 8.dp, start = 16.dp),
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                        items(photosInMonth, { it.id }, contentType = { "photo_thumbnail" }) { photo ->
                            val isSelected = photo.id in state.selectedIds
                            ImageLoader.SelectablePhotoItem(
                                photo = photo,
                                isSelected = isSelected,
                                isSelectionMode = isSelectionMode,
                                onToggleSelection = { actions.toggleSelection(photo.id) },
                                onClick = {
                                    if (isSelectionMode) {
                                        actions.toggleSelection(photo.id)
                                    } else {
                                        backStack.pushPhoto(Route.PhotoPage(photo.id, com.vayunmathur.photos.domain.PhotoSource.Gallery))
                                    }
                                },
                                thumbnail = thumbnail,
                                sharedKey = if (searchResultsShown) null else photo.id,
                            )
                        }
                    }
                }
            }
    }

}
