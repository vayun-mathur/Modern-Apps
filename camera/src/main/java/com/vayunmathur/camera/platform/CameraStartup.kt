package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.hardware.camera2.CameraManager
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.vayunmathur.camera.data.clearStaleLastCaptureUri
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.HighSpeedPlanner
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Minimum fps that counts as true high-frame-rate. */
private const val HFR_MIN_FPS = 60

/**
 * Probe whether the BACK lens supports true high-speed video. Runs once at startup.
 * Does not affect other modes' quality.
 */
internal suspend fun CameraViewModel.probeSloMoSupport(): Boolean {
    // Camera2 probe: the BACK lens offers a constrained high-speed
    // operating point (planner selection over the characteristics
    // snapshot). Runs off the startup path; the first preview frame
    // never waits on it.
    return withContext(Dispatchers.Default) {
        try {
            ensureLensesEnumerated()
            val manager =
                app.getSystemService(CameraManager::class.java)
                    ?: return@withContext false
            val lensId =
                CharacteristicsFacade.resolveCamera2Id(manager, LensFacing.BACK)
                    ?: return@withContext false
            val facade =
                CharacteristicsFacade.tryFromCameraManager(manager, lensId)
                    ?: return@withContext false
            val selection = HighSpeedPlanner.select(facade.snapshot)
            selection != null && selection.captureFps >= HFR_MIN_FPS
        } catch (e: IllegalStateException) {
            Log.status("SloMo", "Slo-Mo probe failed", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status("SloMo", "Slo-Mo probe failed", e)
            false
        }
    }
}

/**
 * Loads the gallery thumbnail for [uri], serving the 96x96 disk cache when the underlying
 * document still exists and clearing a stale persisted URI + cache when it vanished (#1054).
 */
internal suspend fun CameraViewModel.loadThumbnail(
    uri: Uri?,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): Bitmap? {
    if (uri == null) return null
    val result =
        withContext(ioDispatcher) {
            GalleryThumbnailStore.load(app.contentResolver, app.cacheDir, uri)
        }
    return when (result) {
        is GalleryThumbnailResult.Loaded -> result.bitmap
        GalleryThumbnailResult.Unreadable -> null
        GalleryThumbnailResult.Stale -> {
            clearStaleLastCaptureUri(uri)
            null
        }
    }
}

/**
 * Updates [CameraViewModel.galleryThumbnailMutable] for [uri] without letting a slow decode for
 * an older capture overwrite a newer [CameraViewModel.lastCaptureUriMutable].
 */
internal suspend fun CameraViewModel.applyGalleryThumbnailForUri(
    uri: Uri?,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    if (uri == null) {
        galleryThumbnailMutable.value = null
        return
    }
    when (
        val result =
            withContext(ioDispatcher) {
                GalleryThumbnailStore.load(app.contentResolver, app.cacheDir, uri)
            }
    ) {
        is GalleryThumbnailResult.Loaded -> {
            if (lastCaptureUriMutable.value == uri) {
                galleryThumbnailMutable.value = result.bitmap
            }
        }
        GalleryThumbnailResult.Unreadable -> {
            if (lastCaptureUriMutable.value == uri) {
                galleryThumbnailMutable.value = null
            }
        }
        GalleryThumbnailResult.Stale -> clearStaleLastCaptureUri(uri)
    }
}

/**
 * Revalidates the persisted last-capture URI on lifecycle resume (`STARTED`). If the photo was
 * deleted outside the app (e.g. in a gallery or file manager), immediately evicts the cached
 * thumbnail and clears [CameraViewModel.lastCaptureUri] so a deleted photo is never shown.
 */
internal fun CameraViewModel.refreshLastCaptureThumbnailOnResume(ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
    val uri = lastCaptureUriMutable.value ?: return
    viewModelScope.launch {
        if (galleryThumbnailMutable.value != null) {
            val existence =
                withContext(ioDispatcher) {
                    GalleryThumbnailStore.checkUriExistence(app.contentResolver, uri)
                }
            if (existence == UriExistence.MISSING) {
                clearStaleLastCaptureUri(uri)
            }
        } else {
            applyGalleryThumbnailForUri(uri, ioDispatcher)
        }
    }
}
