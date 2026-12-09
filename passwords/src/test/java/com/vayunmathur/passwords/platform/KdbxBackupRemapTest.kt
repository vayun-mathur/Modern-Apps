package com.vayunmathur.passwords.platform

import com.vayunmathur.passwords.data.PASSKEY_LINK_DETACHED
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.sync.EntryMapper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KdbxBackupRemapTest {
    @Test
    fun remapsManualPasskeyLinksClearsDanglingLinksAndSkipsTombstones() {
        val pw =
            Password(
                id = 1,
                name = "Example",
                username = "alice",
                password = "secret",
                syncId = "old-pw-sync",
                updatedAt = 1_700_000_000_000L,
            )
        val linkedPk =
            Passkey(
                id = 10,
                rpId = "example.com",
                rpName = "Example",
                credentialId = "cred-linked",
                userId = "user-1",
                userName = "alice",
                privateKeyBytes = byteArrayOf(1, 2, 3),
                creationTime = 1_700_000_000_000L,
                lastUsedTime = 1_700_000_000_000L,
                linkedPasswordSyncId = "old-pw-sync",
                syncId = "old-pk-1",
                updatedAt = 1_700_000_000_000L,
            )
        val detachedPk =
            linkedPk.copy(
                id = 11,
                credentialId = "cred-detached",
                linkedPasswordSyncId = PASSKEY_LINK_DETACHED,
                syncId = "old-pk-2",
            )
        val danglingPk =
            linkedPk.copy(
                id = 12,
                credentialId = "cred-dangling",
                linkedPasswordSyncId = "deleted-pw-sync",
                syncId = "old-pk-3",
            )
        val tombstone =
            mapOf(
                EntryMapper.FIELD_SYNC_ID to "gone-sync",
                EntryMapper.FIELD_TYPE to "tombstone",
                EntryMapper.FIELD_TOMBSTONE to EntryMapper.TOMBSTONE_VALUE,
                EntryMapper.FIELD_MODIFIED to "1700000000000",
            )

        var counter = 0
        val (passwords, passkeys) =
            remapBackupEntries(
                listOf(
                    EntryMapper.toFields(pw),
                    EntryMapper.toFields(linkedPk),
                    EntryMapper.toFields(detachedPk),
                    EntryMapper.toFields(danglingPk),
                    tombstone,
                ),
                nextSyncId = { "fresh-${++counter}" },
            )

        // Tombstone must not be imported as a blank password row.
        assertEquals(1, passwords.size)
        val importedPw = passwords.single()
        assertEquals("fresh-1", importedPw.syncId)

        assertEquals(3, passkeys.size)
        val byCred = passkeys.associateBy { it.credentialId }
        // Manual link to an exported password remaps to the password's fresh syncId.
        assertEquals("fresh-1", byCred.getValue("cred-linked").linkedPasswordSyncId)
        // Explicit detach marker is preserved.
        assertEquals(PASSKEY_LINK_DETACHED, byCred.getValue("cred-detached").linkedPasswordSyncId)
        // Dangling link to an absent password resets to null (auto-match) instead of orphaning.
        assertNull(byCred.getValue("cred-dangling").linkedPasswordSyncId)
    }
}
