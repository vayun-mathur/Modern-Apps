package com.vayunmathur.securemail.sync

import com.vayunmathur.library.wearlink.securemail.WearSecureMailOp
import com.vayunmathur.library.wearlink.securemail.WearSecureMailOpKind
import com.vayunmathur.library.wearlink.securemail.WearSecureMailProtocol
import com.vayunmathur.library.wearlink.securemail.WearSecureMessage
import com.vayunmathur.library.wearlink.securemail.buildWearSecureMailSnapshot
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WearSecureMailProtocolTest {
    @Test fun snapshotIsMetadataOnlyAndCapped() {
        val msgs =
            (1..40).map {
                WearSecureMessage(
                    "m$it",
                    "sender$it@example.com",
                    it.toLong(),
                    false,
                    "INBOX",
                    true,
                    false,
                )
            }
        val snap = buildWearSecureMailSnapshot(msgs, 99)
        assertTrue(snap.messages.size <= WearSecureMailProtocol.MAX_MESSAGES)
        assertEquals(40L, snap.messages.first().dateMillis)
        // No subject/body fields exist on the wire type by design.
        val json = WearSecureMailProtocol.json.encodeToString(snap)
        assertTrue(!json.contains("subject") && !json.contains("body\""))
    }

    @Test fun goldenOpJson() {
        val op = WearSecureMailOp(WearSecureMailOpKind.MARK_READ, "m7", true)
        assertEquals(
            op,
            WearSecureMailProtocol.json.decodeFromString<WearSecureMailOp>(
                WearSecureMailProtocol.json.encodeToString(op),
            ),
        )
    }

    @Test fun triggerHandler() {
        var pushed = false
        assertTrue(
            ConduitSyncTriggerHandler.handle("com.vayunmathur.watch.action.SYNC_TRIGGER", "securemail") {
                pushed =
                    true
            },
        )
        assertTrue(pushed)
    }
}
