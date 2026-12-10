package com.vayunmathur.photos
import com.vayunmathur.photos.ui.TrashPage
import com.vayunmathur.photos.ui.PhotoPage
import com.vayunmathur.photos.ui.GalleryPage

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.vayunmathur.library.map.rememberCameraState
import com.vayunmathur.photos.ui.PhotosMapHost
import com.vayunmathur.photos.ui.PhotosMapState
import com.vayunmathur.photos.ui.photosMapInputGate
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.photos.platform.GalleryViewModel
import com.vayunmathur.photos.platform.PhotoMapViewModel
import com.vayunmathur.photos.platform.SecureFolderViewModel
import com.vayunmathur.photos.platform.AlbumMediaStore
import com.vayunmathur.photos.platform.viewerRouteFor
import com.vayunmathur.photos.ui.AlbumDetailPage
import com.vayunmathur.photos.ui.AlbumsPage
import com.vayunmathur.photos.ui.FavoritesPage
import com.vayunmathur.photos.ui.IndexViewUriEffect
import com.vayunmathur.photos.ui.MapPage
import com.vayunmathur.photos.ui.PeoplePage
import com.vayunmathur.photos.ui.PhotosLoadingScreen
import com.vayunmathur.photos.ui.RelockEffect
import com.vayunmathur.photos.ui.SecureFolderEntry
import com.vayunmathur.photos.ui.VaultViewerEntry
import com.vayunmathur.photos.ui.WallpaperPage
import com.vayunmathur.photos.ui.rememberAlbumMoveLauncher

