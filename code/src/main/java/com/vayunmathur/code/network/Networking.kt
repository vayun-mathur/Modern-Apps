package com.vayunmathur.code.network

import android.content.Context
import com.vayunmathur.code.platform.GitNative
import com.vayunmathur.library.network.NativeHttpBridge
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle

/**
 * The code app's single networking entry point.
 *
 * Owns [NetworkClient] configuration with [TrustBundle.SYSTEM] (required because users clone and
 * sync arbitrary HTTPS Git hosts such as GitHub, GitLab, Codeberg, and self-hosted servers) and
 * wires [NativeHttpBridge] so the pure-Rust Git engine (`libcode_git.so`) performs Smart HTTP v1
 * operations over `:library:network` without linking its own TLS stack.
 */
object Networking {
    /**
     * Initializes [NetworkClient] with [TrustBundle.SYSTEM] and caches the [NativeHttpBridge]
     * JNI reference for the native Git engine. Safe to call on the main thread from
     * `MainActivity.onCreateBeforeContent`.
     */
    fun init(context: Context) {
        NetworkClient.init(context, TrustBundle.SYSTEM)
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
