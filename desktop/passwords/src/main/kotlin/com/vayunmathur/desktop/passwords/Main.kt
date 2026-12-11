package com.vayunmathur.desktop.passwords

import java.io.File
import java.security.SecureRandom
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

private const val ENV_VAULT_KEY_B64 = "EVERYSYNC_VAULT_KEY_B64"

/**
 * Desktop Passwords JVM shell entry point (Phase 2a).
 *
 * Syncs the passwords channel (`passwords:<vaultId>`) once through the
 * shared [PasswordSync] driver, then prints counts. No Compose UI yet — the
 * UI lands after the core proves.
 *
 * Usage: `:desktop:passwords:run --args="<vaultId> [vaultKeyB64] [dataDir]"`
 *
 * The vault key resolves as: explicit arg → `EVERYSYNC_VAULT_KEY_B64` env →
 * `vault-<vaultId>.key` in the data dir → fresh random key (saved with 0600
 * permissions for next run). Existing corrupt key files are never overwritten.
 */
fun main(args: Array<String>) {
    if (args.isEmpty()) {
        System.err.println("usage: desktop-passwords <vaultId> [vaultKeyB64] [dataDir]")
        return
    }
    val vaultId = args[0]
    if (!isSafeId(vaultId)) {
        System.err.println("error: invalid vaultId")
        return
    }
    val dataDir = try {
        ensurePrivateDir(File(args.getOrElse(2) { defaultDataDir() }))
    } catch (e: Exception) {
        System.err.println("error: unable to prepare data directory (${e::class.simpleName})")
        return
    }
    val vaultKey = resolveVaultKey(args.getOrNull(1), System.getenv(ENV_VAULT_KEY_B64), dataDir, vaultId) ?: return
    val result = try {
        runBlocking {
            val transport = PasswordSync.defaultTransport(FileSecureStore(dataDir))
            if (!transport.init()) {
                System.err.println("error: relay unavailable (register failed)")
                return@runBlocking null
            }
            PasswordSync(transport, dataDir).syncOnce(vaultId, vaultKey)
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
    println("passwords: ok=${result.ok} passwords=${result.passwords} passkeys=${result.passkeys}")
}

internal fun resolveVaultKey(
    arg: String?,
    envKeyB64: String?,
    dataDir: File,
    vaultId: String,
): ByteArray? {
    val supplied = arg ?: envKeyB64
    if (supplied != null) {
        val decoded = decodeVaultKey(supplied)
        if (decoded == null) {
            System.err.println("error: vault key must be valid base64 encoding $AES_KEY_BYTES bytes")
        }
        return decoded
    }
    if (VaultKeyFile.exists(dataDir, vaultId)) {
        val loaded = VaultKeyFile.load(dataDir, vaultId)
        if (loaded == null) {
            System.err.println(
                "error: existing vault key file is corrupt or unreadable (refusing to overwrite)",
            )
        }
        return loaded
    }
    val fresh = ByteArray(AES_KEY_BYTES).also { SecureRandom().nextBytes(it) }
    return try {
        VaultKeyFile.save(dataDir, vaultId, fresh)
        println("note: generated fresh vault key at ${VaultKeyFile.fileFor(dataDir, vaultId)}")
        fresh
    } catch (e: Exception) {
        fresh.fill(0)
        System.err.println("error: failed to save fresh vault key (${e::class.simpleName})")
        null
    }
}

internal fun decodeVaultKey(raw: String): ByteArray? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    return try {
        Base64.decode(trimmed).takeIf { it.size == AES_KEY_BYTES }
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun defaultDataDir(): String {
    val home = System.getProperty("user.home") ?: "."
    return File(File(home, ".everysync"), "passwords").absolutePath
}
