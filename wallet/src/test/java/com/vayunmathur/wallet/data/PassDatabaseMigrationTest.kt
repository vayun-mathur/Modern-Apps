package com.vayunmathur.wallet.data

import androidx.sqlite.SQLiteConnection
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
class PassDatabaseMigrationTest {
    @Test
    fun migration2To3PreservesExistingPassesAddsCardColumnsAndCreatesIdentityTable() =
        runBlocking {
            val tempFile = Files.createTempFile("wallet-mig-2-3", ".db").toFile()
            try {
                val conn = AndroidSQLiteDriver().open(tempFile.absolutePath)
                try {
                    seedV2Database(conn)
                    WalletDatabase.MIGRATION_2_3.migrate(conn)
                    assertMigratedPassRows(conn)
                    assertIdentityTableWorks(conn)
                } finally {
                    conn.close()
                }
            } finally {
                tempFile.delete()
            }
        }

    private fun seedV2Database(conn: SQLiteConnection) {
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
                `source` TEXT NOT NULL DEFAULT 'PKPASS', `isPinned` INTEGER NOT NULL DEFAULT 0,
                `notes` TEXT NOT NULL DEFAULT '', `balance` TEXT NOT NULL DEFAULT '',
                `flightStatusJson` TEXT NOT NULL DEFAULT '',
                PRIMARY KEY(`id`)
            )""",
        )
        conn.execSQL(
            """INSERT INTO `Pass` VALUES (
                'local.wallet.bcbp:BP1', 'BP1', 'local.wallet.bcbp', 'BOARDING_PASS', 'Maproj Air',
                'Flight to London', 'MA 101 · DXB → LHR', '', 1786500000000, 'SCANNED_BCBP',
                '2026-08-13T08:00:00Z', '2026-08-14T23:59:59Z', 'rgb(20, 80, 160)', 'rgb(255, 255, 255)',
                '[]', '[]', '[]', '[]', 'PKBarcodeFormatAztec', 'M1TEST', 'BCBP_BOARDING_PASS',
                1, 'Window seat', '', ''
            )""",
        )
        conn.execSQL(
            """INSERT INTO `Pass` VALUES (
                'local.wallet.loyalty:CARD1', 'CARD1', 'local.wallet.loyalty', 'STORE_CARD', 'Corner Market',
                'Corner Market · €30.00', 'Corner Market', '', 1786500000000, 'LOCAL_CARD',
                '', '', 'rgb(16, 128, 72)', 'rgb(255, 255, 255)',
                '[]', '[]', '[]', '[]', 'EAN13', '4006381333931', 'LOYALTY_CARD',
                0, '', '€30.00', ''
            )""",
        )
    }

    private fun assertMigratedPassRows(conn: SQLiteConnection) {
        val passStmt =
            conn.prepare(
                "SELECT id, organizationName, isPinned, cardCategory, balanceCurrency, cardPin, " +
                    "membershipTier, memberSinceDate FROM `Pass` ORDER BY id ASC",
            )
        try {
            assertTrue(passStmt.step())
            assertEquals("local.wallet.bcbp:BP1", passStmt.getText(0))
            assertEquals("Maproj Air", passStmt.getText(1))
            assertEquals(1L, passStmt.getLong(2))
            assertEquals("", passStmt.getText(3))
            assertEquals("", passStmt.getText(4))
            assertEquals("", passStmt.getText(5))
            assertEquals("", passStmt.getText(6))
            assertEquals("", passStmt.getText(7))
            assertTrue(passStmt.step())
            assertEquals("local.wallet.loyalty:CARD1", passStmt.getText(0))
        } finally {
            passStmt.close()
        }
    }

    private fun assertIdentityTableWorks(conn: SQLiteConnection) {
        conn.execSQL(
            """INSERT INTO `IdentityDocument` VALUES (
                'id-1', 'PASSPORT', 'Ada Lovelace', 'United Kingdom (GB)',
                '{"docKind":"PASSPORT","fullName":"Ada Lovelace"}',
                '', '', 1, '', 1786500000000, 1786500000000
            )""",
        )
        val idStmt = conn.prepare("SELECT id, type, title, isPinned FROM `IdentityDocument`")
        try {
            assertTrue(idStmt.step())
            assertEquals("id-1", idStmt.getText(0))
            assertEquals("PASSPORT", idStmt.getText(1))
            assertEquals("Ada Lovelace", idStmt.getText(2))
            assertEquals(1L, idStmt.getLong(3))
        } finally {
            idStmt.close()
        }
    }
}
