package com.vayunmathur.watch.platform

import com.vayunmathur.library.log.NativeLoader

/**
 * Guarded JNI entry points into the pure-Rust TLS 1.3 client and RFC 5705/8446
 * keying-material exporter (`libwatch_tls.so`).
 *
 * All cryptographic and protocol state lives in `watch/src/main/rust/` behind
 * opaque `Long` handles; this object is the sole `System.loadLibrary` owner
 * for `watch_tls` and exposes [available] so callers fail cleanly if native
 * loading is unavailable.
 */
object WatchTlsNative {
    /** Whether `libwatch_tls.so` loaded successfully in this process. */
    val available: Boolean = NativeLoader.load("watch_tls", "WatchTlsNative")

    /** Handshake requires additional peer bytes before completing. */
    const val STATUS_IN_PROGRESS: Int = 0

    /** Server requested a client certificate; sign [pendingSigInput] and call [provideClientSignature]. */
    const val STATUS_NEEDS_SIGNATURE: Int = 1

    /** Handshake completed and application data / key export are available. */
    const val STATUS_COMPLETE: Int = 2

    /** Peer closed the TLS session cleanly with `close_notify`. */
    const val STATUS_PEER_CLOSED: Int = 3

    /** Operation failed; inspect [lastError] for details. */
    const val STATUS_ERROR: Int = -1

    /** TLS 1.3 `SignatureScheme`: `ecdsa_secp256r1_sha256` (`0x0403`). */
    const val SIG_ECDSA_SECP256R1_SHA256: Int = 0x0403

    /** TLS 1.3 `SignatureScheme`: `rsa_pss_rsae_sha256` (`0x0804`). */
    const val SIG_RSA_PSS_RSAE_SHA256: Int = 0x0804

    /** TLS 1.3 `SignatureScheme`: `rsa_pss_rsae_sha384` (`0x0805`). */
    const val SIG_RSA_PSS_RSAE_SHA384: Int = 0x0805

    /** TLS 1.3 `SignatureScheme`: `rsa_pss_rsae_sha512` (`0x0806`). */
    const val SIG_RSA_PSS_RSAE_SHA512: Int = 0x0806

    /** Creates a new TLS 1.3 client session and queues its initial `ClientHello`. */
    fun create(
        host: String?,
        clientCertDer: ByteArray?,
        clientSigSchemes: IntArray?,
    ): Long =
        if (available) {
            nativeCreate(host, clientCertDer, clientSigSchemes)
        } else {
            0L
        }

    /** Feeds raw inbound socket bytes into the TLS state machine. */
    fun feedInbound(
        handle: Long,
        data: ByteArray,
    ): Int =
        if (available && handle != 0L) {
            nativeFeedInbound(handle, data)
        } else {
            STATUS_ERROR
        }

    /** Returns the TLS signature scheme requested for client authentication, or `-1`. */
    fun pendingSigScheme(handle: Long): Int =
        if (available && handle != 0L) {
            nativePendingSigScheme(handle)
        } else {
            -1
        }

    /** Returns the exact RFC 8446 §4.4.3 bytes to sign for client `CertificateVerify`, or `null`. */
    fun pendingSigInput(handle: Long): ByteArray? =
        if (available && handle != 0L) {
            nativePendingSigInput(handle)
        } else {
            null
        }

    /** Supplies the client `CertificateVerify` signature and completes the handshake. */
    fun provideClientSignature(
        handle: Long,
        signature: ByteArray,
    ): Int =
        if (available && handle != 0L) {
            nativeProvideClientSignature(handle, signature)
        } else {
            STATUS_ERROR
        }

    /** Drains all queued outbound TLS record bytes, or returns `null` if none are pending. */
    fun drainOutbound(handle: Long): ByteArray? =
        if (available && handle != 0L) {
            nativeDrainOutbound(handle)
        } else {
            null
        }

    /** Drains all decrypted inbound application data bytes, or returns `null` if empty. */
    fun drainAppData(handle: Long): ByteArray? =
        if (available && handle != 0L) {
            nativeDrainAppData(handle)
        } else {
            null
        }

    /** Encrypts outbound application bytes into the session's outbound record buffer. */
    fun writeAppData(
        handle: Long,
        data: ByteArray,
    ): Int =
        if (available && handle != 0L) {
            nativeWriteAppData(handle, data)
        } else {
            STATUS_ERROR
        }

    /**
     * Exports RFC 8446 §7.5 / RFC 5705 keying material using raw UTF-8 [label] bytes
     * (preserving embedded/trailing NUL bytes such as `"adb-label\u0000"`).
     */
    fun exportKeyingMaterial(
        handle: Long,
        label: ByteArray,
        context: ByteArray?,
        length: Int,
    ): ByteArray? =
        if (available && handle != 0L) {
            nativeExportKeyingMaterial(handle, label, context, length)
        } else {
            null
        }

    /** Queues a `close_notify` alert and returns all remaining outbound bytes, or `null`. */
    fun closeNotify(handle: Long): ByteArray? =
        if (available && handle != 0L) {
            nativeCloseNotify(handle)
        } else {
            null
        }

    /** Returns the last native error message for [handle], or `null`. */
    fun lastError(handle: Long): String? =
        if (available && handle != 0L) {
            nativeLastError(handle)
        } else {
            null
        }

    /** Releases native state held for [handle]. */
    fun destroy(handle: Long) {
        if (available && handle != 0L) {
            nativeDestroy(handle)
        }
    }

    private external fun nativeCreate(
        host: String?,
        clientCertDer: ByteArray?,
        clientSigSchemes: IntArray?,
    ): Long

    private external fun nativeFeedInbound(
        handle: Long,
        data: ByteArray,
    ): Int

    private external fun nativePendingSigScheme(handle: Long): Int

    private external fun nativePendingSigInput(handle: Long): ByteArray?

    private external fun nativeProvideClientSignature(
        handle: Long,
        signature: ByteArray,
    ): Int

    private external fun nativeDrainOutbound(handle: Long): ByteArray?

    private external fun nativeDrainAppData(handle: Long): ByteArray?

    private external fun nativeWriteAppData(
        handle: Long,
        data: ByteArray,
    ): Int

    private external fun nativeExportKeyingMaterial(
        handle: Long,
        label: ByteArray,
        context: ByteArray?,
        length: Int,
    ): ByteArray?

    private external fun nativeCloseNotify(handle: Long): ByteArray?

    private external fun nativeLastError(handle: Long): String?

    private external fun nativeDestroy(handle: Long)
}
