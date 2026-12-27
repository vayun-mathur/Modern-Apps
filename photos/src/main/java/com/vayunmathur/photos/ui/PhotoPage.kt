package com.vayunmathur.photos.ui

import android.app.Activity
import android.content.Intent
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.ZoomState
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.domain.EditorLaunchMode
import com.vayunmathur.photos.domain.PhotoSource
import com.vayunmathur.photos.R
import com.vayunmathur.photos.Route
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.platform.pushPhoto
import com.vayunmathur.photos.platform.GalleryViewModel
import com.vayunmathur.photos.platform.LiveWallpaperLauncher
import com.vayunmathur.photos.platform.PhotoMapViewModel
import kotlinx.coroutines.launch

@Composable
fun PhotoPage(galleryViewModel: GalleryViewModel, photoMapViewModel: PhotoMapViewModel, id: Long, sourceKey: PhotoSource?, pendingUri: String? = null, backStack: NavBackStack<Route>? = null) {
    val photosAll by galleryViewModel.photos.collectAsState()
    val searchResults by galleryViewModel.searchResults.collectAsState()
    val favorites by galleryViewModel.favorites.collectAsState()
    val albums by galleryViewModel.albums.collectAsState()
    val people by galleryViewModel.people.collectAsState()
    val mapClusters by photoMapViewModel.generatedClusters.collectAsState()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    // Photos deleted from within this viewer, hidden immediately so the pager
    // advances to the next photo without waiting for the MediaStore resync.
    val locallyDeleted: SnapshotStateList<Long> = rememberSaveable(
        saver = listSaver(
            save = { it.toList() },
            restore = { it.toMutableStateList() },
        ),
    ) { mutableStateListOf() }
    // Re-derive the paging list from the view-model by [sourceKey] instead of
    // carrying a serialized copy in the route. Each origin flow is already in
    // the order its grid showed (DAO/search/people/albums are date-descending;
    // map clusters are sorted date-descending when generated), so swiping
    // order is preserved. If the origin has evaporated (e.g. after process
    // death the ephemeral search/map state is gone) or no longer contains
    // [id], fall back to the full gallery list so the opened photo still
    // shows instead of blanking the viewer.
    val photosSorted = remember(photosAll, searchResults, favorites, albums, people, mapClusters, sourceKey, id, locallyDeleted.toList()) {
        val derived = when (sourceKey) {
            null, PhotoSource.Gallery -> photosAll.filter { !it.isTrashed }
            PhotoSource.Search -> searchResults
            PhotoSource.Favorites -> favorites
            is PhotoSource.Album -> albums.firstOrNull { it.name == sourceKey.albumName }?.photos.orEmpty()
            is PhotoSource.Person -> people.firstOrNull { it.id == sourceKey.clusterId }?.photos.orEmpty()
            is PhotoSource.MapCluster -> mapClusters.firstOrNull { it.coverPhoto.id == sourceKey.coverPhotoId }?.allPhotos.orEmpty()
        }
        val source = if (derived.any { it.id == id }) derived else photosAll.filter { !it.isTrashed }
        source.filter { it.id !in locallyDeleted }
    }
    // Favorite state from the live rows: a re-derived list (an album, person or
    // search result) does not see a heart tapped after it was taken.
    val favoriteIds = remember(photosAll) { photosAll.filter { it.isFavorite }.mapTo(HashSet()) { it.id } }
    val toggleFavorite = rememberFavoriteToggle(galleryViewModel.favoriteToggler)
    val matchedCounts by galleryViewModel.faceCountByPhoto.collectAsState()
    val faceBoxes by galleryViewModel.faceBoxesByPhoto.collectAsState()

    // In-viewer delete: move the current photo to the system trash via the same
    // MediaStore IntentSender flow the grid uses. MANAGE_MEDIA is requested
    // contextually here (it is no longer an app-start requirement), so the
    // trash applies without a per-item confirmation popup once granted; a
    // refusal explains and leaves the photo in place. On success we hide it
    // locally (the pager falls through to the next photo) and trash it in the DB.
    //
    // Declared before the delete launcher: its result callback resets the chrome
    // so the photo the pager falls through to keeps its info card.
    var isMetadataVisible by rememberSaveable { mutableStateOf(true) }
    var pendingDelete by remember { mutableStateOf<Photo?>(null) }
    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            pendingDelete?.let { p ->
                locallyDeleted.add(p.id)
                galleryViewModel.trashPhotoLocally(p)
            }
            galleryViewModel.runSync()
            // The pager falls through to the next photo: keep its chrome up so
            // the info card is there regardless of taps on the trashed one.
            isMetadataVisible = true
        }
        pendingDelete = null
    }
    val messenger = rememberMessenger()
    val manageMediaDeniedMessage = stringResource(R.string.manage_media_required)
    val ensureManageMedia = rememberManageMediaAction {
        messenger.show(manageMediaDeniedMessage)
    }
    val onDeletePhoto: (Photo) -> Unit = { p ->
        ensureManageMedia {
            pendingDelete = p
            try {
                val pendingIntent = MediaStore.createTrashRequest(
                    context.contentResolver, listOf(p.uri.toUri()), true
                )
                deleteLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
            } catch (e: IllegalArgumentException) {
                Log.error("PhotoPage", "MediaStore trash request rejected URI for photo ${p.id}", e)
                pendingDelete = null
            } catch (e: SecurityException) {
                Log.error("PhotoPage", "MediaStore trash request denied for photo ${p.id}", e)
                pendingDelete = null
            }
        }
    }

    // Resolve the page to open by id, falling back to the incoming view-intent
    // URI. A freshly received photo may not be indexed into the DB yet, so it
    // won't be in the list until the background sync writes its row.
    val initialIndex =
        remember(photosSorted, id, pendingUri) {
            var index = photosSorted.indexOfFirst { it.id == id }
            if (index == -1 && pendingUri != null) {
                index = photosSorted.indexOfFirst { it.uri == pendingUri }
            }
            index
        }

    // Once the pager is showing, stay in it even if the originally-opened photo
    // leaves the list (e.g. the user just deleted it) — otherwise deleting the
    // current photo would blank the screen instead of advancing to the next.
    var hasEntered by remember { mutableStateOf(false) }
    if (initialIndex != -1) hasEntered = true

    // Not in the library yet: show the incoming image directly so the viewer
    // opens instantly. Once indexing adds the row, this recomposes into the
    // swipeable pager below (initialIndex becomes valid).
    if (!hasEntered) {
        if (pendingUri != null) {
            PendingPhotoView(uri = pendingUri, context = context)
        }
        return
    }

    // Deleting the last remaining photo empties the list — leave the viewer.
    LaunchedEffect(photosSorted.isEmpty()) {
        if (photosSorted.isEmpty()) backStack?.pop()
    }

    var refreshKey by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshKey++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Persist zoom states in a map that survives as long as this screen is active
    val zoomStates = remember { mutableStateMapOf<Long, ZoomState>() }

    if (photosSorted.isNotEmpty()) {
        val pagerState =
            rememberPagerState(initialPage = initialIndex.coerceAtLeast(0), pageCount = { photosSorted.size })

        AppScaffold(topBar = {}, containerColor = Color.Black) { paddingValues ->
            // Expanded windows keep the same pager but beside a filmstrip of the
            // surrounding photos; compact keeps the full-bleed pager.
            val pagerContent: @Composable (Modifier) -> Unit = { pagerModifier ->
                HorizontalPager(
                    state = pagerState,
                    modifier = pagerModifier.padding(paddingValues),
                    beyondViewportPageCount = 1,
                    userScrollEnabled = true,
                    // Without a key, a list change re-associates pages by index, so
                    // the two neighbours kept composed either side end up holding
                    // the wrong photo.
                    key = { photosSorted[it].id },
                ) { pageIndex ->
                    val photo = photosSorted[pageIndex]
                    // derivedStateOf rather than a direct map read: reading zoomStates
                    // here would recompose this pager item — and all of
                    // PhotoDetailView — on every frame of a pinch. The state object is
                    // passed down and read only inside draw/layer lambdas.
                    val zoomState = remember(photo.id) {
                        derivedStateOf { zoomStates[photo.id] ?: ZoomState() }
                    }

                    PhotoDetailView(
                        photo = photo,
                        context = context,
                        photoMapViewModel = photoMapViewModel,
                        pagerState = pagerState,
                        pageIndex = pageIndex,
                        isSettled = pagerState.settledPage == pageIndex,
                        isMetadataVisible = isMetadataVisible,
                        currentZoom = zoomState,
                        peopleCount = matchedCounts[photo.id] ?: 0,
                        faceBoxes = faceBoxes[photo.id],
                        onOpenPerson = { clusterId ->
                            // Resolved on demand rather than by collecting the whole
                            // `people` list here, which this screen needed for
                            // nothing else.
                            coroutineScope.launch {
                                val clusterPhotos = galleryViewModel.photosForCluster(clusterId)
                                clusterPhotos.firstOrNull()?.let { first ->
                                    backStack?.pushPhoto(Route.PhotoPage(first.id, PhotoSource.Person(clusterId)))
                                }
                            }
                        },
                        onZoomUpdate = { newState -> zoomStates[photo.id] = newState },
                        onToggleMetadata = { isMetadataVisible = !isMetadataVisible },
                        refreshKey = refreshKey,
                        onEditPhoto = {
                            val activityClass =
                                if (photo.videoData != null) VideoEditActivity::class.java
                                else EditActivity::class.java
                            val intent =
                                Intent(context, activityClass).apply {
                                    putExtra("photo_id", photo.id)
                                    putExtra(EditorLaunchMode.EXTRA_KEY, EditorLaunchMode.Advanced.wireValue)
                                }
                            ExternalIntents.launch(context, intent)
                        },
                        onEditSimple = {
                            val activityClass =
                                if (photo.videoData != null) VideoEditActivity::class.java
                                else EditActivity::class.java
                            val intent =
                                Intent(context, activityClass).apply {
                                    putExtra("photo_id", photo.id)
                                    putExtra(EditorLaunchMode.EXTRA_KEY, EditorLaunchMode.Simple.wireValue)
                                }
                            ExternalIntents.launch(context, intent)
                        },
                        onSetWallpaper = { p ->
                            if (p.videoData != null || p.isGif) {
                                coroutineScope.launch {
                                    LiveWallpaperLauncher.apply(context, p.uri, p.videoData != null)
                                }
                            } else {
                                backStack?.add(Route.Wallpaper(p.id, p.uri))
                            }
                        },
                        onDelete = onDeletePhoto,
                        isFavorite = photo.id in favoriteIds,
                        onToggleFavorite = { p -> toggleFavorite(listOf(p.copy(isFavorite = p.id in favoriteIds))) },
                        // The route's own photo, not whichever page the pager has settled on:
                        // after a swipe those differ, and back would then morph into a grid tile
                        // the user never tapped.
                        sharedKey = photo.id.takeIf { it == id }
                    )
                }
            }
            if (isExpandedWidth()) {
                PhotoViewerWideLayout(
                    viewer = pagerContent,
                    filmstrip = { FilmstripPane(photosSorted, pagerState) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                pagerContent(Modifier.fillMaxSize())
            }
        }
    }
}
