package com.vayunmathur.communicate.data.call

import android.app.Application
import android.content.Context
import android.os.Build
import com.vayunmathur.library.log.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One-time WebRTC runtime initialization for the release variant.
 *
 * Release `:communicate` uses the pure-Rust `libcommunicate_rtc.so` engine (`str0m` + `dimpl`)
 * with zero `org.signal:ringrtc-android` / `org.webrtc.*` dependency. On Android ART, native
 * loading is strictly isolated to the `:webrtc` process (`WebRtcProcessService`); calling
 * [ensureInitialized] from any other Android process fails closed with [IllegalStateException].
 */
object WebRtcInit {
    private const val TAG = "WebRtcInit"

    private val initialized = AtomicBoolean(false)

    /** True only on real Android ART (false on host JVM and Robolectric). */
    val isAndroidArtRuntime: Boolean by lazy {
        val vmName = System.getProperty("java.vm.name").orEmpty()
        val fingerprint = runCatching { Build.FINGERPRINT }.getOrDefault("")
        vmName.contains("Dalvik", ignoreCase = true) &&
            !fingerprint.equals("robolectric", ignoreCase = true)
    }

    /** True once [ensureInitialized] has successfully loaded `libcommunicate_rtc.so` in this process. */
    fun isInitialized(): Boolean = initialized.get()

    /** True when [processName] identifies the dedicated `:webrtc` worker process. */
    fun isWebRtcProcessName(processName: String?): Boolean = processName != null && processName.endsWith(":webrtc")

    /** Idempotent; safe to call before every call setup inside `:webrtc` (or host JVM tests). */
    fun ensureInitialized(ignored: Context) {
        if (isAndroidArtRuntime) {
            val processName = runCatching { Application.getProcessName() }.getOrNull()
            check(isWebRtcProcessName(processName)) {
                "WebRtcInit may only run in the :webrtc process"
            }
        }
        if (!initialized.compareAndSet(false, true)) return
        try {
            CommunicateRtcNative.ensureLoaded()
        } catch (expected: Throwable) {
            initialized.set(false)
            Log.error(TAG, "communicate_rtc initialization failed", expected)
            throw expected
        }
    }
}
