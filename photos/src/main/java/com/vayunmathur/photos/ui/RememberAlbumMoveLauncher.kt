package com.vayunmathur.photos.ui

import android.app.Activity
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.platform.AlbumMediaStore
import com.vayunmathur.photos.platform.GalleryViewModel

/**
 * Album-move launcher for the dialog routes: asks for MANAGE_MEDIA at the
 * action, then launches the MediaStore write request for the pending move
 * recorded on the ViewModel. [onDone] reports whether the move was granted;
 * the caller pops its dialog route there, once this entry's launcher has
 * delivered the result.
 */
@Composable
fun rememberAlbumMoveLauncher(
    galleryViewModel: GalleryViewModel,
): (List<Photo>, String?, (Boolean) -> Unit) -> Unit {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val deniedMessage = stringResource(R.string.manage_media_required)
    var pendingDone by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val ensureManageMedia = rememberManageMediaAction {
        pendingDone?.invoke(false)
        pendingDone = null
        messenger.show(deniedMessage)
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val done = pendingDone
        pendingDone = null
        if (result.resultCode == Activity.RESULT_OK) {
            galleryViewModel.consumePendingMove()
            done?.invoke(true)
        } else {
            galleryViewModel.abandonPendingMove()
            done?.invoke(false)
        }
    }
    return remember(galleryViewModel, context) {
        { photos, target, onDone ->
            pendingDone = onDone
            ensureManageMedia {
                if (photos.isEmpty()) {
                    pendingDone = null
                    onDone(false)
                    return@ensureManageMedia
                }
                galleryViewModel.requestAlbumMove(photos, target)
                try {
                    val pendingIntent = MediaStore.createWriteRequest(
                        context.contentResolver,
                        AlbumMediaStore.urisOf(photos),
                    )
                    launcher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                } catch (e: IllegalArgumentException) {
                    Log.error("AlbumMoveLauncher", "MediaStore write request rejected URI", e)
                    galleryViewModel.abandonPendingMove()
                    pendingDone = null
                    onDone(false)
                } catch (e: SecurityException) {
                    Log.error("AlbumMoveLauncher", "MediaStore write request denied", e)
                    galleryViewModel.abandonPendingMove()
                    pendingDone = null
                    onDone(false)
                }
            }
        }
    }
}
