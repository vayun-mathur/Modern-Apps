package com.vayunmathur.library.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.View
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.vayunmathur.library.log.Log
import java.util.WeakHashMap

/**
 * Hides non-system overlay windows (`TYPE_APPLICATION_OVERLAY`) over the hosting [Window] while
 * this composable is in composition and [enabled] is true, mitigating tapjacking over sensitive
 * screens, dialogs, and bottom sheets.
 *
 * Resolves an enclosing Compose `Dialog` / `ModalBottomSheet` window via [DialogWindowProvider]
 * first, falling back to the host Activity window. Requires
 * `android.permission.HIDE_OVERLAY_WINDOWS` in the app manifest; a missing permission is caught
 * and logged without crashing. Disposing this effect restores overlay visibility only when
 * neither the host Activity ([MaActivity.hideOverlayWindows]) nor another active
 * [HideOverlayWindowsEffect] still protects the same window.
 */
@Composable
fun HideOverlayWindowsEffect(enabled: Boolean = true) {
    val view = LocalView.current
    val context = LocalContext.current
    val window = resolveHostWindow(view, context)
    DisposableEffect(window, enabled) {
        val acquired = if (enabled && window != null) WindowOverlayHardening.acquireEffect(window) else false
        onDispose {
            if (acquired && window != null) {
                WindowOverlayHardening.releaseEffect(window)
            }
        }
    }
}

/**
 * Applies OS-level window hardening to an [Activity]:
 * - [hideOverlayWindows]: calls `window.setHideOverlayWindows(true)` (API 31+) to block
 *   non-system overlays (tapjacking), catching [SecurityException] if the manifest omits
 *   `android.permission.HIDE_OVERLAY_WINDOWS`.
 * - [hideRecentsScreenshot]: calls `setRecentsScreenshotEnabled(false)` on Android 13+ (API 33+)
 *   to keep sensitive screens out of OS Recents thumbnails without blocking user screenshots.
 */
fun Activity.applyWindowHardening(
    hideOverlayWindows: Boolean = false,
    hideRecentsScreenshot: Boolean = false,
) {
    if (hideOverlayWindows) {
        window?.let { WindowOverlayHardening.pinHidden(it) }
    }
    if (hideRecentsScreenshot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        setRecentsScreenshotEnabled(false)
    }
}

internal fun resolveHostWindow(
    view: View,
    context: Context,
): Window? {
    var current = view.parent
    while (current != null) {
        if (current is DialogWindowProvider) return current.window
        current = current.parent
    }
    return context.findActivity()?.window
}

internal object WindowOverlayHardening {
    private const val TAG = "WindowHardening"

    private class WindowState(
        var pinned: Boolean = false,
        var activeEffects: Int = 0,
    )

    private val lock = Any()
    private val states = WeakHashMap<Window, WindowState>()

    fun pinHidden(window: Window): Boolean {
        if (!setHiddenSafe(window, true)) return false
        synchronized(lock) {
            val state = states.getOrPut(window) { WindowState() }
            state.pinned = true
        }
        return true
    }

    fun acquireEffect(window: Window): Boolean {
        if (!setHiddenSafe(window, true)) return false
        synchronized(lock) {
            val state = states.getOrPut(window) { WindowState() }
            state.activeEffects += 1
        }
        return true
    }

    fun releaseEffect(window: Window) {
        val shouldClear =
            synchronized(lock) {
                val state = states[window] ?: return
                state.activeEffects = (state.activeEffects - 1).coerceAtLeast(0)
                val clear = !state.pinned && state.activeEffects == 0
                if (clear) states.remove(window)
                clear
            }
        if (shouldClear) {
            setHiddenSafe(window, false)
        }
    }

    // Apps opt in and declare HIDE_OVERLAY_WINDOWS in their own manifests rather than inheriting
    // it library-wide; SecurityException is caught cleanly if an opt-in app omits the permission.
    @SuppressLint("MissingPermission")
    internal fun setHiddenSafe(
        window: Window,
        hide: Boolean,
    ): Boolean =
        try {
            window.setHideOverlayWindows(hide)
            true
        } catch (expected: SecurityException) {
            Log.status(
                TAG,
                "setHideOverlayWindows($hide) denied; declare android.permission.HIDE_OVERLAY_WINDOWS",
                expected,
            )
            false
        }
}
