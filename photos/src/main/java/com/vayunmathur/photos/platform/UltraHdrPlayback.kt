package com.vayunmathur.photos.platform

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.domain.AvifGainMapDetection
import com.vayunmathur.photos.domain.AvifGainMapParser
import com.vayunmathur.photos.domain.GainMapPlayback
import com.vayunmathur.photos.domain.GainMapPlaybackMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bytes read from the file head for gain-map detection (meta precedes mdat). */
private const val HEADER_BYTES = 256 * 1024

/** True when this display advertises HDR capabilities. */
internal fun Context.isHdrDisplayCapable(): Boolean = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        display?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
    } else {
        false
    }
}.getOrDefault(false)

internal fun readAvifHeader(context: Context, uri: Uri): ByteArray? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(HEADER_BYTES)
        var read = 0
        while (read < HEADER_BYTES) {
            val n = input.read(buffer, read, HEADER_BYTES - read)
            if (n < 0) break
            read += n
        }
        buffer.copyOfRange(0, read)
    }
}.getOrNull()

/**
 * Viewer Ultra HDR state for [photo]: detects an AVIF `tmap` gain
 * map from the file header (JPEG_R keeps the platform decoder's
 * gain map), decides HDR vs SDR with [GainMapPlayback], and while
 * HDR is active asks the window for HDR colour mode so the system
 * compositor can tone-map the wide-gamut surface. SDR photos and
 * SDR displays keep the exact previous rendering.
 */
@Composable
internal fun rememberUltraHdrPlayback(photo: Photo): GainMapPlaybackMode {
    val context = LocalContext.current
    var detection by remember(photo.id, photo.dateModified) {
        mutableStateOf<AvifGainMapDetection?>(null)
    }
    val hdrCapable = remember(context) { context.isHdrDisplayCapable() }

    LaunchedEffect(photo.id, photo.dateModified) {
        if (photo.mimeType.equals("image/avif", ignoreCase = true)) {
            val uri = photo.uri.toUri()
            detection = withContext(Dispatchers.IO) {
                readAvifHeader(context, uri)?.let { AvifGainMapParser.detect(it) }
            }
        }
    }

    val mode = GainMapPlayback.decide(
        mimeType = photo.mimeType,
        avifDetection = detection,
        platformGainMapAttached = false,
        hdrDisplayCapable = hdrCapable,
    )

    val activity = remember(context) { context as? Activity }
    DisposableEffect(mode, activity) {
        val window = activity?.window
        if (mode == GainMapPlaybackMode.HDR && window != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        ) {
            val previous = window.attributes.colorMode
            window.attributes = window.attributes.apply {
                colorMode = ActivityInfo.COLOR_MODE_HDR
            }
            onDispose {
                window.attributes = window.attributes.apply { colorMode = previous }
            }
        } else {
            onDispose { }
        }
    }
    return mode
}
