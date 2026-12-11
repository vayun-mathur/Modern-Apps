package com.vayunmathur.pdf.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExtendedFloatingActionButton
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.data.Quadrilateral
import com.vayunmathur.pdf.platform.AutoFrameDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private const val CROP_TAG = "CropScreen"
private const val MAX_CROP_DECODE_DIM = 2048

private val QuadrilateralSaver: Saver<Quadrilateral, FloatArray> =
    Saver(
        save = { q ->
            floatArrayOf(
                q.topLeft.x,
                q.topLeft.y,
                q.topRight.x,
                q.topRight.y,
                q.bottomRight.x,
                q.bottomRight.y,
                q.bottomLeft.x,
                q.bottomLeft.y,
            )
        },
        restore = { arr ->
            if (arr.size == 8) {
                Quadrilateral(
                    topLeft = Offset(arr[0], arr[1]),
                    topRight = Offset(arr[2], arr[3]),
                    bottomRight = Offset(arr[4], arr[5]),
                    bottomLeft = Offset(arr[6], arr[7]),
                )
            } else {
                Quadrilateral.default()
            }
        },
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CropScreen(
    uri: Uri,
    initialQuadrilateral: Quadrilateral?,
    onCropDone: (Quadrilateral) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val cropLoadErrorMsg = stringResource(R.string.crop_load_error)
    val expanded = isExpandedWidth()

    var quadrilateral by rememberSaveable(uri, stateSaver = QuadrilateralSaver) {
        mutableStateOf(initialQuadrilateral ?: Quadrilateral.default())
    }
    var hasAutoDetected by rememberSaveable(uri) { mutableStateOf(initialQuadrilateral != null) }
    var originalSize by remember(uri) { mutableStateOf<IntSize?>(null) }
    var decodedBitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(uri) {
        var headerSize: IntSize? = null
        val bitmap =
            withContext(Dispatchers.IO) {
                try {
                    val source = ImageDecoder.createSource(context.contentResolver, uri)
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        headerSize = IntSize(info.size.width, info.size.height)
                        val maxSide = maxOf(info.size.width, info.size.height)
                        if (maxSide > MAX_CROP_DECODE_DIM) {
                            var sample = 1
                            while (maxSide / (sample * 2) >= MAX_CROP_DECODE_DIM) sample *= 2
                            decoder.setTargetSampleSize(sample)
                        }
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.isMutableRequired = false
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.status(CROP_TAG, "Failed to decode crop image $uri", e)
                    null
                } catch (e: SecurityException) {
                    Log.status(CROP_TAG, "Permission denied reading crop image $uri", e)
                    null
                } catch (e: IllegalArgumentException) {
                    Log.status(CROP_TAG, "Invalid crop image $uri", e)
                    null
                } catch (e: IllegalStateException) {
                    Log.status(CROP_TAG, "ImageDecoder state error for $uri", e)
                    null
                }
            }
        if (bitmap != null) {
            originalSize = headerSize?.takeIf { it.width > 0 && it.height > 0 }
                ?: IntSize(bitmap.width, bitmap.height)
            decodedBitmap = bitmap
            if (!hasAutoDetected) {
                hasAutoDetected = true
                withContext(Dispatchers.Default) {
                    AutoFrameDetector.detect(bitmap)
                }?.let { quadrilateral = it }
            }
        } else {
            val fallbackSize =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.contentResolver.openInputStream(uri)?.use {
                            BitmapFactory.decodeStream(it, null, options)
                        }
                        if (options.outWidth > 0 && options.outHeight > 0) {
                            IntSize(options.outWidth, options.outHeight)
                        } else {
                            null
                        }
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        Log.status(CROP_TAG, "Bounds fallback failed for $uri", err)
                    }.getOrNull()
                }
            if (fallbackSize != null) {
                originalSize = fallbackSize
            } else {
                messenger.show(cropLoadErrorMsg)
            }
        }
    }

    val runAutoDetect: () -> Unit = {
        decodedBitmap?.let { bmp ->
            scope.launch {
                withContext(Dispatchers.Default) {
                    AutoFrameDetector.detect(bmp)
                }?.let { quadrilateral = it }
            }
        }
    }

    AppScaffold(
        title = stringResource(R.string.crop_image),
        onNavigateBack = onBack,
        actions = {
            if (!expanded) {
                Button(
                    onClick = runAutoDetect,
                    enabled = decodedBitmap != null,
                ) {
                    Text(stringResource(R.string.auto_detect), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
    ) { padding ->
        @Composable
        fun CropCanvasArea(
            modifier: Modifier,
            bottomPadDp: Int,
        ) {
            BoxWithConstraints(
                modifier
                    .background(MaterialTheme.colorScheme.background)
                    .padding(top = 24.dp, bottom = bottomPadDp.dp, start = 48.dp, end = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                val maxWidth = constraints.maxWidth.toFloat()
                val maxHeight = constraints.maxHeight.toFloat()

                originalSize?.takeIf { maxWidth > 0f && maxHeight > 0f }?.let { size ->
                    val photoRatio = size.width.toFloat() / size.height.toFloat()
                    val containerRatio = maxWidth / maxHeight
                    val (viewportWidth, viewportHeight) =
                        if (photoRatio > containerRatio) {
                            maxWidth to (maxWidth / photoRatio)
                        } else {
                            (maxHeight * photoRatio) to maxHeight
                        }

                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(
                                with(LocalDensity.current) { viewportWidth.toDp() },
                                with(LocalDensity.current) { viewportHeight.toDp() },
                            ),
                        ) {
                            AsyncImage(
                                model = uri,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.FillBounds,
                            )
                            CropOverlay(
                                quadrilateral = quadrilateral,
                                onQuadrilateralChange = { quadrilateral = it },
                                bitmap = decodedBitmap,
                            )
                        }
                    }
                } ?: AsyncImage(
                    model = uri,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }
        }

        if (expanded) {
            Row(Modifier.fillMaxSize().padding(padding)) {
                CropCanvasArea(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    bottomPadDp = 24,
                )
                VerticalDivider(Modifier.fillMaxHeight())
                Surface(
                    modifier = Modifier.width(240.dp).fillMaxHeight(),
                    tonalElevation = 1.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        OutlinedButton(
                            onClick = runAutoDetect,
                            enabled = decodedBitmap != null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.auto_detect), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = { onCropDone(quadrilateral) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.continue_label),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxSize().padding(padding)) {
                CropCanvasArea(
                    modifier = Modifier.fillMaxSize(),
                    bottomPadDp = 64,
                )
                ExtendedFloatingActionButton(
                    onClick = { onCropDone(quadrilateral) },
                    text = { Text(stringResource(R.string.continue_label)) },
                    icon = { IconSave() },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                )
            }
        }
    }
}
