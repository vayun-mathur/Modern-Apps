package com.vayunmathur.photos.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCrop
import com.vayunmathur.library.ui.IconRestartAlt
import com.vayunmathur.library.ui.IconRotateRight
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconVolumeOff
import com.vayunmathur.library.ui.IconVolumeUp
import com.vayunmathur.library.ui.LocalContentColor
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.R
import com.vayunmathur.photos.domain.VideoCropAspect
import com.vayunmathur.photos.platform.VideoEditViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Streamlined single-surface video editor with zero submenus:
 * rotate 90°, direct crop toggle, mute/unmute, reset, and save in the top bar;
 * play/pause, live timestamp, visual thumbnail trim strip, dual-handle trim slider,
 * and aspect quick-chips in the bottom bar.
 */
@OptIn(UnstableApi::class)
@Composable
fun SimpleEditVideoPage(
    vm: VideoEditViewModel,
    id: Long,
    uri: String?,
    backStack: NavBackStack<VideoEditRoute> =
        NavBackStack(arrayOf(VideoEditRoute.SimpleEditVideo(id, uri))),
) {
    val context = LocalContext.current
    val activity = context as? Activity

    LaunchedEffect(id, uri) { vm.loadVideo(id, uri) }

    val photo by vm.photo.collectAsState()
    val state by vm.state.collectAsState()
    val exporting by vm.exporting.collectAsState()
    val progress by vm.progress.collectAsState()

    val writePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) vm.onWritePermissionGranted()
        else vm.onWritePermissionDenied()
    }
    val writePermissionRequest by vm.writePermissionRequest.collectAsState()
    LaunchedEffect(writePermissionRequest) {
        writePermissionRequest?.let {
            writePermissionLauncher.launch(IntentSenderRequest.Builder(it).build())
        }
    }

    var showCrop by rememberSaveable { mutableStateOf(false) }
    var selectedAspect by rememberSaveable { mutableStateOf(VideoCropAspect.Free) }
    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var playToggleToken by remember { mutableIntStateOf(0) }
    var videoAspectRatio by remember { mutableFloatStateOf(16f / 9f) }
    var thumbnails by remember { mutableStateOf<List<Bitmap>>(emptyList()) }

    val currentPhoto = photo
    if (currentPhoto == null) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Text("Loading…", color = Color.White)
        }
        return
    }

    val videoUri = currentPhoto.uri.toUri()
    LaunchedEffect(videoUri, state.durationMs) {
        if (state.durationMs > 0L) {
            thumbnails = withContext(Dispatchers.IO) {
                extractVideoStripThumbnails(context, videoUri, state.durationMs)
            }
        }
    }

    val rotateDesc = stringResource(R.string.rotate_90)
    val cropDesc = stringResource(R.string.action_toggle_crop)
    val muteDesc = stringResource(R.string.action_toggle_mute)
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
            if (backStack.backStack.size > 1) backStack.pop() else activity?.finish()
        },
        actions = {
            IconButton(
                onClick = { vm.rotateRight() },
                modifier = Modifier.semantics { contentDescription = rotateDesc },
            ) { IconRotateRight() }
            IconButton(
                onClick = { showCrop = !showCrop },
                modifier = Modifier.semantics { contentDescription = cropDesc },
            ) { IconCrop(tint = if (showCrop) activeTint else inactiveTint) }
            IconButton(
                onClick = { vm.setMuted(!state.muted) },
                modifier = Modifier.semantics { contentDescription = muteDesc },
            ) {
                if (state.muted) {
                    IconVolumeOff(tint = activeTint)
                } else {
                    IconVolumeUp(tint = inactiveTint)
                }
            }
            IconButton(
                onClick = {
                    vm.resetAll()
                    showCrop = false
                    selectedAspect = VideoCropAspect.Free
                },
                enabled = state.hasEdits,
                modifier = Modifier.semantics { contentDescription = resetDesc },
            ) { IconRestartAlt() }
            IconButton(
                onClick = {
                    showCrop = false
                    vm.export(context, currentPhoto, asCopy = true) { activity?.finish() }
                },
                enabled = !exporting,
            ) { IconSave() }
        },
    ) { paddingValues ->
        val layoutDirection = LocalLayoutDirection.current
        val isWide = isExpandedWidth()
        val topPaddingDp = paddingValues.calculateTopPadding()
        val bottomPaddingDp = paddingValues.calculateBottomPadding()
        val bodyModifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(
                start = paddingValues.calculateStartPadding(layoutDirection),
                end = paddingValues.calculateEndPadding(layoutDirection),
            )

        val effectiveAspect = if (state.rotationDegrees % 180 != 0) 1f / videoAspectRatio else videoAspectRatio
        val onSelectAspect: (VideoCropAspect) -> Unit = { aspect ->
            selectedAspect = aspect
            vm.applyCropAspect(aspect, effectiveAspect)
            showCrop = aspect != VideoCropAspect.Free
        }

        if (isWide) {
            Row(modifier = bodyModifier) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(top = topPaddingDp),
                    contentAlignment = Alignment.Center,
                ) {
                    VideoEditPreview(
                        vm = vm,
                        state = state,
                        uri = videoUri,
                        showCropOverlay = showCrop,
                        showCenterPlayButton = false,
                        playToggleToken = playToggleToken,
                        onPlayingChanged = { isPlaying = it },
                        onPositionMsChanged = { positionMs = it },
                        onVideoAspectChanged = { videoAspectRatio = it },
                    )
                }
                SimpleEditVideoControls(
                    state = state,
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    selectedAspect = selectedAspect,
                    thumbnails = thumbnails,
                    onTogglePlay = { playToggleToken++ },
                    onTrimCommit = { start, end -> vm.setTrim(start, end) },
                    onSelectAspect = onSelectAspect,
                    modifier = Modifier.width(360.dp).fillMaxHeight(),
                    sidePanel = true,
                    topPaddingDp = topPaddingDp,
                    bottomPaddingDp = bottomPaddingDp,
                )
            }
        } else {
            Column(modifier = bodyModifier) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(top = topPaddingDp),
                    contentAlignment = Alignment.Center,
                ) {
                    VideoEditPreview(
                        vm = vm,
                        state = state,
                        uri = videoUri,
                        showCropOverlay = showCrop,
                        showCenterPlayButton = false,
                        playToggleToken = playToggleToken,
                        onPlayingChanged = { isPlaying = it },
                        onPositionMsChanged = { positionMs = it },
                        onVideoAspectChanged = { videoAspectRatio = it },
                    )
                }
                SimpleEditVideoControls(
                    state = state,
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    selectedAspect = selectedAspect,
                    thumbnails = thumbnails,
                    onTogglePlay = { playToggleToken++ },
                    onTrimCommit = { start, end -> vm.setTrim(start, end) },
                    onSelectAspect = onSelectAspect,
                    bottomPaddingDp = bottomPaddingDp,
                )
            }
        }
    }

    if (exporting) {
        ExportProgressDialog(progress = progress, onCancel = { vm.cancelExport() })
    }
}

private const val STRIP_FRAME_COUNT = 6
private const val STRIP_THUMB_WIDTH = 96
private const val STRIP_THUMB_HEIGHT = 64

private fun extractVideoStripThumbnails(
    context: Context,
    uri: Uri,
    durationMs: Long,
): List<Bitmap> {
    if (durationMs <= 0L) return emptyList()
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val frames = mutableListOf<Bitmap>()
        for (i in 0 until STRIP_FRAME_COUNT) {
            val timeUs = (durationMs * 1000L * i) / STRIP_FRAME_COUNT
            val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (raw != null) {
                val scaled = raw.scale(STRIP_THUMB_WIDTH, STRIP_THUMB_HEIGHT)
                if (scaled !== raw) raw.recycle()
                frames.add(scaled)
            }
        }
        frames
    } catch (_: RuntimeException) {
        emptyList()
    } finally {
        runCatching { retriever.release() }
    }
}
