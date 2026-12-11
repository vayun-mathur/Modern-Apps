package com.vayunmathur.desktop.passwords

import com.vayunmathur.everysync.core.crypto.AesGcm
import com.vayunmathur.everysync.core.data.RemotePassword
import com.vayunmathur.everysync.core.passwords.EntryMapper
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelaySnapshot
import java.io.File
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class DesktopPasswordsBugRegressionTest {

    private fun tempDir(prefix: String): File =
        File(System.getProperty("java.io.tmpdir"), "$prefix-${System.nanoTime()}").apply { mkdirs() }

    @Test
    fun vaultKeyFileSaveAndLoadRoundTripsAndReadsLegacyQuotedForm() {
        val dir = tempDir("vaultkey")
        val key = AesGcm.newContentKey()
        VaultKeyFile.save(dir, "v1", key)
        val loaded = VaultKeyFile.load(dir, "v1")
        assertNotNull(loaded)
        assertContentEquals(key, loaded)

        // Legacy quoted file written by older versions still loads cleanly.
        val f = VaultKeyFile.fileFor(dir, "v2")
        f.writeText("\"" + VaultKeyFile.fileFor(dir, "v1").readText().trim() + "\"")
        assertContentEquals(key, VaultKeyFile.load(dir, "v2"))

        // Non-32-byte keys are rejected on save and load.
        assertFailsWith<IllegalArgumentException> { VaultKeyFile.save(dir, "v3", byteArrayOf(1, 2, 3)) }
        VaultKeyFile.fileFor(dir, "v3").writeText("AQID")
        assertNull(VaultKeyFile.load(dir, "v3"))
    }

    @Test
    fun resolveVaultKeyRefusesToOverwriteCorruptKeyFile() {
        val dir = tempDir("vaultkey-corrupt")
        val keyFile = VaultKeyFile.fileFor(dir, "v1")
        keyFile.writeText("!!!corrupt-key-material!!!")

        val resolved = resolveVaultKey(arg = null, envKeyB64 = null, dataDir = dir, vaultId = "v1")
        assertNull(resolved)
        assertEquals("!!!corrupt-key-material!!!", keyFile.readText())
    }

    @Test
    fun kdbxCompatCsvRoundTripsMultilineNotesCarriageReturnsAndBom() {
        val entry = RemotePassword(
            uid = "pw1",
            name = "Bank",
            username = "ada",
            email = "ada@example.com",
            password = "s3cret,pw",
            note = "recovery1\nrecovery2\n\"quoted\"",
            websites = listOf("https://bank.example"),
            updatedAt = 1_700_000_000_000L,
        )
        val csv = "\uFEFF" + KdbxCompat.exportCsv(listOf(entry))
        val parsed = KdbxCompat.importCsv(csv)
        assertEquals(1, parsed.size)
        assertEquals("Bank", parsed.single()[KdbxCompat.COL_TITLE])
        assertEquals("recovery1\nrecovery2\n\"quoted\"", parsed.single()[KdbxCompat.COL_NOTES])

        // Blank otp falls back to TOTP Seed instead of keeping whitespace.
        val fromBlankOtp = assertNotNull(
            KdbxCompat.fromFields(
                mapOf(
                    EntryMapper.FIELD_SYNC_ID to "pw2",
                    KdbxCompat.COL_TITLE to "Mail",
                    KdbxCompat.COL_OTP to "   ",
                    KdbxCompat.COL_TOTP_SEED to "SEED1234",
                ),
                now = 1L,
            ),
        )
        assertEquals("SEED1234", fromBlankOtp.totpSecret)
    }

    @Test
    fun fileSecureStoreRejectsPathTraversalDeletesAllTypesAndPropagatesIoErrors(): Unit = runBlocking {
        val dir = tempDir("secstore")
        val store = FileSecureStore(dir)
        assertFailsWith<IllegalArgumentException> { store.setBytes("../escape", byteArrayOf(1)) }
        store.setString("k1", "val")
        assertEquals("val", store.getString("k1"))
        store.delete("k1")
        assertEquals(null, store.getString("k1"))

        // Corrupt decimal value in getLong recovers safely to null.
        File(File(dir, "secure"), "badnum.num").writeText("not-a-number")
        assertNull(store.getLong("badnum"))

        // Unreadable/non-file entry in getBytes throws IOException instead of returning null.
        File(File(dir, "secure"), "dirkey").mkdirs()
        assertFailsWith<IOException> { store.getBytes("dirkey") }
    }

    @Test
    fun vaultRejectsTraversalAndMismatchAndRedactsSecretsOnCorruptRead() = runBlocking {
        val dir = tempDir("pw-security")
        assertFailsWith<IllegalArgumentException> { PasswordVault(dir, "../escape") }
        assertFailsWith<IllegalArgumentException> { VaultKeyFile.fileFor(dir, "a/b") }

        val vault = PasswordVault(dir, "v1")
        assertFailsWith<IllegalArgumentException> { vault.listLocal("v2") }

        val storeFile = File(dir, "passwords-v1.json")
        storeFile.writeText("""[{"uid":"pw1","password":"TOP_SECRET_VALUE_999"""")
        val ex = assertFailsWith<LocalReadException> { vault.listLocal("v1") }
        assertFalse(ex.message.orEmpty().contains("TOP_SECRET_VALUE_999"))
        assertFalse(vault.listLocalOk)
        // Corrupt file is preserved on disk, never clobbered.
        assertTrue(storeFile.readText().contains("TOP_SECRET_VALUE_999"))

        // Corrupt snapshot file (invalid UTF-8 + malformed rows) recovers cleanly.
        val snapFile = File(dir, "snapshots-password-v1.tsv")
        snapFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x0A))
        assertTrue(vault.loadBaseline().isEmpty())

        // Valid snapshots with special characters round-trip via TSV escaping.
        val snap = RelaySnapshot("id\t1", "password", "hash\\1", 10L, 20L, 30L, false)
        vault.saveSnapshots(listOf(snap))
        assertEquals(snap, vault.loadBaseline()["id\t1"])
    }

    @Test
    fun sensitiveFilesUseOwnerOnlyPosixPermissions() = runBlocking {
        if (!FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) return@runBlocking
        val dir = tempDir("pw-perms")
        val key = AesGcm.newContentKey()
        VaultKeyFile.save(dir, "v1", key)
        val store = FileSecureStore(dir)
        store.setBytes("pqcPriv", byteArrayOf(1, 2, 3))
        val vault = PasswordVault(dir, "v1")
        vault.upsert("v1", RemotePassword(uid = "pw1", name = "Bank", password = "pw", updatedAt = 1L))

        val keyPath = VaultKeyFile.fileFor(dir, "v1").toPath()
        val privPath = File(File(dir, "secure"), "pqcPriv").toPath()
        val vaultPath = File(dir, "passwords-v1.json").toPath()
        val secDirPath = File(dir, "secure").toPath()
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(keyPath)))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(privPath)))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(vaultPath)))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(secDirPath)))
    }
}
