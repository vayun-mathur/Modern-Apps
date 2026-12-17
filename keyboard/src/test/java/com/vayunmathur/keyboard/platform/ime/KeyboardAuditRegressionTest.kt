package com.vayunmathur.keyboard.platform.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.vayunmathur.keyboard.data.ClipItem
import com.vayunmathur.keyboard.data.ClipboardStore
import com.vayunmathur.keyboard.data.KeyboardSettings
import com.vayunmathur.keyboard.domain.ShiftState
import com.vayunmathur.keyboard.ui.CharKey
import com.vayunmathur.keyboard.ui.ClipPreview
import com.vayunmathur.keyboard.ui.RepeatKey
import com.vayunmathur.keyboard.ui.ShiftKey
import com.vayunmathur.library.ui.Text
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class KeyboardAuditRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `incognito flag disables composing and skips recording recent emoji`() {
        val controller = Robolectric.buildService(KeyboardService::class.java)
        val service = controller.create().get()
        ShadowLooper.idleMainLooper()
        try {
            val info =
                EditorInfo().apply {
                    inputType = InputType.TYPE_CLASS_TEXT
                    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            service.configureForEditor(info)
            assertTrue(service.kbState.noPersonalizedLearning)
            assertFalse(service.useComposing())

            val before = service.kbState.recentEmoji
            service.rememberEmoji("🕵️")
            assertEquals(before, service.kbState.recentEmoji)
        } finally {
            runCatching { controller.destroy() }
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `no suggestions flag disables composing while preserving field variation`() {
        val controller = Robolectric.buildService(KeyboardService::class.java)
        val service = controller.create().get()
        ShadowLooper.idleMainLooper()
        try {
            val info =
                EditorInfo().apply {
                    inputType =
                        InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS or
                        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
            service.configureForEditor(info)
            assertEquals(TextVariation.EMAIL, service.kbState.textVariation)
            assertTrue(service.kbState.noSuggestions)
            assertFalse(service.useComposing())
        } finally {
            runCatching { controller.destroy() }
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `password field skips recording recent emoji`() {
        val controller = Robolectric.buildService(KeyboardService::class.java)
        val service = controller.create().get()
        ShadowLooper.idleMainLooper()
        try {
            service.configureForEditor(
                EditorInfo().apply {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                },
            )
            assertTrue(service.kbState.passwordField)
            val before = service.kbState.recentEmoji
            service.rememberEmoji("🔑")
            assertEquals(before, service.kbState.recentEmoji)
        } finally {
            runCatching { controller.destroy() }
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `sanitizeKeyHeightScale recovers from corrupt and out-of-range values`() {
        assertEquals(KeyboardSettings.DEFAULT_KEY_HEIGHT_SCALE, KeyboardSettings.sanitizeKeyHeightScale(null))
        assertEquals(KeyboardSettings.DEFAULT_KEY_HEIGHT_SCALE, KeyboardSettings.sanitizeKeyHeightScale(Double.NaN))
        assertEquals(
            KeyboardSettings.DEFAULT_KEY_HEIGHT_SCALE,
            KeyboardSettings.sanitizeKeyHeightScale(Double.POSITIVE_INFINITY),
        )
        assertEquals(KeyboardSettings.MIN_KEY_HEIGHT_SCALE, KeyboardSettings.sanitizeKeyHeightScale(0.1))
        assertEquals(KeyboardSettings.MAX_KEY_HEIGHT_SCALE, KeyboardSettings.sanitizeKeyHeightScale(5.0))
        assertEquals(1.15f, KeyboardSettings.sanitizeKeyHeightScale(1.15))
    }

    @Test
    fun `clipboard store delegates image file deletion to discard callback`() {
        val discarded = mutableListOf<File>()
        val dir = File("/tmp/keyboard-audit-discard")
        val store = ClipboardStore(dir) { discarded += it }
        val img = ClipItem(id = 1L, imagePath = "/tmp/keyboard-audit-discard/1.png", mimeType = "image/png")
        store.add(img)
        store.delete(img)
        assertEquals(listOf(File("/tmp/keyboard-audit-discard/1.png")), discarded)
    }

    @Test
    fun `sensitive clip preview carries password semantics until revealed`() {
        val clip = ClipItem(id = 99L, text = "s3cr3tPass!", sensitive = true)
        rule.setContent {
            Row(Modifier.fillMaxWidth().height(52.dp)) {
                ClipPreview(clip)
            }
        }
        val isPassword = SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)
        rule.onNodeWithText("s3cr3tPass!").assert(isPassword)
        rule.onNodeWithContentDescription("Show sensitive clip").performClick()
        rule.onNodeWithText("s3cr3tPass!").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Password))
    }

    @Test
    fun `char shift and repeat keys support accessibility click activation`() {
        var chars = 0
        var shifts = 0
        var repeats = 0
        rule.setContent {
            Column {
                Row {
                    CharKey(label = "a", height = 52.dp, onClick = { chars++ })
                    ShiftKey(height = 52.dp, weight = 1f, shift = ShiftState.OFF, onShift = { shifts++ })
                    RepeatKey(height = 52.dp, weight = 1f, onRepeat = { repeats++ }) { Text("DEL") }
                }
            }
        }
        rule.onNodeWithText("a").performClick()
        rule.onNodeWithContentDescription("Shift off").performClick()
        rule.onNodeWithText("DEL").performClick()
        assertEquals(1, chars)
        assertEquals(1, shifts)
        assertEquals(1, repeats)
    }
}
