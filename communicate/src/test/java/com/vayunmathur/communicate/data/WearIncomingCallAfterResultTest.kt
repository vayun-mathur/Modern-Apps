package com.vayunmathur.communicate.data

import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearIncomingCall
import com.vayunmathur.library.wearlink.communicate.WearOpKind
import com.vayunmathur.library.wearlink.communicate.WearOpResult
import kotlin.test.Test
import kotlin.test.assertEquals

class WearIncomingCallAfterResultTest {

    @Test
    fun declineVerdictClearsOnlyTheCallItTargeted() {
        val callA = WearIncomingCall(callKey = "callA", displayName = "Alice", callId = "cid-A")
        val callB = WearIncomingCall(callKey = "callB", displayName = "Ben", callId = "cid-B")
        val callA2 = WearIncomingCall(callKey = "callA", displayName = "Alice", callId = "cid-A2")
        val declineA = WearCommOp(
            opId = "opA",
            kind = WearOpKind.DeclineCall,
            targetKey = "callA",
            callId = "cid-A",
        )
        val successA = WearOpResult("opA", WearOpKind.DeclineCall, success = true)
        // The targeted call is dismissed by its own verdict.
        assertEquals(null, incomingCallAfterResult(callA, listOf(declineA), successA))
        // Regression: call B arrived while opA's verdict was in flight; the
        // verdict for A must not dismiss B's ringing UI.
        assertEquals(callB, incomingCallAfterResult(callB, listOf(declineA), successA))
        // Regression: a second call from the SAME caller (callA, cid-A2) must not be
        // dismissed by a stale verdict targeting cid-A.
        assertEquals(callA2, incomingCallAfterResult(callA2, listOf(declineA), successA))
        // A non-terminal failed verdict, an unknown op, and a mismatched pending op
        // leave the current call untouched.
        assertEquals(
            callA,
            incomingCallAfterResult(
                callA,
                listOf(declineA),
                WearOpResult("opA", WearOpKind.DeclineCall, success = false),
            ),
        )
        // A terminal failure for the exact targeted call clears it (call already ended on phone).
        assertEquals(
            null,
            incomingCallAfterResult(
                callA,
                listOf(declineA),
                WearOpResult("opA", WearOpKind.DeclineCall, success = false, terminal = true),
            ),
        )
        assertEquals(callA, incomingCallAfterResult(callA, emptyList(), successA))
        assertEquals(
            callA,
            incomingCallAfterResult(
                callA,
                listOf(declineA.copy(kind = WearOpKind.MarkRead)),
                successA,
            ),
        )
    }

    @Test
    fun incomingCallUpdateClearsOverlayWhenPhoneLeavesIncoming() {
        val call1 = WearIncomingCall(callKey = "WhatsApp:alice", displayName = "Alice", active = true, callId = "c1")
        val call2 = WearIncomingCall(callKey = "WhatsApp:alice", displayName = "Alice", active = true, callId = "c2")

        // Phone clear matching callId clears the overlay.
        assertEquals(
            null,
            incomingCallAfterUpdate(
                call1,
                WearIncomingCall(callKey = "WhatsApp:alice", active = false, callId = "c1"),
            ),
        )
        // Phone clear with empty callKey clears the overlay.
        assertEquals(
            null,
            incomingCallAfterUpdate(call1, WearIncomingCall(callKey = "", active = false)),
        )
        // Stale clear for c1 arriving after c2 started must NOT clear c2.
        assertEquals(
            call2,
            incomingCallAfterUpdate(
                call2,
                WearIncomingCall(callKey = "WhatsApp:alice", active = false, callId = "c1"),
            ),
        )
    }
}
