package com.vayunmathur.desktop.passwords

import com.vayunmathur.everysync.core.network.JvmRelayTransport
import com.vayunmathur.everysync.core.network.RelayTransport
import com.vayunmathur.everysync.core.network.appendRecords
import com.vayunmathur.everysync.core.network.pullRecords
import com.vayunmathur.everysync.core.network.recordChannel
import com.vayunmathur.everysync.core.platform.MemorySecureStore
import com.vayunmathur.everysync.core.platform.SecureStore
import com.vayunmathur.everysync.core.provider.SyncDriver
import com.vayunmathur.everysync.core.sync.adapters.PasswordKind
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.io.encoding.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun writeBytesAtomic(file: File, bytes: ByteArray) {
    val dir = file.parentFile ?: File(".")
    dir.mkdirs()
    val tmp = File.createTempFile("es-", ".tmp", dir)
    try {
        tmp.writeBytes(bytes)
        try {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}

internal fun writeTextAtomic(file: File, text: String) =
    writeBytesAtomic(file, text.encodeToByteArray())

/**
 * File-backed [SecureStore] for the desktop shell's PQC identity + device id.
 * Keys persist as files under `dataDir/secure/<name>` (bytes raw, strings
 * UTF-8, longs decimal) with `onlyIfAbsent` honored atomically.
 *
 * NOTE: this is persistence, not encryption — a production desktop client
 * would wrap this in DPAPI / Keychain / libsecret (see the `SecureStore`
 * contract in the shared core). Phase 2a keeps the plain-file form and
 * documents the gap.
 */
class FileSecureStore(dataDir: File) : SecureStore {
    private val dir = File(dataDir, "secure").apply { mkdirs() }
    private val mutex = Mutex()

    private fun safeFile(name: String, suffix: String = ""): File {
        require(name.isNotBlank() && name != "." && name != ".." &&
            '/' !in name && '\\' !in name && '\u0000' !in name) { "invalid key name: $name" }
        return File(dir, "$name$suffix")
    }

    override suspend fun getBytes(name: String): ByteArray? = mutex.withLock {
        val f = safeFile(name)
        if (f.isFile) runCatching { f.readBytes() }.getOrNull() else null
    }

    override suspend fun setBytes(name: String, value: ByteArray, onlyIfAbsent: Boolean) {
        mutex.withLock {
            val f = safeFile(name)
            if (onlyIfAbsent && f.isFile) return
            writeBytesAtomic(f, value)
        }
    }

    override suspend fun delete(name: String) {
        mutex.withLock {
            runCatching { safeFile(name).delete() }
            runCatching { safeFile(name, ".str").delete() }
            runCatching { safeFile(name, ".num").delete() }
        }
    }

    override suspend fun getString(name: String): String? = mutex.withLock {
        val f = safeFile(name, ".str")
        if (f.isFile) runCatching { f.readText() }.getOrNull() else null
    }

    override suspend fun setString(name: String, value: String, onlyIfAbsent: Boolean) {
        mutex.withLock {
            val f = safeFile(name, ".str")
            if (onlyIfAbsent && f.isFile) return
            writeTextAtomic(f, value)
        }
    }

    override suspend fun getLong(name: String): Long? = mutex.withLock {
        val f = safeFile(name, ".num")
        if (f.isFile) runCatching { f.readText().trim().toLong() }.getOrNull() else null
    }

    override suspend fun setLong(name: String, value: Long) {
        mutex.withLock { writeTextAtomic(safeFile(name, ".num"), value.toString()) }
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
 *  2. A failed pull (null) or a fully-undecryptable log aborts with zero
 *     writes — never merge a failure as empty (see `RelayMerge`).
 *  3. [SyncDriver.drive] merges against the vault's full local state +
 *     baseline, appends `remoteOut` BEFORE persisting locally, then applies
 *     the local half.
 *
 * Vault-key note: the caller supplies the epoch-0 vault key directly. Roster
 * / key-epoch / ownership resolution (`VaultRoster`, `VaultKeys`,
 * `OwnerTransfer`) is future work for the desktop shell — shared vaults that
 * rotated keys need that before this shell can read them.
 */
class PasswordSync(
    private val transport: RelayTransport,
    private val dataDir: File,
) {
    data class SyncResult(val ok: Boolean, val passwords: Int, val passkeys: Int)

    companion object {
        fun channelFor(vaultId: String): String = recordChannel("passwords", vaultId)

        /** Builds a transport with production JVM PQC + pinned HTTP defaults. */
        fun defaultTransport(store: SecureStore = MemorySecureStore()): JvmRelayTransport =
            JvmRelayTransport(store)
    }

    suspend fun syncOnce(vaultId: String, vaultKey: ByteArray): SyncResult {
        val vault = PasswordVault(dataDir, vaultId)
        val channel = channelFor(vaultId)
        val now = System.currentTimeMillis()

        // Null pull (any transport failure) or partial decrypt aborts — never merge a partial/failed log.
        val pulled = transport.pullRecords(channel, vaultKey, 0) ?: return SyncResult(false, 0, 0)
        if (pulled.undecryptable > 0) return SyncResult(false, 0, 0)

        val remote = pulled.items.mapNotNull { vault.parseRemote(it) }

        val ok = SyncDriver.drive(
            kind = PasswordKind,
            store = vault,
            remoteEntities = remote,
            appendRemote = { items -> transport.appendRecords(channel, vaultKey, items) != null },
            now = now,
        )
        if (!ok) return SyncResult(false, 0, 0)
        val local = vault.listLocal()
        return SyncResult(true, local.count { !it.isPasskey }, local.count { it.isPasskey })
    }
}

/** Vault-key file helpers (`dataDir/vault-<vaultId>.key`, base64). */
object VaultKeyFile {
    fun fileFor(dataDir: File, vaultId: String): File = File(dataDir, "vault-$vaultId.key")

    fun load(dataDir: File, vaultId: String): ByteArray? {
        val f = fileFor(dataDir, vaultId)
        if (!f.isFile) return null
        val raw = runCatching { f.readText().trim().removeSurrounding("\"") }.getOrNull() ?: return null
        return runCatching { Base64.decode(raw) }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    fun save(dataDir: File, vaultId: String, key: ByteArray) {
        writeTextAtomic(fileFor(dataDir, vaultId), Base64.encode(key))
    }
}
