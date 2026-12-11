package com.vayunmathur.photos.ui

import android.app.Activity
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.R
import com.vayunmathur.photos.Route
import com.vayunmathur.photos.platform.GalleryViewModel
import com.vayunmathur.photos.platform.enqueueSyncWork
import com.vayunmathur.photos.platform.runSyncOnce

/** Binds [GalleryViewModel] to the stateless [TrashScreen]. */
@Composable
fun TrashPage(backStack: NavBackStack<Route>, galleryViewModel: GalleryViewModel) {
    val allPhotos by galleryViewModel.photos.collectAsState()
    val trashedPhotos by remember { derivedStateOf { allPhotos.filter { it.isTrashed } } }
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        runSyncOnce(context)
        enqueueSyncWork(context)
    }

    val selectedIds: SnapshotStateList<Long> = rememberSaveable(
        saver = listSaver(
            save = { it.toList() },
            restore = { it.toMutableStateList() },
        ),
    ) { mutableStateListOf() }

    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            selectedIds.clear()
            runSyncOnce(context)
        }
    }

    val messenger = rememberMessenger()
    val manageMediaDeniedMessage = stringResource(R.string.manage_media_required)
    // Restore and permanent delete edit shared media: MANAGE_MEDIA is asked
    // for at the tap, not at app start; a refusal explains and changes nothing.
    val ensureManageMedia = rememberManageMediaAction {
        messenger.show(manageMediaDeniedMessage)
    }

    fun launchTrashRequest(photos: List<com.vayunmathur.photos.data.Photo>, trash: Boolean) {
        ensureManageMedia gate@{
            val uris = photos.map { it.uri.toUri() }
            if (uris.isEmpty()) return@gate
            try {
                val pendingIntent = if (trash) {
                    MediaStore.createTrashRequest(context.contentResolver, uris, false)
                } else {
                    MediaStore.createDeleteRequest(context.contentResolver, uris)
                }
                trashLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
            } catch (e: IllegalArgumentException) {
                Log.error("TrashPage", "MediaStore trash/delete request rejected URI", e)
            } catch (e: SecurityException) {
                Log.error("TrashPage", "MediaStore denied trash/delete access", e)
            }
        }
    }

    TrashScreen(
        backStack = backStack,
        photos = trashedPhotos,
        selectedIds = selectedIds.toList(),
        onToggleSelection = { id ->
            if (id in selectedIds) selectedIds.remove(id) else selectedIds.add(id)
        },
        onClearSelection = { selectedIds.clear() },
        onRestore = {
            launchTrashRequest(trashedPhotos.filter { it.id in selectedIds }, trash = true)
        },
        onDeleteSelected = {
            launchTrashRequest(trashedPhotos.filter { it.id in selectedIds }, trash = false)
        },
        onDeleteAll = {
            launchTrashRequest(trashedPhotos, trash = false)
        },
    )
}
