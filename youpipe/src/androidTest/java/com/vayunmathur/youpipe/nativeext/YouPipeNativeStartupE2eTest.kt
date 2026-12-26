package com.vayunmathur.youpipe.nativeext

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.youpipe.platform.parseSponsorBlockV5Response
import com.vayunmathur.youpipe.platform.parseTitleT5Response
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies the Rust JNI native library (`libyoupipe_extractor.so`) loads on device
 * and both bundled on-device AI models (`youpipe_sb_v5.bin` and `youpipe_title_t5_v5.bin`)
 * initialize and run inference cleanly without crashing.
 */
@RunWith(AndroidJUnit4::class)
class YouPipeNativeStartupE2eTest {

    @Test
    fun nativeLibrary_isAvailable_andLoadsBothAiModelsAndRunsInference() {
        assertTrue("libyoupipe_extractor.so failed to load", YouPipeNative.available)

        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val sbBytes = assets.open(SB_V5_ASSET).use { it.readBytes() }
        assertTrue("youpipe_sb_v5.bin asset was empty", sbBytes.isNotEmpty())
        assertTrue(
            "YouPipeNative.initSponsorBlockModel returned false",
            YouPipeNative.initSponsorBlockModel(sbBytes),
        )

        val sbRequest =
            """{"title":"Deterministic Test Video","channel":"Test Channel","duration_sec":120.0,"chapters":[],"cues":[{"start_sec":0.0,"end_sec":5.0,"text":"Welcome back to another hardware overview."}]}"""
        val sbRawResponse = YouPipeNative.detectSponsorSegmentsJson(sbRequest)
        val sbSegments = parseSponsorBlockV5Response(sbRawResponse)
        assertNotNull("SponsorBlock v5 inference returned invalid/error envelope: $sbRawResponse", sbSegments)

        val titleBytes = assets.open(TITLE_T5_ASSET).use { it.readBytes() }
        assertTrue("youpipe_title_t5_v5.bin asset was empty", titleBytes.isNotEmpty())
        assertTrue(
            "YouPipeNative.initTitleModel returned false",
            YouPipeNative.initTitleModel(titleBytes),
        )

        val titleRequest =
            """{"orig_title":"How to build a bookshelf in one weekend","channel":"Woodshop","chapters":[],"opening":""}"""
        val titleRawResponse = YouPipeNative.rewriteTitleJson(titleRequest)
        val titleResult = parseTitleT5Response(titleRawResponse)
        assertNotNull("Title T5 v5 inference returned invalid/error envelope: $titleRawResponse", titleResult)
        assertTrue(
            "gateProb out of [0, 1] range: ${titleResult!!.gateProb}",
            titleResult.gateProb in 0f..1f,
        )
    }

    @Test
    fun nativeModelInit_rejectsMalformedBytesCleanly() {
        assertTrue("libyoupipe_extractor.so failed to load", YouPipeNative.available)
        assertFalse(
            "initSponsorBlockModel must reject invalid bytes",
            YouPipeNative.initSponsorBlockModel(byteArrayOf(0, 1, 2, 3)),
        )
        assertFalse(
            "initTitleModel must reject invalid bytes",
            YouPipeNative.initTitleModel(byteArrayOf(0, 1, 2, 3)),
        )
    }

    private companion object {
        const val SB_V5_ASSET = "youpipe_sb_v5.bin"
        const val TITLE_T5_ASSET = "youpipe_title_t5_v5.bin"
    }
}
