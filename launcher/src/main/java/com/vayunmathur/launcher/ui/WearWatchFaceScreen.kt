package com.vayunmathur.launcher.ui

import android.database.ContentObserver
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.launcher.R
import com.vayunmathur.launcher.domain.WearLauncherSpec
import com.vayunmathur.launcher.domain.wearFaceDateText
import com.vayunmathur.launcher.domain.wearFaceTimeText
import com.vayunmathur.launcher.platform.WearPackageMonitor
import com.vayunmathur.launcher.platform.WearWatchFaceReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * Watch-face home: the first surface of the watch launcher, mirroring
 * stock where opening the launcher presents a watch face and the app
 * drawer is one swipe away (swipe up here; tap also opens it).
 *
 * Honest boundary: a third party cannot host or read the live system
 * watch face (the selected provider draws only inside the privileged
 * system runtime; no public API names the selection). So this surface
 * renders OUR clock, styled with the selected face's declared preview
 * art as its background when [WearWatchFaceReader] can identify that
 * face from a system hint, and a plain clock otherwise. The face label
 * captions which face's preview is shown; no complications from the
 * system face are claimed — its slots live in the system host, not in
 * any API we may call. The surface follows face/package changes live
 * (secure-setting observer + package monitor) and re-reads on entry.
 */
@Composable
fun WearWatchFaceScreen(
    ambient: Boolean = false,
    ambientTick: Int = 0,
    onOpenDrawer: () -> Unit = {},
) {
    val context = LocalContext.current
    var hintTick by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                hintTick += 1
            }
        }
        WearWatchFaceReader.hintUris().forEach { uri ->
            runCatching { context.contentResolver.registerContentObserver(uri, false, observer) }
        }
        onDispose { runCatching { context.contentResolver.unregisterContentObserver(observer) } }
    }
    val monitor = remember(context) { WearPackageMonitor(context) }
    DisposableEffect(monitor) {
        monitor.start()
        onDispose { monitor.stop() }
    }
    val changeTick by monitor.changeTick.collectAsState()
    val selection by produceState(
        initialValue = com.vayunmathur.launcher.platform.WearWatchFaceSelection(emptyList(), null),
        context,
        hintTick,
        changeTick,
    ) {
        value = withContext(Dispatchers.IO) { WearWatchFaceReader.load(context) }
    }
    val preview by produceState<Bitmap?>(null, selection.selected) {
        value = withContext(Dispatchers.IO) {
            selection.selected?.let { WearWatchFaceReader.loadPreviewBitmap(context, it) }
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val nowMillis by produceState(
        initialValue = System.currentTimeMillis(),
        ambient,
        ambientTick,
        lifecycleOwner,
    ) {
        collectWatchFaceClockTicks(
            ambient = ambient,
            lifecycle = lifecycleOwner.lifecycle,
        ) { value = it }
    }
    WearWatchFaceContent(
        nowMillis = nowMillis,
        zoneId = ZoneId.systemDefault().id,
        is24Hour = DateFormat.is24HourFormat(context),
        faceLabel = selection.selected?.label,
        preview = preview,
        ambient = ambient,
        ambientTick = ambientTick,
        onOpenDrawer = onOpenDrawer,
    )
}

/** Stateless face home behind [WearWatchFaceScreen]: previews render literal fixtures. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WearWatchFaceContent(
    nowMillis: Long,
    zoneId: String,
    is24Hour: Boolean,
    faceLabel: String?,
    preview: Bitmap?,
    ambient: Boolean = false,
    ambientTick: Int = 0,
    onOpenDrawer: () -> Unit = {},
) {
    val swipeHint = stringResource(R.string.wear_face_swipe_up)
    val selectedLabel = faceLabel?.let { stringResource(R.string.wear_face_selected, it) }
        ?: stringResource(R.string.wear_face_default)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(if (ambient) WearLauncherSpec.AMBIENT_DIM_ALPHA else 1f)
            .padding(start = WearLauncherSpec.ambientShiftDp(ambientTick).dp)
            .semantics { contentDescription = "$selectedLabel. $swipeHint" }
            .combinedClickable(onClick = onOpenDrawer)
            .pointerInput(Unit) {
                var totalDy = 0f
                detectVerticalDragGestures(
                    onDragStart = { totalDy = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        totalDy += dragAmount
                        change.consume()
                    },
                    onDragEnd = { if (totalDy < -60f) onOpenDrawer() },
                )
            },
    ) {
        if (preview != null) {
            val imageBitmap = remember(preview) { preview.asImageBitmap() }
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        ) {
            Text(
                text = wearFaceTimeText(nowMillis, zoneId, is24Hour),
                style = MaterialTheme.typography.display1,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = wearFaceDateText(nowMillis, zoneId),
                style = MaterialTheme.typography.body2,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = selectedLabel,
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (!ambient) {
                Text(
                    text = swipeHint,
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

/**
 * Emits wall-clock timestamps for [WearWatchFaceScreen].
 *
 * In ambient mode, emits immediately on invocation (triggered by each
 * `ambientTick` key change) without relying on coroutine `delay()`, which
 * stalls while the watch CPU sleeps. In interactive mode, ticks at 1 Hz only
 * while [lifecycle] is at least [Lifecycle.State.STARTED].
 */
internal suspend fun collectWatchFaceClockTicks(
    ambient: Boolean,
    lifecycle: Lifecycle,
    clock: () -> Long = System::currentTimeMillis,
    tickDelayMs: Long = 1_000L,
    emit: (Long) -> Unit,
) {
    emit(clock())
    if (ambient) return
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (true) {
            emit(clock())
            delay(tickDelayMs)
        }
    }
}
