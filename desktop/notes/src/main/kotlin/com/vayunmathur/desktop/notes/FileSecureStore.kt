package com.vayunmathur.desktop.notes

import com.vayunmathur.desktop.notes.systemsinks.FileStoreIo
import com.vayunmathur.everysync.core.platform.SecureStore
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * File-backed [SecureStore] for the desktop notes shell's PQC identity and
 * device id. Keys persist as owner-only (`0600`) files under
 * `dataDir/secure/<name>` so CLI runs keep a stable device identity across
 * invocations.
 */
class FileSecureStore(dataDir: File) : SecureStore {
    private val dir = FileStoreIo.ensurePrivateDir(File(dataDir, "secure"))
    private val mutex = Mutex()

    private fun safeFile(name: String, suffix: String = ""): File {
        FileStoreIo.requireSafeId(name, "key name")
        val target = File(dir, "$name$suffix")
        val normalizedDir = dir.toPath().toAbsolutePath().normalize()
        val normalizedTarget = target.toPath().toAbsolutePath().normalize()
        require(normalizedTarget.parent == normalizedDir) { "invalid key path" }
        return target
    }

    override suspend fun getBytes(name: String): ByteArray? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val f = safeFile(name)
            if (!f.exists()) return@withLock null
            if (!f.isFile) throw IOException("secure store entry is not a regular file")
            f.readBytes()
        }
    }

    override suspend fun setBytes(name: String, value: ByteArray, onlyIfAbsent: Boolean) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val f = safeFile(name)
                if (onlyIfAbsent && f.exists()) return@withLock
                FileStoreIo.writeBytesAtomic(f, value)
            }
        }
    }

    override suspend fun delete(name: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                for (suffix in listOf("", ".str", ".num")) {
                    try {
                        Files.deleteIfExists(safeFile(name, suffix).toPath())
                    } catch (_: IOException) {
                        // Best-effort cleanup of optional companion suffixes.
                    }
                }
            }
        }
    }

    override suspend fun getString(name: String): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val f = safeFile(name, ".str")
            if (!f.exists()) return@withLock null
            if (!f.isFile) throw IOException("secure store entry is not a regular file")
            f.readText()
        }
    }

    override suspend fun setString(name: String, value: String, onlyIfAbsent: Boolean) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val f = safeFile(name, ".str")
                if (onlyIfAbsent && f.exists()) return@withLock
                FileStoreIo.writeTextAtomic(f, value)
            }
        }
    }

    override suspend fun getLong(name: String): Long? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val f = safeFile(name, ".num")
            if (!f.exists()) return@withLock null
            if (!f.isFile) throw IOException("secure store entry is not a regular file")
            f.readText().trim().toLongOrNull()
        }
    }

    override suspend fun setLong(name: String, value: Long) {
        withContext(Dispatchers.IO) {
            mutex.withLock { FileStoreIo.writeTextAtomic(safeFile(name, ".num"), value.toString()) }
        }
    }
}
