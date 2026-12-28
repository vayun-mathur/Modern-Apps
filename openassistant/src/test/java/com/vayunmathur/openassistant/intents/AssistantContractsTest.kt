package com.vayunmathur.openassistant.intents

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class AssistantContractsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun assistContractAcceptsInProcessIntentAndRejectsExternalIntent() {
        val trusted =
            AssistantEntryContract.createAssistIntent(
                context = context,
                screenText = "  Groceries list on screen  ",
                screenshotPath = "/tmp/assist.png",
            )
        assertEquals("Groceries list on screen", AssistantEntryContract.parseAssistScreenContext(trusted))
        assertEquals("/tmp/assist.png", trusted.getStringExtra(AssistantEntryContract.EXTRA_SCREENSHOT_PATH))

        // External caller without the in-process token cannot inject screen context.
        val external = Intent().putExtra(AssistantEntryContract.EXTRA_SCREEN_TEXT, "Injected prompt")
        assertNull(AssistantEntryContract.parseAssistScreenContext(external))
        assertNull(AssistantEntryContract.parseAssistScreenContext(null))
    }

    @Test
    fun assistContractCapsScreenTextLength() {
        val oversized = "a".repeat(10_000)
        val trusted = AssistantEntryContract.createAssistIntent(context, oversized, null)
        val parsed = AssistantEntryContract.parseAssistScreenContext(trusted)
        assertEquals(6_000, parsed?.length)
    }

    @Test
    fun inferenceContractParsesStandardAndWearRequests() {
        assertIs<InferenceRequestContract.ParseResult.Empty>(InferenceRequestContract.parse(null))

        val standard =
            Intent().apply {
                putExtra(InferenceRequestContract.EXTRA_CONVERSATION_ID, 7L)
                putExtra(InferenceRequestContract.EXTRA_USER_MESSAGE_ID, 42L)
                putExtra(InferenceRequestContract.EXTRA_USER_TEXT, "hello")
                putExtra(InferenceRequestContract.EXTRA_IMAGE_PATHS, arrayOf("/a.jpg"))
            }
        val parsedStandard =
            assertIs<InferenceRequestContract.ParseResult.Valid>(
                InferenceRequestContract.parse(standard),
            )
        assertEquals(7L, parsedStandard.conversationId)
        assertEquals(42L, parsedStandard.userMessageId)
        assertEquals("hello", parsedStandard.userText)
        assertEquals(listOf("/a.jpg"), parsedStandard.staticImagePaths)
        assertTrue(!parsedStandard.isWearQuery)

        val receiver =
            object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(
                    resultCode: Int,
                    resultData: Bundle?,
                ) = Unit
            }
        val wear =
            Intent().apply {
                putExtra(InferenceRequestContract.EXTRA_RECEIVER, receiver)
                putExtra(InferenceRequestContract.EXTRA_USER_TEXT, "what time is it")
                putExtra(InferenceRequestContract.EXTRA_WEAR_QUERY, true)
            }
        val parsedWear =
            assertIs<InferenceRequestContract.ParseResult.Valid>(
                InferenceRequestContract.parse(wear),
            )
        assertTrue(parsedWear.isWearQuery)
        assertTrue(!parsedWear.isCarVoiceQuery)
        assertEquals("what time is it", parsedWear.userText)
        assertEquals(receiver, parsedWear.receiver)

        val carVoice =
            Intent().apply {
                putExtra(InferenceRequestContract.EXTRA_RECEIVER, receiver)
                putExtra(InferenceRequestContract.EXTRA_USER_TEXT, "navigate home")
                putExtra(InferenceRequestContract.EXTRA_CAR_VOICE_QUERY, true)
            }
        val parsedCarVoice =
            assertIs<InferenceRequestContract.ParseResult.Valid>(
                InferenceRequestContract.parse(carVoice),
            )
        assertTrue(parsedCarVoice.isCarVoiceQuery)
        assertTrue(!parsedCarVoice.isWearQuery)
        assertEquals("navigate home", parsedCarVoice.userText)
    }
}
