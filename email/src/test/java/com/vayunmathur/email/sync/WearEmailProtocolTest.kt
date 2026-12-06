package com.vayunmathur.email.sync

import com.vayunmathur.library.wearlink.email.WearEmailMessage
import com.vayunmathur.library.wearlink.email.WearEmailOp
import com.vayunmathur.library.wearlink.email.WearEmailOpKind
import com.vayunmathur.library.wearlink.email.WearEmailProtocol
import com.vayunmathur.library.wearlink.email.buildWearEmailSnapshot
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WearEmailProtocolTest {
    @Test fun snapshotCapsAndOrder() {
        val msgs =
            (1..40).map {
                WearEmailMessage(
                    "a|INBOX|$it",
                    "a@x",
                    "INBOX",
                    it.toLong(),
                    "S$it",
                    "Sub $it",
                    it.toLong(),
                    false,
                    "b".repeat(5000),
                )
            }
        val snap = buildWearEmailSnapshot(msgs, 99)
        assertTrue(snap.messages.size <= WearEmailProtocol.MAX_MESSAGES)
        assertTrue(snap.truncated)
        assertEquals(40L, snap.messages.first().dateMillis)
        assertTrue(snap.messages.all { it.body.length <= WearEmailProtocol.MAX_BODY_CHARS })
    }

    @Test fun goldenOpJson() {
        val op = WearEmailOp(WearEmailOpKind.MARK_READ, "a|INBOX|7", "a@x", "INBOX", 7, true)
        val json = WearEmailProtocol.json.encodeToString(op)
        assertEquals(op, WearEmailProtocol.json.decodeFromString<WearEmailOp>(json))
    }

    @Test fun triggerHandler() {
        var pushed = false
        assertTrue(
            ConduitSyncTriggerHandler.handle("com.vayunmathur.watch.action.SYNC_TRIGGER", "email") {
                pushed =
                    true
            },
        )
        assertTrue(pushed)
        assertTrue(!ConduitSyncTriggerHandler.handle("com.vayunmathur.watch.action.SYNC_TRIGGER", "notes") {})
    }
}
