package com.vayunmathur.desktop.passwords

import com.vayunmathur.everysync.core.network.JvmRelayTransport
import com.vayunmathur.everysync.core.network.RelayTransport
import com.vayunmathur.everysync.core.network.appendRecords
import com.vayunmathur.everysync.core.network.pullRecords
import com.vayunmathur.everysync.core.network.recordChannel
import com.vayunmathur.everysync.core.platform.MemorySecureStore
import com.vayunmathur.everysync.core.platform.SecureStore
import com.vayunmathur.everysync.core.provider.SyncDriver
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.adapters.PasswordKind
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val AES_KEY_BYTES = 32

private val POSIX_SUPPORTED: Boolean =
    FileSystems.getDefault().supportedFileAttributeViews().contains("posix")

private val OWNER_RW_PERMS = PosixFilePermissions.fromString("rw-------")
private val OWNER_RWX_PERMS = PosixFilePermissions.fromString("rwx------")

internal fun isSafeId(id: String): Boolean =
    id.isNotBlank() &&
        id != "." &&
        id != ".." &&
        ".." !in id &&
        '/' !in id &&
        '\\' !in id &&
        ':' !in id &&
        '\u0000' !in id

internal fun requireSafeVaultId(vaultId: String) {
    require(isSafeId(vaultId)) { "invalid vaultId" }
}

internal fun ensurePrivateDir(dir: File): File {
    if (!dir.exists()) {
        if (POSIX_SUPPORTED) {
            Files.createDirectories(dir.toPath(), PosixFilePermissions.asFileAttribute(OWNER_RWX_PERMS))
        } else {
            dir.mkdirs()
        }
    }
    setOwnerOnlyPermissions(dir, isDir = true)
    return dir
}

