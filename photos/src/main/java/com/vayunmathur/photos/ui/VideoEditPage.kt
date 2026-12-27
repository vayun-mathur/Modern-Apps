package com.vayunmathur.photos.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRestartAlt
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.VideoTool
import com.vayunmathur.photos.platform.VideoEditViewModel

@OptIn(UnstableApi::class)
@Composable
fun VideoEditPage(
    vm: VideoEditViewModel,
    id: Long,
    uri: String?,
    backStack: com.vayunmathur.library.util.NavBackStack<VideoEditRoute> =
        com.vayunmathur.library.util.NavBackStack(arrayOf(VideoEditRoute.EditVideo(id, uri))),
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

    var selectedTool by rememberSaveable { mutableStateOf(VideoTool.Trim) }
    var videoAspectRatio by remember { mutableFloatStateOf(16f / 9f) }

    val currentPhoto = photo
    if (currentPhoto == null) {
        // Viewer context without a scaffold: text affordance, no loading icon.
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Text("Loading…", color = Color.White)
        }
        return
    }

    val resetDesc = stringResource(R.string.action_reset_edits)
    AppScaffold(
        title = { Text(stringResource(R.string.title_edit_video), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        onNavigateBack = { activity?.finish() },
        actions = {
            IconButton(
                onClick = { vm.resetAll() },
                enabled = state.hasEdits && !exporting,
                modifier = Modifier.semantics { contentDescription = resetDesc },
            ) { IconRestartAlt() }
            IconButton(onClick = { backStack.add(VideoEditRoute.SaveDialog) }, enabled = !exporting) { IconSave() }
        },
    ) { padding ->
        val isWide = isExpandedWidth()
        val effectiveAspect = if (state.rotationDegrees % 180 != 0) 1f / videoAspectRatio else videoAspectRatio
        if (isWide) {
            Row(
                modifier = Modifier.fillMaxSize().background(Color.Black).padding(padding),
            ) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    VideoEditPreview(
                        vm = vm,
                        state = state,
                        uri = currentPhoto.uri.toUri(),
                        showCropOverlay = selectedTool == VideoTool.CropRotate,
                        onVideoAspectChanged = { videoAspectRatio = it },
                    )
                }
                Column(
                    modifier = Modifier.width(340.dp).fillMaxHeight().background(Color(0xFF121212)),
                ) {
                    ToolPanel(
                        vm = vm,
                        state = state,
                        tool = selectedTool,
                        modifier = Modifier.weight(1f),
                        videoAspectRatio = effectiveAspect,
                    )
                    ToolTabs(selected = selectedTool, onSelect = { selectedTool = it })
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize().background(Color.Black).padding(padding),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    VideoEditPreview(
                        vm = vm,
                        state = state,
                        uri = currentPhoto.uri.toUri(),
                        showCropOverlay = selectedTool == VideoTool.CropRotate,
                        onVideoAspectChanged = { videoAspectRatio = it },
                    )
                }

                ToolPanel(vm = vm, state = state, tool = selectedTool, videoAspectRatio = effectiveAspect)

                ToolTabs(selected = selectedTool, onSelect = { selectedTool = it })
            }
        }
    }

    if (exporting) {
        ExportProgressDialog(progress = progress, onCancel = { vm.cancelExport() })
    }
}
