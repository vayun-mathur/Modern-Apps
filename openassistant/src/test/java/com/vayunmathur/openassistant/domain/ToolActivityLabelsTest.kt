package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ToolActivityLabelsTest {
    @Test
    fun everyRegisteredToolHasCleanCuratedLabels() {
        assertEquals(78, ASSISTANT_TOOL_SPECS.size)
        for (spec in ASSISTANT_TOOL_SPECS) {
            val inProgress = ToolActivityLabels.inProgressLabel(spec.name)
            val completed = ToolActivityLabels.completedLabel(spec.name)
            assertTrue(
                ToolActivityLabels.hasCuratedLabel(spec.name),
                "missing curated label for registered tool '${spec.name}'",
            )
            assertTrue(inProgress.isNotBlank(), "blank inProgress label for ${spec.name}")
            assertTrue(completed.isNotBlank(), "blank completed label for ${spec.name}")
            assertFalse('_' in inProgress, "snake_case leaked into inProgress for ${spec.name}: $inProgress")
            assertFalse('_' in completed, "snake_case leaked into completed for ${spec.name}: $completed")
            assertTrue(inProgress.endsWith("…"), "inProgress must end with ellipsis for ${spec.name}: $inProgress")
            assertFalse(completed.endsWith("…"), "completed must not end with ellipsis for ${spec.name}: $completed")
            assertNotEquals(inProgress, completed, "labels should distinguish running vs done for ${spec.name}")
        }
    }

    @Test
    fun coreToolsUseExactExpectedWording() {
        assertEquals("Searching the internet…", ToolActivityLabels.inProgressLabel("web_search"))
        assertEquals("Searched the internet", ToolActivityLabels.completedLabel("web_search"))
        assertEquals(
            "Searching the internet…",
            ToolActivityLabels.inProgressLabel("web_search", mapOf("kind" to "text")),
        )
        assertEquals(
            "Searched the internet",
            ToolActivityLabels.completedLabel("web_search", mapOf("kind" to "text")),
        )
        assertEquals(
            "Searching the news…",
            ToolActivityLabels.inProgressLabel("web_search", mapOf("kind" to "news")),
        )
        assertEquals(
            "Searched the news",
            ToolActivityLabels.completedLabel("web_search", mapOf("kind" to "NEWS")),
        )
        assertEquals("Reading webpage…", ToolActivityLabels.inProgressLabel("web_read"))
        assertEquals("Read webpage", ToolActivityLabels.completedLabel("web_read"))
        assertEquals("Reading contacts…", ToolActivityLabels.inProgressLabel("get_contacts"))
        assertEquals("Read contacts", ToolActivityLabels.completedLabel("get_contacts"))
        assertEquals("Reading notes…", ToolActivityLabels.inProgressLabel("get_notes"))
        assertEquals("Read notes", ToolActivityLabels.completedLabel("get_notes"))
        assertEquals("Checking calendar…", ToolActivityLabels.inProgressLabel("get_calendar_events"))
        assertEquals("Checked calendar", ToolActivityLabels.completedLabel("get_calendar_events"))
        assertEquals("Setting alarm…", ToolActivityLabels.inProgressLabel("set_alarm"))
        assertEquals("Set alarm", ToolActivityLabels.completedLabel("set_alarm"))
        assertEquals("Checking weather…", ToolActivityLabels.inProgressLabel("get_weather_by_name"))
        assertEquals("Checked weather", ToolActivityLabels.completedLabel("get_weather_by_name"))
    }

    @Test
    fun unknownToolNameHumanizesWithoutSnakeCase() {
        assertEquals("Using custom fancy tool…", ToolActivityLabels.inProgressLabel("custom_fancy_tool"))
        assertEquals("Used custom fancy tool", ToolActivityLabels.completedLabel("custom_fancy_tool"))
        assertEquals("Using tool…", ToolActivityLabels.inProgressLabel("   "))
        assertEquals("Used tool", ToolActivityLabels.completedLabel(""))
    }

    @Test
    fun trackerTransitionsAndDeduplicatesMultipleTools() {
        val tracker = ToolActivityTracker()
        assertEquals("Searching the internet…", tracker.onStart("web_search"))
        assertEquals("Searched the internet", tracker.onEnd("web_search"))
        assertEquals("Searched the internet\nReading webpage…", tracker.onStart("web_read_result"))
        assertEquals("Searched the internet\nRead webpage", tracker.onEnd("web_read_result"))
        assertEquals(
            "Searched the internet\nRead webpage\nSearching the internet…",
            tracker.onStart("web_search"),
        )
        assertEquals("Searched the internet\nRead webpage", tracker.onEnd("web_search"))
        assertEquals(
            "Searched the internet\nRead webpage\nSearching the news…",
            tracker.onStart("web_search", mapOf("kind" to "news")),
        )
        assertEquals(
            "Searched the internet\nRead webpage\nSearched the news",
            tracker.onEnd("web_search", mapOf("kind" to "news")),
        )
    }
}
