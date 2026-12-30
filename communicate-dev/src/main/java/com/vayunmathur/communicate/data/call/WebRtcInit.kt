package com.vayunmathur.communicate.data.call

import android.app.Application
import android.content.Context
import android.os.Build
import com.vayunmathur.library.log.Log
import org.webrtc.NativeLibraryLoader
import org.webrtc.PeerConnectionFactory
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One-time WebRTC initialization shared by every calling line.
 *
 * WebRTC here comes from RingRTC, which compiles its WebRTC **into** `libringrtc_rffi.so` rather than
 * shipping a standalone `libjingle_peerconnection_so`. So the stock native loader has nothing to find:
 * loading `ringrtc` pulls the WebRTC natives in as a side effect, and `PeerConnectionFactory` must then
 * be initialized with a loader that does nothing.
 *
 * On Android ART, `libringrtc.so` is strictly isolated to the `:webrtc` process (`WebRtcProcessService`);
 * calling [ensureInitialized] from any other Android process fails closed with [IllegalStateException].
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

    /** True once [ensureInitialized] has successfully loaded `libringrtc.so` in this process. */
    fun isInitialized(): Boolean = initialized.get()

    /** True when [processName] identifies the dedicated `:webrtc` worker process. */
    fun isWebRtcProcessName(processName: String?): Boolean =
        processName != null && processName.endsWith(":webrtc")

    /** Idempotent; safe to call before every call setup inside `:webrtc` (or host JVM tests). */
    fun ensureInitialized(context: Context) {
        if (isAndroidArtRuntime) {
            val processName = runCatching { Application.getProcessName() }.getOrNull()
            if (!isWebRtcProcessName(processName)) {
                throw IllegalStateException("WebRtcInit may only run in the :webrtc process")
            }
        }
        if (!initialized.compareAndSet(false, true)) return
        try {
            // Brings in the WebRTC natives along with RingRTC's own.
            System.loadLibrary("ringrtc")
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                    .setNativeLibraryLoader(AlreadyLoaded)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions(),
            )
        } catch (expected: Throwable) {
            // Let the next attempt retry rather than leaving the flag set on a half-initialized stack.
            initialized.set(false)
            Log.error(TAG, "WebRTC initialization failed", expected)
            throw expected
        }
    }

    private object AlreadyLoaded : NativeLibraryLoader {
        override fun load(name: String): Boolean = true
    }
}
