package com.vayunmathur.keyboard.platform.ime

import com.vayunmathur.keyboard.data.ClipItem
import com.vayunmathur.keyboard.data.ClipboardStore
import com.vayunmathur.keyboard.data.PinyinDictionary
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class KeyboardBugFixRegressionTest {

    private lateinit var service: KeyboardService
    private lateinit var controller: org.robolectric.android.controller.ServiceController<KeyboardService>

    @BeforeTest
    fun setUp() {
        controller = Robolectric.buildService(KeyboardService::class.java)
        service = controller.create().get()
        ShadowLooper.idleMainLooper()
    }

    @AfterTest
    fun tearDown() {
        runCatching { controller.destroy() }
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun `onUpdateSelection moving outside composing span clears composing and suggestions`() {
        service.composing.append("hel")
        service.pendingComposition = "hel"
        service.kbState.suggestions = listOf("hello", "help")
        service.before.onStartInput(0, 0)
        service.before.composing("hel")

        // Moving cursor to index 0 while candidates span is 0..3 clears active composition.
        service.onUpdateSelection(3, 3, 0, 0, 0, 3)

        assertEquals(0, service.composing.length)
        assertEquals("", service.pendingComposition)
        assertTrue(service.kbState.suggestions.isEmpty())
    }

    @Test
    fun `onUpdateSelection matching end of composing span preserves active composition`() {
        service.composing.append("hel")
        service.pendingComposition = "hel"
        service.kbState.suggestions = listOf("hello")
        service.before.onStartInput(0, 0)
        service.before.composing("hel")

        service.onUpdateSelection(0, 0, 3, 3, 0, 3)

        assertEquals("hel", service.composing.toString())
        assertEquals("hel", service.pendingComposition)
        assertEquals(listOf("hello"), service.kbState.suggestions)
    }

    @Test
    fun `onSpace with active selection does not trigger double-space period`() {
        val ic = FakeInputConnection()
        service.before.onStartInput(2, 5)
        service.before.fill("hi ")
        service.lastSpaceTime = android.os.SystemClock.uptimeMillis()

        service.onSpace(ic)

        assertEquals(0, ic.deletedCodePoints)
        assertEquals(listOf(" "), ic.committed)
        assertFalse(service.before.hasSelection)
    }

    @Test
    fun `emoji search backspace deletes whole surrogate pair`() {
        service.startEmojiSearch()
        service.setQuery("a😀")
        service.onBackspace()
        assertEquals("a", service.kbState.emojiQuery)
    }

    @Test
    fun `backwards selection tracks minimum bound as cursor`() {
        val mirror = TextBeforeCursor()
        mirror.onStartInput(7, 2)
        assertTrue(mirror.hasSelection)
        mirror.committed("x")
        // Cursor should now be at min(7, 2) + 1 = 3.
        assertTrue(mirror.onSelectionChanged(3, 3))
    }

    @Test
    fun `pinyin candidates handles non-positive limit and supplementary code points`() {
        val supp = "\uD840\uDC00" // U+20000 CJK Ext B
        val dict = PinyinDictionary.fromEntries(listOf("ni" to "${supp}你"))
        assertEquals(emptyList(), dict.candidates("ni", limit = 0))
        assertEquals(emptyList(), dict.candidates("ni", limit = -5))
        assertEquals(listOf(supp, "你"), dict.candidates("ni", limit = 2))
    }

    @Test
    fun `clipboard mergeRestored keeps newly captured clips ahead of restored history`() {
        val dir = File(service.cacheDir, "clips_merge_test")
        dir.deleteRecursively()
        val store = ClipboardStore(dir)
        val fresh = ClipItem(id = 200L, text = "fresh")
        val old = ClipItem(id = 100L, text = "old")
        store.add(fresh)
        store.mergeRestored(listOf(old, fresh.copy(id = 150L)))
        assertEquals(listOf("fresh", "old"), store.items.map { it.text })
        assertNull(ClipboardStore.decodeThumbnail(File(dir, "missing.png"), maxPx = 0))
        dir.deleteRecursively()
    }
}
