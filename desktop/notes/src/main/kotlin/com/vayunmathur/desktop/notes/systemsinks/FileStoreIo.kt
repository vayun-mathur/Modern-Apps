package com.vayunmathur.desktop.notes.systemsinks

import com.vayunmathur.everysync.core.sync.RelaySnapshot
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Shared file persistence for the desktop notes shell and system-sink
 * providers (Linux EDS bridges + Windows read-only mirrors).
 *
 * All files are written atomically with owner-only (`0600`) permissions inside
 * owner-only (`0700`) directories on POSIX hosts. Snapshot TSV shape is
 * verbatim the 7-column format (`syncId, kind, contentHash, localUpdatedAt,
 * remoteModified, lastSyncedAt, deleted`) with tab/newline escaping and
 * corruption recovery (unreadable baselines self-heal to empty without ever
 * touching user vault files).
 */
internal object FileStoreIo {
    const val AES_KEY_BYTES = 32

    private val posixSupported: Boolean =
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix")

    private val ownerRwPerms = PosixFilePermissions.fromString("rw-------")
    private val ownerRwxPerms = PosixFilePermissions.fromString("rwx------")

    fun isSafeId(id: String): Boolean =
        id.isNotBlank() &&
            id != "." &&
            id != ".." &&
            ".." !in id &&
            '/' !in id &&
            '\\' !in id &&
            ':' !in id &&
            '\u0000' !in id

    fun requireSafeId(id: String, label: String = "vaultId") {
        require(isSafeId(id)) { "invalid $label" }
    }

    fun ensurePrivateDir(dir: File): File {
        if (!dir.exists()) {
            if (posixSupported) {
                Files.createDirectories(dir.toPath(), PosixFilePermissions.asFileAttribute(ownerRwxPerms))
            } else {
                dir.mkdirs()
            }
        }
        setOwnerOnlyPermissions(dir, isDir = true)
        return dir
    }

    private fun setOwnerOnlyPermissions(file: File, isDir: Boolean) {
        if (posixSupported) {
            try {
                Files.setPosixFilePermissions(file.toPath(), if (isDir) ownerRwxPerms else ownerRwPerms)
                return
            } catch (_: UnsupportedOperationException) {
                // Non-POSIX mount: fall back to java.io.File owner flags.
            } catch (_: IOException) {
                // Fall back to java.io.File owner flags.
            }
        }
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
        if (isDir) {
            file.setExecutable(false, false)
            file.setExecutable(true, true)
        } else {
            file.setExecutable(false, false)
        }
    }

    fun writeBytesAtomic(file: File, bytes: ByteArray) {
        val dir = ensurePrivateDir(file.parentFile ?: File("."))
        val tmpPath: Path = if (posixSupported) {
            try {
                Files.createTempFile(dir.toPath(), "es-", ".tmp", PosixFilePermissions.asFileAttribute(ownerRwPerms))
            } catch (_: UnsupportedOperationException) {
                Files.createTempFile(dir.toPath(), "es-", ".tmp").also { setOwnerOnlyPermissions(it.toFile(), false) }
            }
        } else {
            Files.createTempFile(dir.toPath(), "es-", ".tmp").also { setOwnerOnlyPermissions(it.toFile(), false) }
        }
        val tmp = tmpPath.toFile()
        try {
            Files.write(tmpPath, bytes)
            setOwnerOnlyPermissions(tmp, isDir = false)
            try {
                Files.move(
                    tmpPath,
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmpPath, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            try {
                Files.deleteIfExists(tmpPath)
            } catch (_: IOException) {
                // Best-effort temp cleanup.
            }
        }
    }

    fun writeTextAtomic(file: File, text: String) =
        writeBytesAtomic(file, text.encodeToByteArray())

    fun loadSnapshots(file: File): LinkedHashMap<String, RelaySnapshot> {
        val out = LinkedHashMap<String, RelaySnapshot>()
        if (!file.isFile) return out
        val lines = try {
            file.readLines()
        } catch (e: IOException) {
            System.err.println(
                "snapshot recovery for ${file.name} (${e::class.simpleName}); resetting baseline",
            )
            return out
        }
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split("\t")
            if (parts.size != 7) continue
            val syncId = unescapeTsv(parts[0])
            val kind = unescapeTsv(parts[1])
            val contentHash = unescapeTsv(parts[2])
            val localUpdatedAt = parts[3].toLongOrNull() ?: continue
            val remoteModified = parts[4].toLongOrNull() ?: continue
            val lastSyncedAt = parts[5].toLongOrNull() ?: continue
            val deleted = when (parts[6]) {
                "1" -> true
                "0" -> false
                else -> continue
            }
            if (syncId.isBlank()) continue
            out[syncId] = RelaySnapshot(
                syncId = syncId,
                kind = kind,
                contentHash = contentHash,
                localUpdatedAt = localUpdatedAt,
                remoteModified = remoteModified,
                lastSyncedAt = lastSyncedAt,
                deleted = deleted,
            )
        }
        return out
    }

    fun saveSnapshots(file: File, snapshots: Map<String, RelaySnapshot>) {
        writeTextAtomic(
            file,
            snapshots.values.joinToString("\n") {
                listOf(
                    escapeTsv(it.syncId),
                    escapeTsv(it.kind),
                    escapeTsv(it.contentHash),
                    it.localUpdatedAt.toString(),
                    it.remoteModified.toString(),
                    it.lastSyncedAt.toString(),
                    if (it.deleted) "1" else "0",
                ).joinToString("\t")
            },
        )
    }

    private fun escapeTsv(value: String): String =
        value.replace("\\", "\\\\")
            .replace("\t", "\\t")
            .replace("\n", "\\n")
            .replace("\r", "\\r")

    private fun unescapeTsv(value: String): String {
        if ('\\' !in value) return value
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    '\\' -> sb.append('\\')
                    else -> sb.append(c).append(value[i + 1])
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
