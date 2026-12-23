package com.vayunmathur.auto.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.auto.platform.CarLauncherState

/**
 * The hosted map `Surface` as a `TextureView` interop island, shared by the
 * Coolwalk dashboard's primary navigation card and full-screen [AppScreen].
 *
 * The car-app framework hands the host a `SurfaceContainer` the app draws its
 * own map into; Compose cannot host that surface any other way. Lifecycle:
 * available forwards into [CarLauncherState.mapSurfaceListener], destroy
 * releases it. When [forwardTouches] is true (full-screen navigation), touches
 * forward into [CarLauncherState.mapTouchForwarder]; when false (dashboard map
 * card), touches pass through to the enclosing clickable card so tapping opens
 * full-screen navigation.
 */
@Composable
fun CarMapSurfaceIsland(
    modifier: Modifier = Modifier,
    forwardTouches: Boolean = true,
) {
    AndroidView(
        factory = { context ->
            CarTextureView(context).apply {
                var activeSurface: Surface? = null
                surfaceTextureListener =
                    object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(
                            surface: SurfaceTexture,
                            width: Int,
                            height: Int,
                        ) {
                            val next = Surface(surface)
                            val prev = activeSurface
                            activeSurface = next
                            CarLauncherState.mapSurfaceListener?.invoke(next, width, height)
                            prev?.release()
                        }

                        override fun onSurfaceTextureSizeChanged(
                            surface: SurfaceTexture,
                            width: Int,
                            height: Int,
                        ) {
                            activeSurface?.let {
                                CarLauncherState.mapSurfaceListener?.invoke(it, width, height)
                            }
                        }

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                            CarLauncherState.mapSurfaceListener?.invoke(null, 0, 0)
                            activeSurface?.release()
                            activeSurface = null
                            return true
                        }

                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                    }
            }
        },
        update = { view ->
            view.isClickable = forwardTouches
            view.isFocusable = forwardTouches
            if (forwardTouches) {
                view.setOnTouchListener { target, event ->
                    if (event.action == MotionEvent.ACTION_UP) target.performClick()
                    CarLauncherState.mapTouchForwarder?.invoke(event.action, event.x, event.y) == true
                }
            } else {
                view.setOnTouchListener(null)
            }
        },
        modifier = modifier,
    )
}

/** Map surface view: forwards touches to the car, so clicks are reported through performClick. */
private class CarTextureView(
    context: Context,
) : TextureView(context) {
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