@Composable
fun Navigation(
    galleryViewModel: GalleryViewModel,
    photoMapViewModel: PhotoMapViewModel,
    secureFolderViewModel: SecureFolderViewModel,
    viewUri: Uri? = null,
) {
    // Opened via ACTION_VIEW from another app (e.g. the camera): that one photo is the whole app
    // for this launch, so it is the root of the stack and the gallery is not underneath it. Back
    // then belongs to the system, which finishes this Activity straight back to whoever fired the
    // intent - the same task they started us in - and runs the cross-activity predictive back
    // animation itself. An in-app back handler would swallow that gesture, animate nothing, and
    // land the user on a home screen they never asked for.
    //
    // The MediaStore _id in a content URI equals Photo.id, so the page can be named up front and
    // render the incoming URI directly while the background index writes the row and the full sync
    // populates the rest of the library for swiping. PhotoPage reconciles to the DB-backed pager.
    val viewerRoute = remember(viewUri) { viewerRouteFor(viewUri) }
    val hasLoaded by galleryViewModel.hasLoaded.collectAsStateWithLifecycle()

    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded || viewerRoute != null,
        target = { viewerRoute ?: Route.Gallery },
    )
    val vaultPhotoDao by secureFolderViewModel.vaultPhotoDao.collectAsStateWithLifecycle()
    val vaultPassword by secureFolderViewModel.vaultPassword.collectAsStateWithLifecycle()
    val relockOnExit by secureFolderViewModel.relockOnExit.collectAsStateWithLifecycle()

    RelockEffect(backStack, relockOnExit, vaultPhotoDao, secureFolderViewModel)
    IndexViewUriEffect(viewUri, galleryViewModel)

    // The persistent basemap host (see PhotosMapHost): composed behind the
    // NavDisplay from the first Map visit on, never disposed by tab
    // switches, so returning to Map shows its last presented frame at once.
    val mapCamera = rememberCameraState()
    val mapState = remember(mapCamera) { PhotosMapState(mapCamera) }
    val topRoute = backStack.backStack.lastOrNull()
    LaunchedEffect(topRoute) {
        if (topRoute is Route.Map) mapState.everOpened = true
    }

    // PhotoPage pops itself when its last remaining photo is deleted. With the viewer as the root
    // there is nothing under it to pop to, and leaving the viewer here means leaving the app: hand
    // back to whoever sent us rather than hand NavDisplay an empty stack, which it rejects.
    val activity = LocalActivity.current
    if (backStack.backStack.isEmpty()) {
        LaunchedEffect(Unit) { activity?.finish() }
        return
    }

    Box(Modifier.fillMaxSize()) {
        if (mapState.everOpened) {
            // Input routing follows the top route: the host receives
            // gestures only while Map is on top; while covered, the gate
            // swallows anything the covering route leaves unconsumed so
            // the hidden map never pans under another tab.
            PhotosMapHost(
                mapState,
                galleryViewModel,
                photoMapViewModel,
                Modifier.fillMaxSize().photosMapInputGate(active = topRoute is Route.Map),
            )
        }
        MainNavigation(backStack, containerColor = Color.Transparent) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            PhotosLoadingScreen(backStack)
        }

        // List role for the gallery so medium widths pair it with the viewer; Sibling motion
        // kept so switching bottom-nav tabs still crossfades instead of sliding.
        entry<Route.Gallery>(metadata = ListPage() + SiblingPage()) {
            GalleryPage(backStack, galleryViewModel, secureFolderViewModel)
        }

        entry<Route.Map>(metadata = SiblingPage()) {
            MapPage(backStack, galleryViewModel, photoMapViewModel, mapState)
        }

        entry<Route.People>(metadata = SiblingPage()) {
            PeoplePage(backStack, galleryViewModel)
        }

        entry<Route.Albums>(metadata = SiblingPage()) {
            AlbumsPage(backStack, galleryViewModel, secureFolderViewModel)
        }

        entry<Route.AlbumDetail>(metadata = ListDetailPage()) {
            AlbumDetailPage(backStack, galleryViewModel, it.albumName)
        }

        entry<Route.PhotoPage>(metadata = ListDetailPage() + MorphPage()) {
            PhotoPage(galleryViewModel, photoMapViewModel, it.id, it.sourceKey, it.pendingUri, backStack)
        }

        entry<Route.Wallpaper>(metadata = ListDetailPage()) {
            WallpaperPage(backStack, it.uri)
        }

        // Built-in collections, opened from the Albums grid's default tiles
        // (Favorites, Trash, Secure Folder). Detail pages: they push over Albums
        // and show a back arrow instead of the bottom bar.
        entry<Route.Favorites> {
            FavoritesPage(backStack, galleryViewModel, secureFolderViewModel)
        }

        entry<Route.Trash> {
            TrashPage(backStack, galleryViewModel)
        }

        entry<Route.SecureFolder> {
            SecureFolderEntry(backStack, secureFolderViewModel, vaultPhotoDao != null, vaultPassword)
        }

        entry<Route.VaultViewer>(metadata = ListDetailPage()) {
            VaultViewerEntry(backStack, it.vaultId, vaultPassword, secureFolderViewModel)
        }

        entry<Route.RenameAlbumDialog>(metadata = DialogPage()) {
            val albums by galleryViewModel.albums.collectAsStateWithLifecycle()
            val launchMove = rememberAlbumMoveLauncher(galleryViewModel)
            com.vayunmathur.photos.ui.dialogs.AlbumNameDialog(
                titleRes = R.string.album_rename,
                initialValue = it.albumName,
                onDismiss = { backStack.pop() },
                onConfirm = { newName ->
                    val sanitized = AlbumMediaStore.sanitizeAlbumName(newName)
                    val photos = albums.firstOrNull { album -> album.name == it.albumName }?.photos.orEmpty()
                    if (sanitized.isNotBlank() && sanitized != it.albumName && photos.isNotEmpty()) {
                        launchMove(photos, sanitized) { backStack.pop() }
                    } else {
                        backStack.pop()
                    }
                },
            )
        }

        entry<Route.DeleteAlbumDialog>(metadata = DialogPage()) {
            val albums by galleryViewModel.albums.collectAsStateWithLifecycle()
            val launchMove = rememberAlbumMoveLauncher(galleryViewModel)
            com.vayunmathur.photos.ui.dialogs.DeleteAlbumDialog(
                albumName = it.albumName,
                onDismiss = { backStack.pop() },
                onConfirm = {
                    val photos = albums.firstOrNull { album -> album.name == it.albumName }?.photos.orEmpty()
                    if (photos.isNotEmpty()) {
                        launchMove(photos, null) { success ->
                            backStack.pop()
                            if (success) backStack.pop()
                        }
                    } else {
                        backStack.pop()
                    }
                },
            )
        }

        entry<Route.AlbumPickerDialog>(metadata = DialogPage()) {
            val albums by galleryViewModel.albums.collectAsStateWithLifecycle()
            val galleryPhotos by galleryViewModel.galleryPhotos.collectAsStateWithLifecycle()
            val selectedIds by galleryViewModel.selectedIds.collectAsStateWithLifecycle()
            val launchMove = rememberAlbumMoveLauncher(galleryViewModel)
            com.vayunmathur.photos.ui.dialogs.AlbumPickerDialog(
                existingAlbums = albums.map { album -> album.name },
                onDismiss = { backStack.pop() },
                onConfirm = { name ->
                    val sanitized = AlbumMediaStore.sanitizeAlbumName(name)
                    val selected = galleryPhotos.filter { photo -> photo.id in selectedIds }
                    if (sanitized.isNotBlank() && selected.isNotEmpty()) {
                        launchMove(selected, sanitized) { success ->
                            if (success) galleryViewModel.clearSelection()
                            backStack.pop()
                        }
                    } else {
                        backStack.pop()
                    }
                },
            )
        }

        entry<Route.DeletePersonDialog>(metadata = DialogPage()) {
            com.vayunmathur.photos.ui.dialogs.DeletePersonDialog(
                personName = it.personName,
                onDismiss = { backStack.pop() },
                onConfirm = {
                    galleryViewModel.deletePerson(it.personId)
                    backStack.pop()
                },
            )
        }

        entry<Route.SecureFolderRelockDialog>(metadata = DialogPage()) {
            val relock by secureFolderViewModel.relockOnExit.collectAsStateWithLifecycle()
            com.vayunmathur.photos.ui.dialogs.SecureFolderRelockDialog(
                relockOnExit = relock,
                onCheckedChange = { checked -> secureFolderViewModel.setRelockOnExit(checked) },
                onDismiss = { backStack.pop() },
            )
        }
        }
    }
}

