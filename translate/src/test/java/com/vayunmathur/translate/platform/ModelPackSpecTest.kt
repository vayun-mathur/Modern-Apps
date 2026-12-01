package com.vayunmathur.translate.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The model-pack download specs must pin the exact on-disk size of every file,
 * not only its SHA-256: the launch gate checks the size beside the verified
 * marker so a truncated file left by an interrupted install is re-downloaded
 * instead of passing the gate and then failing to load forever. Regression:
 * both packs documented their verified sizes in comments but never pinned
 * them, so a short file with a stale verified marker read as downloaded.
 */
class ModelPackSpecTest {

    @Test
    fun `nllb pack pins the verified size of each stated file`() {
        val byFile = NllbModel.FILES.associateBy { it.fileName }
        assertEquals(2, byFile.size)
        // build/nllb600/nllb600.maml and build/nllb600/tokenizer.bin, as
        // verified for the SHA-256 pins in NllbModel.
        assertEquals(617_059_520L, byFile.getValue("nllb600/nllb600.maml").expectedBytes)
        assertEquals(3_849_114L, byFile.getValue("nllb600/tokenizer.bin").expectedBytes)
        for (item in NllbModel.FILES) {
            assertNotNull(item.expectedBytes, item.fileName)
        }
    }

    @Test
    fun `madlad pack pins the verified size of each stated file`() {
        val byFile = MadladModel.FILES.associateBy { it.fileName }
        assertEquals(2, byFile.size)
        // build/madlad400-q2k/madlad400.maml and tokenizer.bin, as verified
        // for the SHA-256 pins in MadladModel.
        assertEquals(1_015_713_728L, byFile.getValue("madlad400/madlad400.maml").expectedBytes)
        assertEquals(3_638_800L, byFile.getValue("madlad400/tokenizer.bin").expectedBytes)
        for (item in MadladModel.FILES) {
            assertNotNull(item.expectedBytes, item.fileName)
        }
    }
}
