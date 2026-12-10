package com.vayunmathur.speech.platform

import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
class SpeechBugFixRegressionTest {

    @Test
    fun `WhisperEngine close is terminal so late preload does not reload native handle`() {
        val engine = WhisperEngine(ApplicationProvider.getApplicationContext())
        engine.close()
        assertFalse(engine.preload())
        assertFalse(engine.isModelPresent())
    }
}
