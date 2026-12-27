package com.vayunmathur.wallet.data

import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WalletMigrationTest {
    @Test
    fun migration1To2PreservesExistingPkpassRowAndPopulatesDefaults() =
        runBlocking {
            val tempFile = Files.createTempFile("wallet-mig-test", ".db").toFile()
            try {
                val driver = AndroidSQLiteDriver()
                val conn = driver.open(tempFile.absolutePath)
                try {
                    // Exact v1 schema from wallet/schemas/.../1.json
                    conn.execSQL(
                        """CREATE TABLE IF NOT EXISTS `Pass` (
                            `id` TEXT NOT NULL, `serialNumber` TEXT NOT NULL,
                            `passTypeIdentifier` TEXT NOT NULL, `kind` TEXT NOT NULL,
                            `organizationName` TEXT NOT NULL, `description` TEXT NOT NULL,
                            `logoText` TEXT NOT NULL, `fileName` TEXT NOT NULL,
                            `importedAt` INTEGER NOT NULL, `trust` TEXT NOT NULL,
                            `relevantDate` TEXT NOT NULL, `expirationDate` TEXT NOT NULL,
                            `backgroundColor` TEXT NOT NULL, `foregroundColor` TEXT NOT NULL,
                            `primaryFieldsJson` TEXT NOT NULL, `secondaryFieldsJson` TEXT NOT NULL,
                            `auxiliaryFieldsJson` TEXT NOT NULL, `backFieldsJson` TEXT NOT NULL,
                            `barcodeFormat` TEXT NOT NULL, `barcodeMessage` TEXT NOT NULL,
                            PRIMARY KEY(`id`)
                        )""",
                    )
                    conn.execSQL(
                        """INSERT INTO `Pass` VALUES (
                            'pass.a:1', '1', 'pass.a', 'BOARDING_PASS', 'Maproj Air',
                            'Flight 1', 'Maproj 1', '1.pkpass', 1786500000000, 'VERIFIED_MANIFEST',
                            '', '', '', '', '[]', '[]', '[]', '[]', 'PKBarcodeFormatQR', 'MSG-1'
                        )""",
                    )

                    WalletDatabase.MIGRATION_1_2.migrate(conn)

                    val stmt =
                        conn.prepare(
                            "SELECT id, source, isPinned, notes, balance, flightStatusJson " +
                                "FROM `Pass` WHERE id = 'pass.a:1'",
                        )
                    try {
                        assertTrue(stmt.step())
                        assertEquals("pass.a:1", stmt.getText(0))
                        assertEquals("PKPASS", stmt.getText(1))
                        assertEquals(0L, stmt.getLong(2))
                        assertEquals("", stmt.getText(3))
                        assertEquals("", stmt.getText(4))
                        assertEquals("", stmt.getText(5))
                    } finally {
                        stmt.close()
                    }
                } finally {
                    conn.close()
                }
            } finally {
                tempFile.delete()
            }
        }
}
