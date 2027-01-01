package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ToolResultFallbackTest {
    @Test
    fun formatsSuccessWriteToolResultCleanly() {
        val result =
            ToolResultFallback.format(
                listOf(ExecutedToolCall("create_note", "Success: Created note 'Groceries'")),
            )
        assertEquals("Created note 'Groceries'.", result)
    }

    @Test
    fun doesNotDoublePunctuateSuccessResult() {
        assertEquals(
            "Alarm set for 07:00.",
            ToolResultFallback.format(listOf(ExecutedToolCall("set_alarm", "Success: Alarm set for 07:00."))),
        )
        assertEquals(
            "Done.",
            ToolResultFallback.format(listOf(ExecutedToolCall("create_note", "Success:"))),
        )
    }

    @Test
    fun stripsInternalModelGuidanceFromMissingAppMessages() {
        val standardMissing =
            "The Notes app is required but not installed. " +
                "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps). " +
                "Try to help the user with your own knowledge instead."
        assertEquals(
            "The Notes app is required but not installed. " +
                "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps).",
            ToolResultFallback.format(listOf(ExecutedToolCall("get_notes", standardMissing))),
        )

        val liveInfoMissing =
            "The Weather app is required but not installed. " +
                "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps). " +
                "Use web_search to answer with current information instead if helpful."
        assertEquals(
            "The Weather app is required but not installed. " +
                "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps).",
            ToolResultFallback.format(listOf(ExecutedToolCall("get_weather_by_name", liveInfoMissing))),
        )

        val outdatedNotes =
            "The Notes app is installed but needs an update to support this action. " +
                "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps). " +
                "Try to help the user with your own knowledge instead."
        assertEquals(
            "The Notes app is installed but needs an update to support this action. " +
                "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps).",
            ToolResultFallback.format(listOf(ExecutedToolCall("create_note", outdatedNotes))),
        )
    }

    @Test
    fun formatsErrorAndLauncherMessagesCleanly() {
        assertEquals(
            "Could not complete complete todo: No matching open task.",
            ToolResultFallback.format(listOf(ExecutedToolCall("complete_todo", "Error: No matching open task"))),
        )
        assertEquals(
            "Please open OpenAssistant on your phone to access Notes.",
            ToolResultFallback.format(
                listOf(
                    ExecutedToolCall("get_notes", "Please open OpenAssistant on your phone to access Notes."),
                ),
            ),
        )
    }

    @Test
    fun preservesReadResultsAndSkipsEmptyOrUiOnlyResults() {
        val notes = "- Groceries: milk, eggs\n- Ideas: bird feeder"
        assertEquals(
            notes,
            ToolResultFallback.format(listOf(ExecutedToolCall("get_notes", notes))),
        )
        assertNull(ToolResultFallback.format(emptyList()))
        assertNull(ToolResultFallback.format(listOf(ExecutedToolCall("render_ui", "UI rendered"))))
        assertNull(ToolResultFallback.format(listOf(ExecutedToolCall("get_notes", "   "))))
    }
}
