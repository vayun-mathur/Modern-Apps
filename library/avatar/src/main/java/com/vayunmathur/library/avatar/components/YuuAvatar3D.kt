package com.vayunmathur.library.avatar.components

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.avatar.YuuAvatarNative
import com.vayunmathur.library.avatar.yuu.normalizeYuuPoseId
import kotlinx.coroutines.delay

/**
 * 3D Yuu hero surface: the native avatar engine draws into a [YuuAvatarSurfaceView]
 * layered in a [Box]. Traits + pose cross as pre-encoded JSON; config updates
 * debounce so editor tweaks coalesce cleanly.
 *
 * The caller supplies [configJson] (the `YuuFaceConfig` JSON) and an optional
 * [fallback] shown when native is unavailable (Layoutlib previews, non-GPU hosts)
 * and layered underneath the surface so a failed renderer never shows a blank box.
 *
 * When [enableDragRotate] is true, horizontal drags spin the 360-degree turntable
 * via [YuuAvatarNative.dragYaw] (and vertical drags pitch gently via
 * [YuuAvatarNative.onRotateInput]); optional [yawRadians] sets an explicit angle,
 * and [onDragYaw] notifies callers (e.g. for 2D fallback parallax or reset UI).
 */
@Composable
fun YuuAvatar3D(
    configJson: String,
    poseId: String?,
    surfaceId: Int,
    modifier: Modifier = Modifier,
    fallback: (@Composable () -> Unit)? = null,
    enableDragRotate: Boolean = false,
    yawRadians: Float? = null,
    onDragYaw: ((Float) -> Unit)? = null,
) {
    val latestOnDragYaw by rememberUpdatedState(onDragYaw)
    val avatarDescription =
        if (enableDragRotate) {
            "3D avatar preview, drag to rotate"
        } else {
            "3D avatar"
        }

    if (!YuuAvatarNative.isAvailable) {
        if (fallback != null) {
            Box(
                modifier =
                    modifier
                        .semantics { contentDescription = avatarDescription }
                        .then(
                            if (enableDragRotate && onDragYaw != null) {
                                Modifier.pointerInput(surfaceId) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        latestOnDragYaw?.invoke(-dragAmount.x * DRAG_RAD_PER_PX)
                                    }
                                }
                            } else {
                                Modifier
                            },
                        ),
            ) {
                fallback()
            }
        }
        return
    }
    val pose = normalizeYuuPoseId(poseId)
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(lifecycle, surfaceId) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> YuuAvatarNative.setPaused(surfaceId, true)
                    Lifecycle.Event.ON_RESUME -> YuuAvatarNative.setPaused(surfaceId, false)
                    else -> Unit
                }
            }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            YuuAvatarNative.surfaceDestroyed(surfaceId)
        }
    }

    // Debounced config push: rapid draft edits coalesce into one JNI call.
    LaunchedEffect(configJson, pose, surfaceId) {
        delay(CONFIG_DEBOUNCE_MS)
        YuuAvatarNative.setConfig(surfaceId, configJson, pose)
    }

    LaunchedEffect(surfaceId, enableDragRotate) {
        if (enableDragRotate) YuuAvatarNative.setAutoRotate(surfaceId, false)
    }

    LaunchedEffect(surfaceId, yawRadians) {
        if (yawRadians != null) YuuAvatarNative.setYaw(surfaceId, yawRadians)
    }

    Box(modifier = modifier.semantics { contentDescription = avatarDescription }) {
        fallback?.let { fb ->
            Box(Modifier.fillMaxSize()) { fb() }
        }
        AndroidView(
            factory = { ctx -> YuuAvatarSurfaceView(ctx, surfaceId = surfaceId) },
            modifier = Modifier.fillMaxSize(),
        )
        if (enableDragRotate) {
            Box(
                Modifier.fillMaxSize().pointerInput(surfaceId) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val yawDelta = -dragAmount.x * DRAG_RAD_PER_PX
                        val pitchDelta = dragAmount.y * DRAG_RAD_PER_PX
                        YuuAvatarNative.dragYaw(surfaceId, yawDelta)
                        if (pitchDelta != 0f) {
                            YuuAvatarNative.onRotateInput(surfaceId, 0f, pitchDelta)
                        }
                        latestOnDragYaw?.invoke(yawDelta)
                    }
                },
            )
        }
    }
}

/** Radians of orbit per pixel of drag. */
private const val DRAG_RAD_PER_PX = 0.008f

/** Coalescing window for config pushes: rapid draft edits merge into one JNI call. */
private const val CONFIG_DEBOUNCE_MS = 120L
