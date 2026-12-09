package com.vayunmathur.uniflix.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Playback failure mapping: every Media3 class must land on accurate,
 * provider-actionable text — never the generic sign-in fallback.
 */
class PlaybackErrorMappingTest {

    @Test fun decoderFailuresBlameDeviceCodecNotSignIn() {
        val text = playbackErrorText(4003, null, isDrm = false)
        assertTrue("cannot decode" in text, text)
        assertFalse("sign in" in text.lowercase(), text)
    }

    @Test fun audioTrackFailuresNameAudio() {
        val text = playbackErrorText(5001, null, isDrm = false)
        assertTrue("audio" in text.lowercase(), text)
        assertFalse("sign in" in text.lowercase(), text)
    }

    @Test fun remoteAndBehindLiveWindowAreNotGeneric() {
        assertTrue("server reported an error" in playbackErrorText(1001, null, isDrm = false))
        assertTrue("live window" in playbackErrorText(1002, null, isDrm = false))
        // Unnumbered 1xxx classes (e.g. 1006/1007) must not claim a sign-in problem.
        assertFalse("sign in" in playbackErrorText(1006, null, isDrm = false).lowercase())
        assertFalse("sign in" in playbackErrorText(1007, null, isDrm = false).lowercase())
    }

    @Test fun malformedContainerNamesCorruption() {
        assertTrue("malformed" in playbackErrorText(3001, null, isDrm = false))
    }

    @Test fun unlistedHttpStatusesAreMappedByClass() {
        assertTrue("400" in playbackErrorText(2004, 400, isDrm = false))
        assertTrue("paid plan" in playbackErrorText(2004, 402, isDrm = false))
        assertTrue("416" in playbackErrorText(2004, 416, isDrm = false))
        assertTrue("418" in playbackErrorText(2004, 418, isDrm = false))
    }

    @Test fun drmSubCodesSplitByCause() {
        assertTrue("expired" in playbackErrorText(6008, null, isDrm = true))
        assertTrue("no longer authorised" in playbackErrorText(6007, null, isDrm = true))
        assertTrue("provisioned" in playbackErrorText(6002, null, isDrm = true))
        assertTrue("Restart the device" in playbackErrorText(6006, null, isDrm = true))
        // A buried licence HTTP status still wins over the sub-code wording.
        assertTrue("HTTP 403" in playbackErrorText(6004, 403, isDrm = true))
    }

    @Test fun fallbackEligibilityIsLicenceHttpOrNetworkOnly() {
        assertTrue(isProviderFallbackEligible(6004, null, isDrm = true))
        assertTrue(isProviderFallbackEligible(2004, 403, isDrm = false))
        assertTrue(isProviderFallbackEligible(2001, null, isDrm = false))
        assertFalse(isProviderFallbackEligible(4003, null, isDrm = false))
        assertFalse(isProviderFallbackEligible(1002, null, isDrm = false))
        // Device-bound DRM failures fail on every provider: no fallback.
        assertFalse(isProviderFallbackEligible(6001, null, isDrm = true))
        assertFalse(isProviderFallbackEligible(6002, null, isDrm = true))
        assertFalse(isProviderFallbackEligible(6006, null, isDrm = true))
        assertFalse(isProviderFallbackEligible(6007, null, isDrm = true))
        // A buried HTTP status makes even those worth one provider switch.
        assertTrue(isProviderFallbackEligible(6002, 503, isDrm = true))
        assertEquals(
            true,
            PlaybackFailure(6004, null, isDrm = true, text = "x").providerFallbackEligible,
        )
        assertEquals(
            false,
            PlaybackFailure(4003, null, isDrm = false, text = "x").providerFallbackEligible,
        )
    }
}
