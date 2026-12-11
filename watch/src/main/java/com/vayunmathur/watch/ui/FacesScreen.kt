package com.vayunmathur.watch.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.wearlink.watchfaces.PushFaces
import com.vayunmathur.watch.R
import com.vayunmathur.watch.platform.FacePreviews
import com.vayunmathur.watch.service.WatchFacesBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Phone face list destination: the watch-published catalogue plus select requests. */
@Composable
fun FacesScreen(onNavigateBack: (() -> Unit)? = null) {
    val state by WatchFacesBridge.state.collectAsState()
    val isConnected by WatchFacesBridge.isConnected.collectAsState()
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val confirmText = stringResource(R.string.face_confirm_on_watch)
    val pushText = stringResource(R.string.face_push_sent)
    val disconnectedText = stringResource(R.string.faces_watch_disconnected)
    FacesContent(
        state = state,
        previewBitmap = { className -> FacePreviews.peekCachedImageBitmap(className) },
        loadPreviewBitmap = { className ->
            withContext(Dispatchers.Default) {
                FacePreviews.loadPreviewImageBitmap(context, className)
            }
        },
        onSelectFace = { component ->
            val sent = WatchFacesBridge.selectFace(component)
            messenger.show(if (sent) confirmText else disconnectedText)
        },
        onOpenPicker = {
            val sent = WatchFacesBridge.openPicker()
            messenger.show(if (sent) confirmText else disconnectedText)
        },
        pushFaces = PushFaces.faces,
        onPushFace = { face ->
            val sent = WatchFacesBridge.pushFace(face.slug)
            messenger.show(if (sent) pushText else disconnectedText)
        },
        isConnected = isConnected,
        onNavigateBack = onNavigateBack,
    )
}
