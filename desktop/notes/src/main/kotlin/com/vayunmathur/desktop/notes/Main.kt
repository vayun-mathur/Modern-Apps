package com.vayunmathur.desktop.notes

import com.vayunmathur.desktop.notes.systemsinks.FileStoreIo
import java.io.File
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

private const val ENV_VAULT_KEY_B64 = "EVERYSYNC_VAULT_KEY_B64"

/**
 * Desktop Notes JVM shell entry point (Phase 2b).
 *
 * Syncs the notes channel (`notes:<vaultId>`), the todos channel
 * (`todos:<vaultId>`), and referenced image blobs once through the shared
 * [NoteSync] driver, then prints counts. The Windows todos-view
 * ([TodoView.todosAsNotes]) renders inside the Notes UI; writes flow back
 * through the same todos channel.
 *
 * Usage: `:desktop:notes:run --args="<vaultId> [vaultKeyB64] [dataDir]"`
 *
 * Vault-key note: accepts the epoch-0 32-byte AES-256 vault key as base64 via
 * arg 2 or `EVERYSYNC_VAULT_KEY_B64`. Device PQC identity persists under
 * `dataDir/secure/` with owner-only (`0600`) permissions.
 */
fun main(args: Array<String>) {
    if (args.isEmpty()) {
        System.err.println("usage: desktop-notes <vaultId> <vaultKeyB64> [dataDir]")
        return
    }
    val vaultId = args[0]
    if (!FileStoreIo.isSafeId(vaultId)) {
        System.err.println("error: invalid vaultId")
        return
    }
    val keyRaw = args.getOrNull(1) ?: System.getenv(ENV_VAULT_KEY_B64)
    if (keyRaw == null) {
        System.err.println("usage: desktop-notes <vaultId> <vaultKeyB64> [dataDir] (or set $ENV_VAULT_KEY_B64)")
        return
    }
    val vaultKey = decodeVaultKey(keyRaw)
    if (vaultKey == null) {
        System.err.println("error: vaultKeyB64 must be valid base64 encoding ${FileStoreIo.AES_KEY_BYTES} bytes")
        return
    }
    val dataDir = try {
        FileStoreIo.ensurePrivateDir(File(args.getOrElse(2) { defaultDataDir() }))
    } catch (e: Exception) {
        vaultKey.fill(0)
        System.err.println("error: unable to prepare data directory (${e::class.simpleName})")
        return
    }
    val result = try {
        runBlocking {
            val transport = NoteSync.defaultTransport(FileSecureStore(dataDir))
            if (!transport.init()) {
                System.err.println("error: relay unavailable (register failed)")
                return@runBlocking null
            }
            val sync = NoteSync(transport, dataDir, FileBlobStore(dataDir, vaultId))
            sync.syncOnce(vaultId, vaultKey)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: UnsatisfiedLinkError) {
        System.err.println("error: native crypto library unavailable (${e::class.simpleName})")
        return
    } catch (e: Exception) {
        System.err.println("error: sync failed (${e::class.simpleName})")
        return
    } finally {
        vaultKey.fill(0)
    }
    if (result == null) return
    println("notes: ok=${result.notes.ok} local=${result.notes.localCount}")
    println("todos: ok=${result.todos.ok} local=${result.todos.localCount} view=${result.todosViewCount}")
    val blobs = result.blobs
    if (blobs == null) {
        println("blobs: skipped")
    } else {
        println("blobs: ok=${blobs.ok} pulled=${blobs.pulled} pushed=${blobs.pushed} deleted=${blobs.deleted}")
    }
}

internal fun decodeVaultKey(raw: String): ByteArray? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    return try {
        Base64.decode(trimmed).takeIf { it.size == FileStoreIo.AES_KEY_BYTES }
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun defaultDataDir(): String {
    val home = System.getProperty("user.home") ?: "."
    return File(File(home, ".everysync"), "notes").absolutePath
}
