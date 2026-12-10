package com.vayunmathur.library.ml

import android.content.res.AssetManager
import android.os.ParcelFileDescriptor
import com.vayunmathur.library.log.Log
import java.io.File

/**
 * Shared lifetime for a native model handle: a `Long` that is 0 when the model did not come up.
 *
 * Construction never throws and [close] is idempotent, in every subclass: [isAvailable] is false
 * when `libmodelrunner.so` is missing for this ABI, when the model file is absent, compressed or
 * malformed, or when the device cannot give us a Vulkan device with fp16 compute — and then every
 * operation on the subclass degrades to its empty value. Not thread-safe unless a subclass says
 * otherwise: a caller holds a lock across its operations and [close].
 *
 * The descriptor helpers own the one ownership rule for a raw fd, which has no destructor: native
 * adopts it and closes it on every path including failure, so the `handed` guard covers only the
 * window between detaching and the native call being made; on any other way out the fd is closed
 * here or it leaks for the life of the process. An asset is a range of the APK (hence offset and
 * length, and `use` so a failing `detachFd` still closes); a plain file is offset 0, whole file.
 */
abstract class MlHandle(private val destroy: (Long) -> Unit) : AutoCloseable {
    @Volatile
    internal var handle: Long = 0L

    /** True if the graph came up and is the file this runtime was built against. */
    val isAvailable: Boolean get() = handle != 0L

    /** Free the network and close the weights file. Idempotent and safe against concurrent close. */
    override fun close() {
        val live = synchronized(this) {
            val current = handle
            handle = 0L
            current
        }
        if (live != 0L) destroy(live)
    }

    /** Factory and descriptor helpers shared by every handle. See the class docs. */
    companion object {
        /** Close a bare descriptor; failures are swallowed, callers are already on an error path. */
        internal fun closeFd(fd: Int) {
            runCatching { ParcelFileDescriptor.adoptFd(fd).close() }
        }

        /** [create] guarded the way every factory here is: unavailable or throwing means 0. */
        internal fun load(tag: String, what: String, create: () -> Long): Long =
            if (!MlNative.isAvailable) {
                0L
            } else {
                try {
                    create()
                } catch (expected: Exception) {
                    Log.error(tag, "cannot open $what", expected)
                    0L
                }
            }

        /** Open the asset at [path] and hand its descriptor to [create]. See the class docs. */
        internal fun createFromAsset(
            assets: AssetManager,
            path: String,
            create: (fd: Int, offset: Long, length: Long) -> Long,
        ): Long = assets.openFd(path).use { afd ->
            handOff(afd.parcelFileDescriptor.detachFd()) {
                create(it, afd.startOffset, afd.length)
            }
        }

        /** Open [graph] and hand its descriptor plus [tokenizer]'s bytes to [create]. */
        internal fun createFromFiles(
            graph: File,
            tokenizer: File,
            create: (fd: Int, length: Long, tokenizer: ByteArray) -> Long,
        ): Long {
            require(graph.isFile) { "${graph.name} is missing" }
            require(tokenizer.isFile) { "${tokenizer.name} is missing" }
            return handOff(openFd(graph)) { create(it, graph.length(), tokenizer.readBytes()) }
        }

        /** Open [file] and hand its descriptor to [create]; a missing/unreadable file is 0. */
        internal fun createFromFile(
            file: File,
            tag: String,
            create: (fd: Int, length: Long) -> Long,
        ): Long {
            if (!file.isFile) {
                Log.status(tag, "${file.name} is missing")
                return 0L
            }
            val fd = runCatching { openFd(file) }.getOrElse {
                Log.status(tag, "cannot open ${file.name}: $it")
                return 0L
            }
            return handOff(fd) { create(it, file.length()) }
        }

        private fun openFd(file: File): Int =
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                .use { it.detachFd() }

        private fun handOff(fd: Int, create: (Int) -> Long): Long {
            var handed = false
            try {
                val handle = create(fd)
                handed = true
                return handle
            } finally {
                if (!handed) closeFd(fd)
            }
        }
    }
}
