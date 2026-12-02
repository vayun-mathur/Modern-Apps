package com.vayunmathur.calendar.platform

import com.vayunmathur.calendar.data.HolidayLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HolidayToggleTest {
    private val english = HolidayLanguage("en", "English")
    private val catalan = HolidayLanguage("ca", "Catalan")
    private val german = HolidayLanguage("de", "German")

    @Test
    fun `single language country toggles directly without picker`() {
        assertEquals(
            HolidayToggleAction.EnableDirectly,
            HolidayCalendarManager.toggleAction(isAdded = false, listOf(english)),
        )
        assertEquals(english, HolidayCalendarManager.directLanguage(listOf(english)))
    }

    @Test
    fun `multi language country toggling on opens language picker`() {
        assertEquals(
            HolidayToggleAction.ShowLanguagePicker,
            HolidayCalendarManager.toggleAction(isAdded = false, listOf(catalan, german, english)),
        )
        assertNull(HolidayCalendarManager.directLanguage(listOf(catalan, german, english)))
    }

    @Test
    fun `toggling off disables regardless of language count`() {
        assertEquals(
            HolidayToggleAction.Disable,
            HolidayCalendarManager.toggleAction(isAdded = true, listOf(english)),
        )
        assertEquals(
            HolidayToggleAction.Disable,
            HolidayCalendarManager.toggleAction(isAdded = true, listOf(catalan, german, english)),
        )
    }

    @Test
    fun `unknown language count falls back to picker`() {
        assertEquals(
            HolidayToggleAction.ShowLanguagePicker,
            HolidayCalendarManager.toggleAction(isAdded = false, languageCount = 0),
        )
    }

    @Test
    fun `picker selection prefers live language then remembered language`() {
        assertEquals("ca", HolidayCalendarManager.pickerSelectedLanguage("ca", "en"))
        assertEquals("ca", HolidayCalendarManager.pickerSelectedLanguage(null, "ca"))
        assertNull(HolidayCalendarManager.pickerSelectedLanguage(null, null))
    }
}
