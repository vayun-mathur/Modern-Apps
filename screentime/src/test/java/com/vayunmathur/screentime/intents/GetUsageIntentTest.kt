package com.vayunmathur.screentime.intents

import com.vayunmathur.library.intents.screentime.ScreentimeUsageQuery
import com.vayunmathur.library.util.AssistantIntent
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pins the assistant-intent contract the Screentime handler exposes. */
@RunWith(RobolectricTestRunner::class)
class GetUsageIntentTest {

    @Test fun queryDefaultsToTheFiveAppCap() {
        assertEquals(ScreentimeUsageQuery.MAX_TOP_APPS, ScreentimeUsageQuery().limit)
        assertEquals(5, ScreentimeUsageQuery.MAX_TOP_APPS)
    }

    @Test fun intentIsAnAssistantIntent() {
        assertTrue(GetUsageIntent() is AssistantIntent<*, *>)
    }
}
