package com.vayunmathur.library.avatar.components

import android.content.Context
import android.util.AttributeSet
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.vayunmathur.library.avatar.YuuAvatarNative
import com.vayunmathur.library.log.Log

/**
 * The native 3D avatar viewport: a SurfaceView the Rust engine draws into.
 *
 * Same arrangement as kart's `KartSurfaceView`: the view owns nothing but
 * the surface lifecycle, the engine owns the render thread, and every JNI
 * call is guarded by [YuuAvatarNative.isAvailable] so a device without
 * `libyuu_avatar` shows the 2D fallback instead of crashing.
 *
 * Each view carries a stable [surfaceId] (owned by the Compose caller) so
 * the multi-renderer engine can route config/pose/lifecycle per surface.
 */
class YuuAvatarSurfaceView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
        val surfaceId: Int = 0,
    ) : SurfaceView(context, attrs),
        SurfaceHolder.Callback {
        private var ready = false

        init {
            holder.addCallback(this)
        }

        // JNI boundary: native throws unchecked exceptions, all logged here.
        @Suppress("TooGenericExceptionCaught")
        override fun surfaceCreated(holder: SurfaceHolder) {
            if (!YuuAvatarNative.isAvailable) return
            // JNI boundary: native throws unchecked exceptions, all logged here.
            try {
                YuuAvatarNative.surfaceCreated(holder.surface, surfaceId)
                ready = true
            } catch (e: RuntimeException) {
                Log.error("YuuAvatarSurface", "surfaceCreated failed", e)
            }
        }

        @Suppress("TooGenericExceptionCaught")
        override fun surfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            if (!YuuAvatarNative.isAvailable || !ready) return
            try {
                YuuAvatarNative.surfaceChanged(surfaceId, width, height)
            } catch (e: RuntimeException) {
                Log.error("YuuAvatarSurface", "surfaceChanged failed", e)
            }
        }

        @Suppress("TooGenericExceptionCaught")
        override fun surfaceDestroyed(holder: SurfaceHolder) {
            if (!YuuAvatarNative.isAvailable) return
            try {
                YuuAvatarNative.surfaceDestroyed(surfaceId)
                ready = false
            } catch (e: RuntimeException) {
                Log.error("YuuAvatarSurface", "surfaceDestroyed failed", e)
            }
        }

        /** Set the turntable yaw angle in radians for this surface. */
        @Suppress("TooGenericExceptionCaught")
        fun setYaw(yawRadians: Float) {
            if (!YuuAvatarNative.isAvailable) return
            try {
                YuuAvatarNative.setYaw(surfaceId, yawRadians)
            } catch (e: RuntimeException) {
                Log.error("YuuAvatarSurface", "setYaw failed", e)
            }
        }

        /** Apply an interactive horizontal turntable drag delta in radians. */
        @Suppress("TooGenericExceptionCaught")
        fun dragYaw(deltaRadians: Float) {
            if (!YuuAvatarNative.isAvailable) return
            try {
                YuuAvatarNative.dragYaw(surfaceId, deltaRadians)
            } catch (e: RuntimeException) {
                Log.error("YuuAvatarSurface", "dragYaw failed", e)
            }
        }
    }
