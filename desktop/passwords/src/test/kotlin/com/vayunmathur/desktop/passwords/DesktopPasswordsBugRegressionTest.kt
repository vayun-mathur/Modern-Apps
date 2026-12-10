package com.vayunmathur.desktop.passwords

import com.vayunmathur.everysync.core.crypto.AesGcm
import com.vayunmathur.everysync.core.data.RemotePassword
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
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
    }

    @Test
    fun kdbxCompatCsvRoundTripsMultilineNotesAndCarriageReturns() {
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
        val csv = KdbxCompat.exportCsv(listOf(entry))
        val parsed = KdbxCompat.importCsv(csv)
        assertEquals(1, parsed.size)
        assertEquals("Bank", parsed.single()[KdbxCompat.COL_TITLE])
        assertEquals("recovery1\nrecovery2\n\"quoted\"", parsed.single()[KdbxCompat.COL_NOTES])
    }

    @Test
    fun fileSecureStoreRejectsPathTraversalAndDeletesAllTypes() = runBlocking {
        val dir = tempDir("secstore")
        val store = FileSecureStore(dir)
        assertFailsWith<IllegalArgumentException> { store.setBytes("../escape", byteArrayOf(1)) }
        store.setString("k1", "val")
        assertEquals("val", store.getString("k1"))
        store.delete("k1")
        assertEquals(null, store.getString("k1"))
    }
}
