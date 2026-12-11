package com.vayunmathur.auto.data

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Corruption-recovery and bounds tests for [AutoPrefs]. */
@RunWith(RobolectricTestRunner::class)
class AutoPrefsRecoveryTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `corrupted messaging consent pref recovers to fail-closed false`() {
        val prefs = context.getSharedPreferences(AutoPrefs.FILE_MESSAGING, Context.MODE_PRIVATE)
        prefs.edit(commit = true) { putString(AutoPrefs.KEY_MESSAGING_CONSENT, "corrupt-not-bool") }

        assertFalse(AutoPrefs.isMessagingConsented(context))
        assertFalse(prefs.contains(AutoPrefs.KEY_MESSAGING_CONSENT))

        AutoPrefs.setMessagingConsented(context, true)
        assertTrue(AutoPrefs.isMessagingConsented(context))
        AutoPrefs.setMessagingConsented(context, false)
    }

    @Test
    fun `corrupted music capture consent pref recovers to fail-closed false`() {
        val prefs = context.getSharedPreferences(AutoPrefs.FILE_MUSIC_CAPTURE, Context.MODE_PRIVATE)
        prefs.edit(commit = true) { putInt(AutoPrefs.KEY_MUSIC_CONSENT, 42) }

        assertFalse(AutoPrefs.isMusicCaptureConsented(context))
        assertFalse(prefs.contains(AutoPrefs.KEY_MUSIC_CONSENT))
    }

    @Test
    fun `corrupted refused car app version recovers to NOT_REFUSED`() {
        val key = "com.example.app/com.example.app.CarSvc"
        val prefs = context.getSharedPreferences(AutoPrefs.FILE_REFUSED_APPS, Context.MODE_PRIVATE)
        prefs.edit(commit = true) { putString(key, "bad-long") }

        assertEquals(AutoPrefs.NOT_REFUSED, AutoPrefs.refusedVersion(context, key))
        assertFalse(prefs.contains(key))
    }

    @Test
    fun `pinned apps sanitizer drops blank and oversized ids and caps to MAX_PINNED`() =
        runTest {
            val oversized = "x".repeat(300)
            val result =
                AutoPrefs.setPinned(
                    context,
                    listOf(" ", oversized, "a/1", "b/2", "a/1", "c/3", "d/4", "e/5", "f/6"),
                )
            assertEquals(listOf("a/1", "b/2", "c/3", "d/4", "e/5"), result)
            AutoPrefs.setPinned(context, emptyList())
        }
}
