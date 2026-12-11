package com.vayunmathur.office.data

import android.content.Context
import android.content.SharedPreferences
import com.vayunmathur.office.data.odf.OoxmlXml
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Tests [OfficePrefs] corruption recovery and [OoxmlXml] entity-bomb rejection. */
class OfficePrefsAndSecurityTest {
    @Test
    fun `prefs recovers with documented defaults on ClassCastException`() {
        val prefs = mock(SharedPreferences::class.java)
        `when`(prefs.getBoolean(anyString(), org.mockito.ArgumentMatchers.anyBoolean()))
            .thenThrow(ClassCastException("corrupt boolean"))
        `when`(prefs.getInt(anyString(), anyInt()))
            .thenThrow(ClassCastException("corrupt int"))
        `when`(prefs.getFloat(anyString(), org.mockito.ArgumentMatchers.anyFloat()))
            .thenThrow(ClassCastException("corrupt float"))
        `when`(prefs.getString(anyString(), org.mockito.ArgumentMatchers.nullable(String::class.java)))
            .thenThrow(ClassCastException("corrupt string"))

        val context = mock(Context::class.java)
        `when`(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs)

        assertEquals(OfficePrefs.DEFAULT_AUTO_SAVE, OfficePrefs.isAutoSaveEnabled(context))
        assertEquals(OfficePrefs.DEFAULT_AUTO_SAVE_SECONDS, OfficePrefs.autoSaveIntervalSeconds(context))
        assertEquals(OfficePrefs.DEFAULT_FONT_SIZE, OfficePrefs.defaultFontSize(context))
        assertEquals(null, OfficePrefs.rawDocumentThemeMode(context))
        assertTrue(OfficePrefs.getRecentFiles(context).isEmpty())
    }

    @Test
    fun `xml parser rejects entity declarations to prevent billion laughs and xxe`() {
        val bomb =
            "<?xml version=\"1.0\"?>\n" +
                "<!DOCTYPE lolz [<!ENTITY lol \"lol\">]>\n" +
                "<doc>&lol;</doc>"
        assertFailsWith<IllegalArgumentException> {
            OoxmlXml.newParser(bomb)
        }
    }
}
