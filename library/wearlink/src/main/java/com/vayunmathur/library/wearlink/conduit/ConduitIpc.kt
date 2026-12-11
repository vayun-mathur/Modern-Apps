package com.vayunmathur.library.wearlink.conduit

import android.os.BadParcelableException
import android.os.Binder
import android.os.Bundle
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.SharedMemory
import android.system.OsConstants
import androidx.core.os.BundleCompat
import com.vayunmathur.library.log.Log
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Shared Binder IPC marshaling helpers for [ConduitHost] and
 * [WearLinkClientNode].
 *
 * Cross-process payloads larger than [ConduitProtocol.INLINE_IPC_LIMIT_BYTES]
 * are placed in read-only [SharedMemory] (memfd FD, ~100 bytes on Binder) so
 * large snapshots and replay bursts never exhaust the ~508 KiB async Binder
 * buffer. [readPayload] accepts inline bytes, [SharedMemory], and
 * [ParcelFileDescriptor] uniformly.
 */
internal object ConduitIpc {
    private const val TAG = "ConduitIpc"

    /** Copy buffer size when streaming over a [ParcelFileDescriptor] pipe. */
    const val STREAM_PIPE_CHUNK_BYTES = 64 * 1024

    /**
     * True when [messenger] targets a [Handler] in this process (no Binder
     * transaction marshaling or FD duplication occurs).
     */
    fun isLocalBinder(messenger: Messenger): Boolean = messenger.binder is Binder

    /**
     * Attach [body] to [bundle]. Returns a [SharedMemory] handle that the
     * caller must close in `finally` after `target.send(message)` when
     * [crossProcess] is true, or null when written inline.
     */
    fun writePayload(
        bundle: Bundle,
        body: ByteArray,
        crossProcess: Boolean,
    ): SharedMemory? {
        if (!crossProcess || body.size <= ConduitProtocol.INLINE_IPC_LIMIT_BYTES) {
            bundle.putByteArray(ConduitProtocol.KEY_BODY, body)
            return null
        }
        var mem: SharedMemory? = null
        val shm =
            try {
                SharedMemory.create("wl-conduit", body.size).also { created ->
                    mem = created
                    val buf = created.mapReadWrite()
                    try {
                        buf.put(body)
                    } finally {
                        SharedMemory.unmap(buf)
                    }
                    created.setProtect(OsConstants.PROT_READ)
                }
            } catch (e: Exception) {
                runCatching { mem?.close() }
                Log.status(TAG, "SharedMemory alloc failed (${body.size} B), falling back inline: ${e.message}")
                bundle.putByteArray(ConduitProtocol.KEY_BODY, body)
                return null
            }
        bundle.putParcelable(ConduitProtocol.KEY_BODY_SHMEM, shm)
        bundle.putInt(ConduitProtocol.KEY_BODY_SIZE, body.size)
        return shm
    }

    /**
     * Extract a payload from [bundle] (supporting [SharedMemory],
     * [ParcelFileDescriptor], or inline [ByteArray]), bounded by [maxBytes].
     * Always closes any attached [SharedMemory] / [ParcelFileDescriptor].
     * Returns null if an attached FD/SharedMemory payload fails or exceeds
     * [maxBytes].
     */
    fun readPayload(
        bundle: Bundle,
        maxBytes: Int,
    ): ByteArray? {
        bundle.classLoader = SharedMemory::class.java.classLoader
        val shm =
            try {
                BundleCompat.getParcelable(bundle, ConduitProtocol.KEY_BODY_SHMEM, SharedMemory::class.java)
            } catch (expected: BadParcelableException) {
                Log.status(TAG, "Unreadable SharedMemory extra: ${expected.message}")
                return null
            }
        if (shm != null) {
            return readSharedMemory(shm, bundle.getInt(ConduitProtocol.KEY_BODY_SIZE, -1), maxBytes)
        }
        val pfd =
            try {
                BundleCompat.getParcelable(bundle, ConduitProtocol.KEY_BODY_FD, ParcelFileDescriptor::class.java)
            } catch (expected: BadParcelableException) {
                Log.status(TAG, "Unreadable ParcelFileDescriptor extra: ${expected.message}")
                return null
            }
        if (pfd != null) {
            return readParcelFd(pfd, maxBytes)
        }
        val inline = bundle.getByteArray(ConduitProtocol.KEY_BODY) ?: ByteArray(0)
        return if (inline.size <= maxBytes) inline else null
    }

    /** Extract a [ParcelFileDescriptor] carried under [ConduitProtocol.KEY_BODY_FD]. */
    fun getBodyFd(bundle: Bundle): ParcelFileDescriptor? {
        bundle.classLoader = ParcelFileDescriptor::class.java.classLoader
        return try {
            BundleCompat.getParcelable(bundle, ConduitProtocol.KEY_BODY_FD, ParcelFileDescriptor::class.java)
        } catch (expected: BadParcelableException) {
            Log.status(TAG, "Unreadable body FD extra: ${expected.message}")
            null
        }
    }

    private fun readSharedMemory(
        shm: SharedMemory,
        declaredSize: Int,
        maxBytes: Int,
    ): ByteArray? =
        try {
            val rawSize = if (declaredSize >= 0) minOf(declaredSize, shm.size) else shm.size
            if (rawSize < 0 || rawSize > maxBytes) {
                null
            } else {
                val buf = shm.mapReadOnly()
                try {
                    val len = minOf(rawSize, buf.remaining())
                    ByteArray(len).also { buf.get(it) }
                } finally {
                    SharedMemory.unmap(buf)
                }
            }
        } catch (e: Exception) {
            Log.status(TAG, "SharedMemory read failed: ${e.message}")
            null
        } finally {
            runCatching { shm.close() }
        }

    private fun readParcelFd(
        pfd: ParcelFileDescriptor,
        maxBytes: Int,
    ): ByteArray? =
        try {
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (e: IOException) {
            Log.status(TAG, "ParcelFileDescriptor read failed: ${e.message}")
            null
        }
}
