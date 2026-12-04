package com.vayunmathur.findfamily.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure-JVM tests for the stock-OS platform backup contract
 * ([FindFamilyPlatformBackup]).
 *
 * The SQLCipher codec itself needs a device, so these tests pin the part
 * that decides what the backup payload may contain: the sanitize statement
 * list the codec executes verbatim against the plaintext export. If a
 * future edit lets a secret column, a link secret or the identity store
 * back into the platform payload, it fails here first.
 */
class PlatformBackupTest {

    @Test
    fun dbConfigsCarryHistoricDbName() {
        assertEquals("passwords-db", FindFamilyPlatformBackup.DB_NAME)
        assertEquals(
            listOf("passwords-db" to "pw"),
            FindFamilyPlatformBackup.dbConfigs("pw"),
        )
    }

    @Test
    fun sanitizeNullsEveryPairingSecretAndResetsPeopleToAwaitingRepair() {
        val statements = FindFamilyPlatformBackup.sanitizeStatements(ownUserId = null)
        val update = statements.single { it.startsWith("UPDATE `User`") }
        // Every per-pairing secret/trust column on the User row is cleared:
        // the legacy key, the cached peer bundle and both hidden pair IDs.
        for (column in listOf("encryptionKey", "pqcEncryptionKey", "inboundPairId", "outboundPairId")) {
            assertTrue("`$column` = NULL" in update, "expected $column nulled in: $update")
        }
        // Restored people are remembered contacts, not live pairings: no
        // location flows until the fingerprint-checked Add Person re-pair.
        assertTrue("`requestStatus` = 'AWAITING_REQUEST'" in update, update)
    }

    @Test
    fun sanitizeDeletesLinkSecretsAndTrackerRows() {
        val statements = FindFamilyPlatformBackup.sanitizeStatements(ownUserId = null)
        // A TemporaryLink's pqcSeed/pqcKey is its entire private secret:
        // copying the row copies key material, and a row without the secret
        // can never be re-shared, so links are recreated after restore.
        assertTrue("DELETE FROM `TemporaryLink`" in statements, "$statements")
        // Tracker private bundles live in the excluded identity DataStore,
        // so a restored tracker row could never decrypt its reports.
        assertTrue("DELETE FROM `User` WHERE `kind` = 'TRACKER'" in statements, "$statements")
    }

    @Test
    fun sanitizePreservesNonKeyUserContent() {
        val joined = FindFamilyPlatformBackup.sanitizeStatements(ownUserId = null)
            .joinToString("\n")
        // Waypoints, other people's location history and no-show watches
        // carry no key material and must survive untouched.
        assertFalse("Waypoint" in joined, joined)
        assertFalse("NoShowAlert" in joined, joined)
        assertFalse("DELETE FROM `LocationValue`" in joined, joined)
        // No destructive shortcut (dropping/truncating the people table
        // would throw the preserved content away with the secrets).
        assertFalse("DROP " in joined, joined)
        assertFalse("DELETE FROM `User`" in joined.replace("DELETE FROM `User` WHERE", ""), joined)
    }

    @Test
    fun sanitizeDropsOwnRowAndItsHistoryWhenOwnIdIsKnown() {
        val statements = FindFamilyPlatformBackup.sanitizeStatements(ownUserId = 4242L)
        // The restored device mints a new userid, so the old own row would
        // otherwise linger as a phantom contact.
        assertTrue("DELETE FROM `User` WHERE `id` = 4242" in statements, "$statements")
        assertTrue("DELETE FROM `LocationValue` WHERE `userid` = 4242" in statements, "$statements")
    }

    @Test
    fun sanitizeWithoutOwnIdDeletesNoPersonRow() {
        val statements = FindFamilyPlatformBackup.sanitizeStatements(ownUserId = null)
        assertFalse(
            statements.any { it.startsWith("DELETE FROM `User` WHERE `id`") },
            "$statements",
        )
        assertFalse(
            statements.any { it.startsWith("DELETE FROM `LocationValue`") },
            "$statements",
        )
    }
}
