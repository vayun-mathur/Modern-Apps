package com.vayunmathur.code.network

import android.content.Context
import com.vayunmathur.code.platform.GitNative
import com.vayunmathur.library.network.NativeHttpBridge

/**
 * The code app's single networking entry point.
 *
 * Wires [NativeHttpBridge] so the pure-Rust Git engine (`libcode_git.so`) performs Smart HTTP v1
 * operations over `:library:network` without linking its own TLS stack (TLS trust is enforced at
 * the Android OS level by `:code`'s generated `network_security_config.xml`).
 */
object Networking {
    /**
     * Caches the [NativeHttpBridge] JNI reference for the native Git engine. Safe to call on the
     * main thread from `MainActivity.onCreateBeforeContent`.
     */
    @Suppress("UNUSED_PARAMETER")
    fun init(context: Context) {
        ensureNativeBridgeReady()
    }

    /**
     * Ensures [NativeHttpBridge] is loaded and registered with [GitNative] before any remote
     * Git operation runs (including on host JVM tests where `MainActivity` does not run).
     */
    fun ensureNativeBridgeReady() {
        // Touch NativeHttpBridge so the class is resolved before Rust's FindClass call.
        check(NativeHttpBridge::class.java.name.isNotEmpty())
        GitNative.initHttpBridge()
    }

    /** True if [url] uses an HTTP or HTTPS remote scheme. */
    fun isHttpRemote(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://") || trimmed.startsWith("http://")
    }
}
