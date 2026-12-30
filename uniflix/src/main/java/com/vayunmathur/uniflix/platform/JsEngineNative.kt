package com.vayunmathur.uniflix.platform

import androidx.annotation.Keep
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.log.NativeLoader
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Callback invoked synchronously by `libuniflix_js.so` whenever a plugin calls a
 * host binding (`__ufetch`, `__usha256`, `__udrm_widevine_keyrequest`, `__uwv_*`,
 * `__usaveconfig`, etc.).
 *
 * Arguments arrive in a flat big-endian binary frame decoded by [JsEngineNative.decodeHostArgs]
 * and results return in a tagged binary frame encoded by [JsEngineNative]'s `encode*` helpers.
 */
@Keep
interface JsHostCallback {
    @Keep
    fun invoke(
        name: String,
        argsFrame: ByteArray,
    ): ByteArray
}

/**
 * Guarded JNI bridge to the pure-Rust JavaScript plugin engine (`libuniflix_js.so`,
 * built from `uniflix/src/main/rust/`).
 *
 * Loads the native library once via [NativeLoader]; [available] reports whether the `.so`
 * loaded cleanly so class initialization never fails.
 */
object JsEngineNative {
    private const val TAG = "JsEngineNative"

    private const val ARG_TAG_NULL: Byte = 0
    private const val ARG_TAG_BOOL: Byte = 1
    private const val ARG_TAG_NUM: Byte = 2
    private const val ARG_TAG_STR: Byte = 3
    private const val ARG_TAG_BYTES: Byte = 4

    private const val RET_TAG_NULL: Byte = 0
    private const val RET_TAG_BOOL: Byte = 1
    private const val RET_TAG_NUM: Byte = 2
    private const val RET_TAG_STR: Byte = 3
    private const val RET_TAG_BYTES: Byte = 4
    private const val RET_TAG_ERROR: Byte = 5
    private const val RET_TAG_CANCELLED: Byte = 6
    private const val RET_TAG_TIMEOUT: Byte = 7

    /** True when `libuniflix_js.so` loaded successfully for the current ABI. */
    val available: Boolean = NativeLoader.load("uniflix_js", TAG)

    private external fun nativeCreateCancelToken(): Long

    private external fun nativeInterrupt(token: Long)

    private external fun nativeReleaseCancelToken(token: Long)

    private external fun nativeEvalPlugin(
        source: String,
        functionName: String,
        argsJson: String?,
        optional: Boolean,
        timeoutMs: Long,
        memoryLimitBytes: Long,
        maxStackBytes: Long,
        cancelToken: Long,
        callback: JsHostCallback,
    ): String?

    /** Allocates a native cancellation token id for one plugin evaluation. */
    fun createCancelToken(): Long {
        check(available) { "JS native engine unavailable" }
        return try {
            nativeCreateCancelToken()
        } catch (e: UnsatisfiedLinkError) {
            runCatching { Log.error(TAG, "nativeCreateCancelToken unavailable", e) }
            throw IllegalStateException("JS native engine unavailable", e)
        }
    }

    /** Signals interruption to the evaluation bound to [token]. Safe from any thread. */
    fun interrupt(token: Long) {
        if (!available || token <= 0L) return
        runCatching { nativeInterrupt(token) }
    }

    /** Releases [token] after evaluation completes. */
    fun releaseCancelToken(token: Long) {
        if (!available || token <= 0L) return
        runCatching { nativeReleaseCancelToken(token) }
    }

    /**
     * Loads [source] and invokes [functionName] under one shared wall-clock, memory, and
     * stack budget, returning a JSON envelope (`{"ok":...}` or `{"err":...,"kind":...}`).
     */
    @Suppress("LongParameterList")
    fun evalPlugin(
        source: String,
        functionName: String,
        argsJson: String?,
        optional: Boolean,
        timeoutMs: Long,
        memoryLimitBytes: Long,
        maxStackBytes: Long,
        cancelToken: Long,
        callback: JsHostCallback,
    ): String {
        check(available) { "JS native engine unavailable" }
        val raw =
            try {
                nativeEvalPlugin(
                    source,
                    functionName,
                    argsJson,
                    optional,
                    timeoutMs,
                    memoryLimitBytes,
                    maxStackBytes,
                    cancelToken,
                    callback,
                )
            } catch (e: UnsatisfiedLinkError) {
                runCatching { Log.error(TAG, "nativeEvalPlugin unavailable", e) }
                throw IllegalStateException("JS native engine unavailable", e)
            }
        return checkNotNull(raw) { "JS native engine returned null" }
    }

    /** Decodes the big-endian argument frame passed from Rust into typed Kotlin values. */
    fun decodeHostArgs(frame: ByteArray): Array<Any?> {
        if (frame.size < Int.SIZE_BYTES) return emptyArray()
        val buf = ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN)
        val count = buf.int.coerceAtLeast(0)
        return Array(count) {
            if (!buf.hasRemaining()) {
                null
            } else {
                when (buf.get()) {
                    ARG_TAG_NULL -> null
                    ARG_TAG_BOOL -> buf.get().toInt() != 0
                    ARG_TAG_NUM -> buf.double
                    ARG_TAG_STR -> {
                        val len = buf.int.coerceAtLeast(0)
                        val bytes = ByteArray(len)
                        buf.get(bytes)
                        String(bytes, Charsets.UTF_8)
                    }
                    ARG_TAG_BYTES -> {
                        val len = buf.int.coerceAtLeast(0)
                        val bytes = ByteArray(len)
                        buf.get(bytes)
                        bytes
                    }
                    else -> null
                }
            }
        }
    }

    /** Encodes a `null` / `undefined` host return frame. */
    fun encodeNull(): ByteArray = byteArrayOf(RET_TAG_NULL)

    /** Encodes a boolean host return frame. */
    fun encodeBool(value: Boolean): ByteArray = byteArrayOf(RET_TAG_BOOL, if (value) 1 else 0)

    /** Encodes a numeric host return frame. */
    fun encodeNumber(value: Double): ByteArray =
        ByteBuffer
            .allocate(1 + java.lang.Double.BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(RET_TAG_NUM)
            .putDouble(value)
            .array()

    /** Encodes a UTF-8 string host return frame. */
    fun encodeString(value: String): ByteArray = encodeTaggedBytes(RET_TAG_STR, value.toByteArray(Charsets.UTF_8))

    /** Encodes a raw byte-array (`Uint8Array`) host return frame. */
    fun encodeBytes(value: ByteArray): ByteArray = encodeTaggedBytes(RET_TAG_BYTES, value)

    /** Encodes a JS-catchable runtime error frame. */
    fun encodeError(message: String): ByteArray = encodeTaggedBytes(RET_TAG_ERROR, message.toByteArray(Charsets.UTF_8))

    /** Encodes a non-catchable cancellation frame. */
    fun encodeCancelled(message: String): ByteArray =
        encodeTaggedBytes(RET_TAG_CANCELLED, message.toByteArray(Charsets.UTF_8))

    /** Encodes a non-catchable timeout frame. */
    fun encodeTimeout(message: String): ByteArray =
        encodeTaggedBytes(RET_TAG_TIMEOUT, message.toByteArray(Charsets.UTF_8))

    private fun encodeTaggedBytes(
        tag: Byte,
        payload: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream(1 + payload.size)
        out.write(tag.toInt())
        out.write(payload)
        return out.toByteArray()
    }
}
