package com.vayunmathur.books.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.ZoomState
import com.vayunmathur.library.ui.zoomGestures

/** Horizontal tap zone triggered by single-tapping a comic page. */
enum class ComicTapZone {
    LEFT,
    CENTER,
    RIGHT,
}

/** Descriptor identifying one comic page rendered by [CbzPageView]. */
data class CbzPageDescriptor(
    val entryPath: String,
    val pageNumber: Int,
    val fillWidthOnly: Boolean = false,
    val initialDecodeFailed: Boolean = false,
)

/**
 * Renders one CBZ comic page with memory-safe asynchronous bitmap decoding, pinch-to-zoom,
 * pan, double-tap zoom, and left/center/right tap zones.
 */
@Composable
fun CbzPageView(
    page: CbzPageDescriptor,
    loadPage: suspend (String) -> Bitmap?,
    onTapZone: (ComicTapZone) -> Unit,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(page.entryPath) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(page.entryPath, page.initialDecodeFailed) { mutableStateOf(page.initialDecodeFailed) }
    val zoomState = remember(page.entryPath) { mutableStateOf(ZoomState()) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(page.entryPath) {
        failed = false
        val decoded = loadPage(page.entryPath)
        bitmap = decoded
        failed = decoded == null
    }

    val boxModifier =
        if (page.fillWidthOnly) {
            modifier
                .fillMaxWidth()
                .heightIn(min = 240.dp)
        } else {
            modifier.fillMaxSize()
        }

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            boxModifier
                .onSizeChanged { containerSize = it }
                .zoomGestures(
                    zoom = zoomState,
                    containerSize = { containerSize },
                    onZoomChange = { zoomState.value = it },
                    onTap = { offset ->
                        val width = containerSize.width.toFloat().coerceAtLeast(1f)
                        val ratio = offset.x / width
                        val zone =
                            when {
                                ratio < 0.25f -> ComicTapZone.LEFT
                                ratio > 0.75f -> ComicTapZone.RIGHT
                                else -> ComicTapZone.CENTER
                            }
                        onTapZone(zone)
                    },
                ),
    ) {
        val currentBitmap = bitmap
        val zoom = zoomState.value
        when {
            currentBitmap != null ->
                Image(
                    bitmap = currentBitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.page_progress, page.pageNumber, page.pageNumber),
                    contentScale = if (page.fillWidthOnly) ContentScale.FillWidth else ContentScale.Fit,
                    modifier =
                        (if (page.fillWidthOnly) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                            .graphicsLayer {
                                scaleX = zoom.scale
                                scaleY = zoom.scale
                                translationX = zoom.offset.x
                                translationY = zoom.offset.y
                            },
                )
            failed ->
                Text(
                    text = stringResource(R.string.page_decode_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.padding(24.dp),
                )
            else -> Box(modifier = Modifier.fillMaxSize())
        }
    }
}
