package com.vayunmathur.translate.intents

import android.content.Intent
import android.net.Uri
import com.vayunmathur.library.intents.translate.TRANSLATE_MAX_INPUT_CHARS
import com.vayunmathur.library.intents.translate.TranslateQuery
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class LaunchIntentContractTest {
    @Test
    fun `processText extracts valid text and ignores non-process actions or blank`() {
        val valid = Intent(Intent.ACTION_PROCESS_TEXT).putExtra(Intent.EXTRA_PROCESS_TEXT, "hello world")
        assertEquals("hello world", LaunchIntentContract.processText(valid))
        assertNull(LaunchIntentContract.processText(null))
        assertNull(LaunchIntentContract.processText(Intent(Intent.ACTION_MAIN)))
        assertNull(
            LaunchIntentContract.processText(
                Intent(Intent.ACTION_PROCESS_TEXT).putExtra(Intent.EXTRA_PROCESS_TEXT, "   "),
            ),
        )
    }

    @Test
    fun `processText ignores recents replay and strips NUL chars`() {
        val replay =
            Intent(Intent.ACTION_PROCESS_TEXT)
                .putExtra(Intent.EXTRA_PROCESS_TEXT, "stale")
                .addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertNull(LaunchIntentContract.processText(replay))

        val withNulls =
            Intent(Intent.ACTION_PROCESS_TEXT)
                .putExtra(Intent.EXTRA_PROCESS_TEXT, "hel\u0000lo")
        assertEquals("hello", LaunchIntentContract.processText(withNulls))
    }

    @Test
    fun `processText caps overlong input without splitting surrogate pairs`() {
        val emoji = "\uD83D\uDE00"
        val prefix = "a".repeat(LaunchIntentContract.MAX_PROCESS_TEXT_CHARS - 1)
        val overlong =
            Intent(Intent.ACTION_PROCESS_TEXT)
                .putExtra(Intent.EXTRA_PROCESS_TEXT, prefix + emoji + "tail")
        val parsed = assertNotNull(LaunchIntentContract.processText(overlong))
        assertEquals(LaunchIntentContract.MAX_PROCESS_TEXT_CHARS - 1, parsed.length)
        assertFalse(parsed.last().isHighSurrogate())
    }

    @Test
    fun `translate contract truncation does not split surrogate pairs`() {
        val emoji = "\uD83D\uDE00"
        val input = "a".repeat(TRANSLATE_MAX_INPUT_CHARS - 1) + emoji
        val valid = validateTranslateQuery(TranslateQuery(input, "es")) as TranslateValidation.Valid
        assertTrue(valid.request.inputTruncated)
        assertEquals(TRANSLATE_MAX_INPUT_CHARS - 1, valid.request.text.length)
        assertFalse(
            valid.request.text
                .last()
                .isHighSurrogate(),
        )
    }

    @Test
    fun `imageUri accepts uppercase image mime and rejects non-content schemes`() {
        val contentUri = Uri.parse("content://com.example.gallery/photo/1")
        val upperMime =
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, contentUri)
                type = "IMAGE/PNG"
            }
        assertEquals(contentUri, LaunchIntentContract.imageUri(upperMime))

        val fileUri = Uri.parse("file:///etc/hosts")
        val badScheme = Intent(Intent.ACTION_VIEW).setDataAndType(fileUri, "image/png")
        assertNull(LaunchIntentContract.imageUri(badScheme))
    }
}
