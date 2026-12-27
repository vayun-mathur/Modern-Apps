package com.vayunmathur.photos.ui

import android.app.Activity
import android.graphics.Bitmap
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCrop
import com.vayunmathur.library.ui.IconFlip
import com.vayunmathur.library.ui.IconRestartAlt
import com.vayunmathur.library.ui.IconRotateRight
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.LocalContentColor
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.AdjustmentLayer
import com.vayunmathur.photos.data.BasicAdjustment
import com.vayunmathur.photos.data.BitmapReference
import com.vayunmathur.photos.data.EditDocument
import com.vayunmathur.photos.data.ImageAdjustments
import com.vayunmathur.photos.data.PixelLayer
import com.vayunmathur.photos.data.toImageAdjustments
import com.vayunmathur.photos.domain.SimplePhotoEditState
import com.vayunmathur.photos.domain.SimplePhotoSlider
import com.vayunmathur.photos.platform.ExportFormat
import com.vayunmathur.photos.platform.PhotoEditViewModel

/**
 * Streamlined single-surface photo editor with zero submenus:
 * rotate, flip, direct crop toggle, reset, and save in the top bar;
 * filter preset strip and core sliders directly in the bottom bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimpleEditPhotoPage(
    backStack: NavBackStack<EditRoute>,
    photoEditViewModel: PhotoEditViewModel,
    id: Long,
    initialUri: String? = null,
) {
    val vm = photoEditViewModel
    val activity = LocalActivity.current ?: return
    LaunchedEffect(id, initialUri) { vm.loadPhoto(id, initialUri) }

    val photo by vm.photo.collectAsState()
    val baseBitmap by vm.baseBitmap.collectAsState()
    val preview by vm.compositedPreview.collectAsState()

    LaunchedEffect(photo?.uri) {
        val uri = photo?.uri?.toUri() ?: return@LaunchedEffect
        vm.decode(uri)
    }

    var simpleState by remember { mutableStateOf(SimplePhotoEditState()) }
    var selectedSlider by rememberSaveable { mutableStateOf(SimplePhotoSlider.Brightness) }
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(baseBitmap, simpleState) {
        val bmp = baseBitmap ?: return@LaunchedEffect
        syncSimplePhotoDocument(vm, bmp, simpleState, applyCrop = !simpleState.isCropping)
    }

    val writePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) vm.saver.onWritePermissionGranted()
        else vm.saver.onWritePermissionDenied()
    }
    val writePermissionRequest by vm.writePermissionRequest.collectAsState()
    LaunchedEffect(writePermissionRequest) {
        writePermissionRequest?.let { writePermissionLauncher.launch(IntentSenderRequest.Builder(it).build()) }
    }

    val rotateDesc = stringResource(R.string.rotate_90)
    val flipDesc = stringResource(R.string.action_flip_horizontal)
    val cropDesc = stringResource(R.string.action_toggle_crop)
    val resetDesc = stringResource(R.string.action_reset_edits)
    val activeTint = MaterialTheme.colorScheme.primary
    val inactiveTint = LocalContentColor.current

    AppScaffold(
        title = {
            Text(
                stringResource(R.string.title_simple_edit),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        onNavigateBack = {
            if (backStack.backStack.size > 1) backStack.pop() else activity.finish()
        },
        actions = {
            IconButton(
                onClick = { simpleState = simpleState.rotate90() },
                modifier = Modifier.semantics { contentDescription = rotateDesc },
            ) { IconRotateRight() }
            IconButton(
                onClick = { simpleState = simpleState.toggleFlip() },
                modifier = Modifier.semantics { contentDescription = flipDesc },
            ) { IconFlip(tint = if (simpleState.flipHorizontal) activeTint else inactiveTint) }
            IconButton(
                onClick = { simpleState = simpleState.toggleCrop() },
                modifier = Modifier.semantics { contentDescription = cropDesc },
            ) { IconCrop(tint = if (simpleState.isCropping) activeTint else inactiveTint) }
            IconButton(
                onClick = { simpleState = simpleState.reset() },
                enabled = simpleState.hasEdits,
                modifier = Modifier.semantics { contentDescription = resetDesc },
            ) { IconRestartAlt() }
            IconButton(
                onClick = {
                    val bmp = baseBitmap ?: return@IconButton
                    val target = photo ?: return@IconButton
                    isSaving = true
                    val finalState = simpleState.copy(isCropping = false)
                    simpleState = finalState
                    syncSimplePhotoDocument(vm, bmp, finalState, applyCrop = true)
                    vm.saver.savePhoto(
                        photo = target,
                        asCopy = true,
                        strokes = emptyList(),
                        texts = emptyList(),
                        viewportWidth = 0f,
                        viewportHeight = 0f,
                        format = ExportFormat.Jpeg,
                    ) {
                        isSaving = false
                        activity.finish()
                    }
                },
                enabled = !isSaving && baseBitmap != null && photo != null,
            ) { IconSave() }
        },
    ) { paddingValues ->
        val layoutDirection = LocalLayoutDirection.current
        val isWide = isExpandedWidth()
        val topPaddingDp = paddingValues.calculateTopPadding()
        val bottomPaddingDp = paddingValues.calculateBottomPadding()
        val bodyModifier = Modifier
            .fillMaxSize()
            .padding(
                start = paddingValues.calculateStartPadding(layoutDirection),
                end = paddingValues.calculateEndPadding(layoutDirection),
            )
            .background(MaterialTheme.colorScheme.background)

        if (isWide) {
            Row(modifier = bodyModifier) {
                SimplePhotoPreview(
                    display = preview ?: baseBitmap,
                    photoName = photo?.name,
                    state = simpleState,
                    topPaddingDp = topPaddingDp,
                    onCropChange = { l, t, r, b -> simpleState = simpleState.withCrop(l, t, r, b) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                SimpleEditPhotoControls(
                    state = simpleState,
                    selectedSlider = selectedSlider,
                    baseBitmap = baseBitmap,
                    onSelectFilter = { simpleState = simpleState.withPreset(it) },
                    onSelectSlider = { selectedSlider = it },
                    onSliderChange = { simpleState = simpleState.withSlider(selectedSlider, it) },
                    modifier = Modifier.width(360.dp).fillMaxHeight(),
                    sidePanel = true,
                    topPaddingDp = topPaddingDp,
                    bottomPaddingDp = bottomPaddingDp,
                )
            }
        } else {
            Column(modifier = bodyModifier) {
                SimplePhotoPreview(
                    display = preview ?: baseBitmap,
                    photoName = photo?.name,
                    state = simpleState,
                    topPaddingDp = topPaddingDp,
                    onCropChange = { l, t, r, b -> simpleState = simpleState.withCrop(l, t, r, b) },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                SimpleEditPhotoControls(
                    state = simpleState,
                    selectedSlider = selectedSlider,
                    baseBitmap = baseBitmap,
                    onSelectFilter = { simpleState = simpleState.withPreset(it) },
                    onSelectSlider = { selectedSlider = it },
                    onSliderChange = { simpleState = simpleState.withSlider(selectedSlider, it) },
                    bottomPaddingDp = bottomPaddingDp,
                )
            }
        }
    }
}

@Composable
private fun SimplePhotoPreview(
    display: Bitmap?,
    photoName: String?,
    state: SimplePhotoEditState,
    topPaddingDp: Dp,
    onCropChange: (left: Float, top: Float, right: Float, bottom: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .padding(top = topPaddingDp)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (display == null) return@BoxWithConstraints
        val maxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val maxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val ratio = display.width.toFloat() / display.height.toFloat().coerceAtLeast(1f)
        val containerRatio = maxW / maxH
        val (vpW, vpH) = if (ratio > containerRatio) maxW to (maxW / ratio) else (maxH * ratio) to maxH
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .size(with(density) { vpW.toDp() }, with(density) { vpH.toDp() })
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = display.asImageBitmap(),
                contentDescription = photoName,
                modifier = Modifier.fillMaxSize(),
            )
            if (state.isCropping) {
                SimplePhotoCropOverlay(
                    left = state.cropLeft,
                    top = state.cropTop,
                    right = state.cropRight,
                    bottom = state.cropBottom,
                    onCropChange = onCropChange,
                )
            }
        }
    }
}

private fun syncSimplePhotoDocument(
    vm: PhotoEditViewModel,
    base: Bitmap,
    state: SimplePhotoEditState,
    applyCrop: Boolean,
) {
    val adj = state.toImageAdjustments()
    val layers = buildList {
        add(PixelLayer(bitmapRef = BitmapReference(base), name = "Background", locked = true))
        if (adj != ImageAdjustments()) {
            add(AdjustmentLayer(adjustment = BasicAdjustment(adj), name = "Simple Edit"))
        }
    }
    val crop = if (applyCrop && state.hasCrop) {
        Rect(state.cropLeft, state.cropTop, state.cropRight, state.cropBottom)
    } else {
        EditDocument.FULL_CROP
    }
    vm.updateDocument(pushUndo = false) {
        EditDocument(
            layers = layers,
            activeLayerIndex = layers.lastIndex,
            rotation = state.rotationDegrees.toFloat(),
            flipHorizontal = state.flipHorizontal,
            cropRect = crop,
            canvasWidth = base.width,
            canvasHeight = base.height,
        )
    }
}
