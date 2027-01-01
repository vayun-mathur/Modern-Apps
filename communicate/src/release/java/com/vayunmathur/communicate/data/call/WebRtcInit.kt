package com.vayunmathur.communicate.data.call

import android.content.Context
import android.os.Build
import com.vayunmathur.library.log.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One-time WebRTC runtime initialization shared by every calling line (dev & release).
 *
 * All calling lines run in-process on the pure-Rust `libcommunicate_rtc.so` engine (`str0m` +
 * `dimpl` DTLS 1.2 + SRTP + RFC 5766/8656 TURN + Signal 1:1 V4 + Signal Group SFU), loaded lazily
 * on first call setup.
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

    /** Idempotent; safe to call before every call setup. */
    fun ensureInitialized(@Suppress("UNUSED_PARAMETER") ignored: Context) {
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
