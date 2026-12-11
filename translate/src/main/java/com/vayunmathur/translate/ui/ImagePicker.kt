package com.vayunmathur.translate.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.translate.R

private const val IMAGE_PICKER_TAG = "ImagePicker"

/**
 * System gallery picker: the Android 13 photo picker where available, the classic
 * document picker elsewhere (no media permission needed either way — the user grants
 * access to exactly the image they pick). Returns a launch callback; [onPicked] fires
 * with the content uri of the chosen image.
 */
@Composable
internal fun rememberImagePickerLauncher(onPicked: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val unavailableMessage = stringResource(R.string.no_image_picker)
    val photoPicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            if (uri != null) onPicked(uri.toString())
        }
    val legacyPicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent(),
        ) { uri ->
            if (uri != null) onPicked(uri.toString())
        }
    return {
        try {
            if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
                photoPicker.launch(
                    PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.ImageOnly,
                    ),
                )
            } else {
                legacyPicker.launch("image/*")
            }
        } catch (e: ActivityNotFoundException) {
            Log.status(IMAGE_PICKER_TAG, "No activity available to pick an image", e)
            AppMessages.show(unavailableMessage)
        } catch (e: SecurityException) {
            Log.status(IMAGE_PICKER_TAG, "Image picker launch denied", e)
            AppMessages.show(unavailableMessage)
        }
    }
}