private fun setOwnerOnlyPermissions(file: File, isDir: Boolean) {
    if (POSIX_SUPPORTED) {
        try {
            Files.setPosixFilePermissions(file.toPath(), if (isDir) OWNER_RWX_PERMS else OWNER_RW_PERMS)
            return
        } catch (_: UnsupportedOperationException) {
            // Fall back to File flags when mounted on a non-POSIX filesystem.
        } catch (_: IOException) {
            // Fall back to File flags.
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

internal fun writeBytesAtomic(file: File, bytes: ByteArray) {
    val dir = ensurePrivateDir(file.parentFile ?: File("."))
    val tmpPath: Path = if (POSIX_SUPPORTED) {
        try {
            Files.createTempFile(dir.toPath(), "es-", ".tmp", PosixFilePermissions.asFileAttribute(OWNER_RW_PERMS))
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

internal fun writeTextAtomic(file: File, text: String) =
    writeBytesAtomic(file, text.encodeToByteArray())

/**
 * File-backed [SecureStore] for the desktop shell's PQC identity + device id.
 * Keys persist as owner-only (`0600`) files under `dataDir/secure/<name>`
 * (bytes raw, strings UTF-8, longs decimal) with `onlyIfAbsent` honored
 * atomically.
 *
 * Failure contract: missing keys return null; I/O errors reading existing key
 * files propagate instead of masquerading as absent (returning null on failure
 * would mint a new PQC identity and orphan existing vaults). Corrupt decimal
 * values in [getLong] recover safely to null.
 *
 * NOTE: this is owner-only file persistence, not OS-keyring encryption — a
 * production desktop client wraps this in DPAPI / Keychain / libsecret.
 */
class FileSecureStore(dataDir: File) : SecureStore {
    private val dir = ensurePrivateDir(File(dataDir, "secure"))
    private val mutex = Mutex()

    private fun safeFile(name: String, suffix: String = ""): File {
        require(isSafeId(name)) { "invalid key name: $name" }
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
                writeBytesAtomic(f, value)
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
                writeTextAtomic(f, value)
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
            mutex.withLock { writeTextAtomic(safeFile(name, ".num"), value.toString()) }
        }
    }
}

/**
 * Drives the `passwords:<vaultId>` channel through the shared [SyncDriver]
 * over the shared [RelayTransport] (JVM: [JvmRelayTransport] with
 * [com.vayunmathur.everysync.core.network.JvmPqcCrypto] defaults).
 *
 * Cycle (mirrors `E2eeProvider.driveMerge`):
 *  1. Fold the FULL decrypted record log from 0 — tombstones included, last
 *     envelope per uid wins — into remote state (never a delta, so absence
 *     vs deletion stays decidable against the baseline).
 *  2. A failed pull (null) or a partially-undecryptable log aborts with zero
 *     writes — never merge a failure as empty (see `RelayMerge`).
 *  3. [SyncDriver.drive] merges against the vault's full local state +
 *     baseline, appends `remoteOut` BEFORE persisting locally, then applies
 *     the local half.
 *
 * Vault-key note: the caller supplies the epoch-0 32-byte AES-256 vault key.
 * Roster / key-epoch / ownership resolution is future work for the desktop
 * shell — shared vaults that rotated keys need that before this shell can read
 * them.
 */
class PasswordSync(
    private val transport: RelayTransport,
    private val dataDir: File,
) {
    data class SyncResult(val ok: Boolean, val passwords: Int, val passkeys: Int)

    companion object {
        fun channelFor(vaultId: String): String {
            requireSafeVaultId(vaultId)
            return recordChannel("passwords", vaultId)
        }

        /** Builds a transport with production JVM PQC + pinned HTTP defaults. */
        fun defaultTransport(store: SecureStore = MemorySecureStore()): JvmRelayTransport =
            JvmRelayTransport(store)
    }

    suspend fun syncOnce(vaultId: String, vaultKey: ByteArray): SyncResult {
        requireSafeVaultId(vaultId)
        if (vaultKey.size != AES_KEY_BYTES) return SyncResult(false, 0, 0)
        val vault = PasswordVault(dataDir, vaultId)
        val channel = channelFor(vaultId)
        val now = System.currentTimeMillis()

        // Null pull (any transport failure) or partial decrypt aborts — never merge a partial/failed log.
        val pulled = transport.pullRecords(channel, vaultKey, 0) ?: return SyncResult(false, 0, 0)
        if (pulled.undecryptable > 0) return SyncResult(false, 0, 0)

        val remote = pulled.items.mapNotNull { vault.parseRemote(it) }

        val ok = try {
            SyncDriver.drive(
                kind = PasswordKind,
                store = vault,
                remoteEntities = remote,
                appendRemote = { items -> transport.appendRecords(channel, vaultKey, items) != null },
                now = now,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            System.err.println("passwords sync failed for $vaultId (${e::class.simpleName})")
            return SyncResult(false, 0, 0)
        }
        if (!ok) return SyncResult(false, 0, 0)
        val local = try {
            vault.listLocal()
        } catch (e: CancellationException) {
            throw e
        } catch (e: LocalReadException) {
            System.err.println("passwords readback failed for $vaultId (${e::class.simpleName})")
            return SyncResult(false, 0, 0)
        }
        return SyncResult(true, local.count { !it.isPasskey }, local.count { it.isPasskey })
    }
}

/** Vault-key file helpers (`dataDir/vault-<vaultId>.key`, base64, owner-only 0600). */
object VaultKeyFile {
    fun fileFor(dataDir: File, vaultId: String): File {
        requireSafeVaultId(vaultId)
        return File(dataDir, "vault-$vaultId.key")
    }

    fun exists(dataDir: File, vaultId: String): Boolean = fileFor(dataDir, vaultId).exists()

    fun load(dataDir: File, vaultId: String): ByteArray? {
        val f = fileFor(dataDir, vaultId)
        if (!f.isFile) return null
        val raw = try {
            f.readText().trim().removeSurrounding("\"")
        } catch (_: IOException) {
            return null
        }
        return try {
            Base64.decode(raw).takeIf { it.size == AES_KEY_BYTES }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun save(dataDir: File, vaultId: String, key: ByteArray) {
        require(key.size == AES_KEY_BYTES) { "vault key must be $AES_KEY_BYTES bytes" }
        writeTextAtomic(fileFor(dataDir, vaultId), Base64.encode(key))
    }
}
