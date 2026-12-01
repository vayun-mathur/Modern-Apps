package com.vayunmathur.communicate.wear.data

import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearIncomingCall
import com.vayunmathur.library.wearlink.communicate.WearOpKind
import com.vayunmathur.library.wearlink.communicate.WearOpResult
import kotlin.test.Test
import kotlin.test.assertEquals

class WearIncomingCallAfterResultTest {

    @Test
    fun declineVerdictClearsOnlyTheCallItTargeted() {
        val callA = WearIncomingCall(callKey = "callA", displayName = "Alice")
        val callB = WearIncomingCall(callKey = "callB", displayName = "Ben")
        val declineA = WearCommOp(
            opId = "opA", kind = WearOpKind.DeclineCall, targetKey = "callA",
        )
        val successA = WearOpResult("opA", WearOpKind.DeclineCall, success = true)
        // The targeted call is dismissed by its own verdict.
        assertEquals(null, incomingCallAfterResult(callA, listOf(declineA), successA))
        // Regression: call B arrived while opA's verdict was in flight; the
        // verdict for A must not dismiss B's ringing UI.
        assertEquals(callB, incomingCallAfterResult(callB, listOf(declineA), successA))
        // A failed verdict, an unknown op, and a mismatched pending op also
        // leave the current call untouched.
        assertEquals(
            callA,
            incomingCallAfterResult(
                callA, listOf(declineA),
                WearOpResult("opA", WearOpKind.DeclineCall, success = false),
            ),
        )
        assertEquals(callA, incomingCallAfterResult(callA, emptyList(), successA))
        assertEquals(
            callA,
            incomingCallAfterResult(
                callA, listOf(declineA.copy(kind = WearOpKind.MarkRead)), successA,
            ),
        )
    }
}
