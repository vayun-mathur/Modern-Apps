package com.vayunmathur.photos.ui

import android.app.Activity
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.util.UnstableApi
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.photos.domain.EditorLaunchMode
import com.vayunmathur.photos.platform.VideoEditViewModel
import com.vayunmathur.photos.ui.dialogs.SaveDialog

/** Navigation host for the video editor activity. */
@OptIn(UnstableApi::class)
@Composable
fun VideoEditNavigation(
    videoEditViewModel: VideoEditViewModel,
    photoId: Long,
    photoUri: String?,
    initialMode: EditorLaunchMode = EditorLaunchMode.Advanced,
) {
    val startRoute: VideoEditRoute = if (initialMode == EditorLaunchMode.Simple) {
        VideoEditRoute.SimpleEditVideo(photoId, photoUri)
    } else {
        VideoEditRoute.EditVideo(photoId, photoUri)
    }
    val backStack = rememberNavBackStack<VideoEditRoute>(startRoute)
    MainNavigation(backStack) {
        entry<VideoEditRoute.SimpleEditVideo>(metadata = FullscreenPage()) {
            SimpleEditVideoPage(videoEditViewModel, it.id, it.uri, backStack)
        }
        entry<VideoEditRoute.EditVideo>(metadata = FullscreenPage()) {
            VideoEditPage(videoEditViewModel, it.id, it.uri, backStack)
        }
        entry<VideoEditRoute.SaveDialog>(metadata = DialogPage()) {
            val context = LocalContext.current
            val activity = context as? Activity
            val photo by videoEditViewModel.photo.collectAsState()
            val currentPhoto = photo
            SaveDialog(
                onDismiss = { backStack.pop() },
                onSaveCopy = {
                    backStack.pop()
                    if (currentPhoto != null) {
                        videoEditViewModel.export(context, currentPhoto, asCopy = true) { activity?.finish() }
                    }
                },
                onOverwrite = {
                    backStack.pop()
                    if (currentPhoto != null) {
                        videoEditViewModel.export(context, currentPhoto, asCopy = false) { activity?.finish() }
                    }
                },
            )
        }
    }
}
