package com.vayunmathur.watch.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.watch.R
import com.vayunmathur.library.wearlink.watchfaces.PushFaces
import com.vayunmathur.watch.service.WatchFacesBridge

/** Phone face list destination: the watch-published catalogue plus select requests. */
@Composable
fun FacesScreen() {
    val state by WatchFacesBridge.state.collectAsState()
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val confirmText = stringResource(R.string.face_confirm_on_watch)
    val pushText = stringResource(R.string.face_push_sent)
    FacesContent(
        state = state,
        previewBitmap = { className ->
            com.vayunmathur.watch.platform.FacePreviews
                .loadPreviewBitmap(context, className)
        },
        onSelectFace = { component ->
            WatchFacesBridge.selectFace(component)
            messenger.show(confirmText)
        },
        onOpenPicker = {
            WatchFacesBridge.openPicker()
            messenger.show(confirmText)
        },
        pushFaces = PushFaces.faces,
        onPushFace = { face ->
            WatchFacesBridge.pushFace(face.slug)
            messenger.show(pushText)
        },
    )
}
