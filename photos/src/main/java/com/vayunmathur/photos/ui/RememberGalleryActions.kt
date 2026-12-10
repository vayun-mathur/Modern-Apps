package com.vayunmathur.photos.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.platform.GalleryActions
import com.vayunmathur.photos.platform.GalleryViewModel
import com.vayunmathur.photos.platform.SecureFolderViewModel

/**
 * The [GalleryActions] behind a selectable photo grid: the ViewModel's own
 * callbacks plus the MediaStore operations that need activity-result
 * launchers (trash, Secure Folder, add to album, favorite). Shared by the
 * gallery and the Favorites album so both grids select and act alike.
 *
 * [photos] and [selectedIds] are the grid's own items and selection; every
 * action applies to the selected items among [photos] only.
 */
@Composable
fun rememberGalleryActions(
    galleryViewModel: GalleryViewModel,
    secureFolderViewModel: SecureFolderViewModel,
    photos: List<Photo>,
    selectedIds: Set<Long>,
): GalleryActions {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val manageMediaDeniedMessage = stringResource(R.string.manage_media_required)
    // MANAGE_MEDIA is deferred from app start: the first trash/delete/move
    // asks for it here, and a refusal just explains and drops the action.
    val ensureManageMedia = rememberManageMediaAction {
        messenger.show(manageMediaDeniedMessage)
    }

    val mediaResultLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            // A pending album move consumes the grant and does its own refresh; the
            // trash/delete/secure-folder paths that share this launcher fall through
            // to the plain clear-and-resync.
            if (!galleryViewModel.consumePendingMove()) {
                galleryViewModel.clearSelection()
                galleryViewModel.runSync()
            }
        } else {
            // Denied/cancelled: any pending album move dies with its request, so a
            // later grant on this shared launcher cannot execute it (see
            // GalleryViewModel.abandonPendingMove).
            galleryViewModel.abandonPendingMove()
        }
    }

    // A favorite request that went through clears the selection, like trash.
    val toggleFavorite = rememberFavoriteToggle(
        galleryViewModel.favoriteToggler,
        onApplied = { galleryViewModel.clearSelection() },
    )

    // Read through State holders so the lambdas below see current values without
    // being reallocated each recomposition — which is what lets the `actions`
    // object be remembered rather than rebuilt (and every grid item lambda
    // invalidated) on every frame.
    val currentPhotos by rememberUpdatedState(photos)
    val currentSelectedIds by rememberUpdatedState(selectedIds)

    return remember(galleryViewModel, secureFolderViewModel, context, toggleFavorite, ensureManageMedia) {
        // The ViewModel is the actions implementation; the two MediaStore operations are
        // the exception, because they need the launchers created above.
        object : GalleryActions by galleryViewModel {
            override fun moveSelectionToSecureFolder() = ensureManageMedia gate@{
                val activity = context as? FragmentActivity ?: return@gate
                val selectedPhotos = currentPhotos.filter { it.id in currentSelectedIds }
                if (selectedPhotos.isEmpty()) return@gate

                secureFolderViewModel.unlock(
                    activity,
                    onSuccess = { _, _ ->
                        secureFolderViewModel.moveToSecure(
                            photos = selectedPhotos,
                            sourceRepository = com.vayunmathur.photos.data.PhotosRepository.get(context.applicationContext),
                        ) { urisToDelete ->
                            // Delete the originals now the copies are in the
                            // vault. The ensureManageMedia wrapper above has
                            // already secured MANAGE_MEDIA, so this applies
                            // without a per-item popup.
                            try {
                                val pendingIntent = MediaStore.createDeleteRequest(
                                    context.contentResolver,
                                    urisToDelete
                                )
                                mediaResultLauncher.launch(
                                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                )
                            } catch (e: SecurityException) {
                                Log.error("GalleryPage", "MediaStore delete request failed", e)
                                // Fallback: clear selection and refresh anyway
                                galleryViewModel.clearSelection()
                                galleryViewModel.runSync()
                            } catch (e: IllegalArgumentException) {
                                Log.error("GalleryPage", "MediaStore delete request failed", e)
                                galleryViewModel.clearSelection()
                                galleryViewModel.runSync()
                            } catch (e: ActivityNotFoundException) {
                                Log.error("GalleryPage", "MediaStore delete request failed", e)
                                // Fallback: clear selection and refresh anyway
                                galleryViewModel.clearSelection()
                                galleryViewModel.runSync()
                            }
                        }
                    },
                    onFailure = {},
                )
            }

            override fun trashSelection() = ensureManageMedia gate@{
                val uris = currentPhotos.filter { it.id in currentSelectedIds }.map { it.uri.toUri() }
                if (uris.isEmpty()) return@gate
                try {
                    val pendingIntent = MediaStore.createTrashRequest(context.contentResolver, uris, true)
                    mediaResultLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                } catch (e: IllegalArgumentException) {
                    Log.error("GalleryPage", "MediaStore trash request failed", e)
                } catch (e: SecurityException) {
                    Log.error("GalleryPage", "MediaStore trash request failed", e)
                }
            }

            override fun toggleFavoriteSelection() {
                toggleFavorite(currentPhotos.filter { it.id in currentSelectedIds })
            }

            override fun addSelectionToAlbum(name: String) = ensureManageMedia gate@{
                val album = com.vayunmathur.photos.platform.AlbumMediaStore.sanitizeAlbumName(name)
                if (album.isBlank()) return@gate
                val selected = currentPhotos.filter { it.id in currentSelectedIds }
                if (selected.isEmpty()) return@gate
                galleryViewModel.requestAlbumMove(selected, album)
                try {
                    val pendingIntent = MediaStore.createWriteRequest(
                        context.contentResolver,
                        com.vayunmathur.photos.platform.AlbumMediaStore.urisOf(selected),
                    )
                    mediaResultLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                } catch (e: IllegalArgumentException) {
                    galleryViewModel.abandonPendingMove()
                    Log.error("GalleryPage", "MediaStore write request failed", e)
                } catch (e: SecurityException) {
                    galleryViewModel.abandonPendingMove()
                    Log.error("GalleryPage", "MediaStore write request failed", e)
                }
            }
        }
    }
}
