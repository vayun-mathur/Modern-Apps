package com.vayunmathur.globalesim.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EsimActivationCodeTest {
    @Test
    fun bareMatchingIdGetsFullPrefix() {
        assertEquals(
            "LPA:1\$smdp.example\$TN123",
            buildActivationCode("TN123", "smdp.example"),
        )
    }

    @Test
    fun wellFormedCodePassesThrough() {
        assertEquals(
            "LPA:1\$smdp.example\$TN123",
            buildActivationCode("LPA:1\$smdp.example\$TN123", "smdp.example"),
        )
    }

    @Test
    fun blankOrIncompletePartsYieldNoCode() {
        // Regression: ProfileDto defaults activation_code/smdp_address to ""
        // when the server omits them (a just-created profile has neither
        // yet), and the builder used to fabricate a string anyway — e.g.
        // "LPA:1$smdp.example$" with an empty matching ID, or "LPA:1$$TN123"
        // with an empty SM-DP+ — which the Install button then handed to the
        // system installer, landing the user on a dead-end manual-entry page.
        // No complete code can be built from blank parts, so there is none.
        assertNull(buildActivationCode("", "smdp.example"))
        assertNull(buildActivationCode("   ", "smdp.example"))
        assertNull(buildActivationCode("", ""))
        assertNull(buildActivationCode("TN123", ""))
        // Well-formed shape, but a payload segment is empty.
        assertNull(buildActivationCode("LPA:1\$smdp.example\$", "smdp.example"))
        assertNull(buildActivationCode("LPA:1\$\$TN123", "smdp.example"))
        // Two segments whose host is not our SM-DP+: nothing to split, and a
        // bare "LPA:1$<tail>" passthrough would be missing a segment.
        assertNull(buildActivationCode("LPA:1\$other.exampleTN123", "smdp.example"))
    }

    @Test
    fun fusedSmdpAndMatchingIdAreSplit() {
        // The exact shape seen in the broken handoff: one `$` missing.
        assertEquals(
            "LPA:1\$consumer.e-sim.global\$TN2026021619282618FF23C5",
            buildActivationCode(
                "LPA:1\$consumer.e-sim.globalTN2026021619282618FF23C5",
                "consumer.e-sim.global",
            ),
        )
    }

    @Test
    fun rejectsQueryDelimitersAndControlChars() {
        assertNull(buildActivationCode("TN123&extra=1", "smdp.example"))
        assertNull(buildActivationCode("TN123#frag", "smdp.example"))
        assertNull(buildActivationCode("TN123?q=1", "smdp.example"))
        assertNull(buildActivationCode("TN 123", "smdp.example"))
        assertNull(buildActivationCode("TN1\n23", "smdp.example"))
        assertNull(buildActivationCode("TN1\u000023", "smdp.example"))
    }
}
