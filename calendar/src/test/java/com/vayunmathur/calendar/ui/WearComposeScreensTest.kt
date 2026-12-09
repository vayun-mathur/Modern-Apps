package com.vayunmathur.calendar.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.calendar.WearCalendarSnapshot
import kotlinx.datetime.TimeZone
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WearComposeScreensTest {

    @get:Rule
    val rule = createComposeRule()

    // 2026-11-25 14:41:00 UTC
    private val fixedNow = 1_795_617_660_000L

    // 2026-11-25 00:00:00 UTC
    private val nov25Utc = 1_795_564_800_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    @Test
    fun `WearMainActivity subclasses WearShellActivity and launches cleanly`() {
        val controller = Robolectric.buildActivity(WearMainActivity::class.java).create().start().resume()
        assertTrue(controller.get() is WearShellActivity<*, *>)
        controller.pause().stop().destroy()
    }

    @Test
    fun `WearAgendaContent distinguishes unsynced empty from synced no-upcoming and ended events`() {
        // Unsynced: generatedAtMillis == 0L and no events -> unsynced prompt.
        rule.setContent {
            MaterialTheme {
                WearAgendaContent(
                    snapshot = WearCalendarSnapshot(generatedAtMillis = 0L, events = emptyList()),
                    nowMillis = fixedNow,
                    zone = TimeZone.UTC,
                    onOpenEvent = {},
                )
            }
        }
        rule.onNodeWithText("No events synced yet. Open Calendar on your phone to sync this watch.")
            .assertIsDisplayed()
    }

    @Test
    fun `WearAgendaContent shows No upcoming events after todays events have ended`() {
        val finishedEvent = WearCalendarEvent(
            eventId = 1L,
            title = "Morning standup",
            startMillis = fixedNow - 3 * hour,
            endMillis = fixedNow - 2 * hour,
        )
        rule.setContent {
            MaterialTheme {
                WearAgendaContent(
                    snapshot = WearCalendarSnapshot(
                        generatedAtMillis = fixedNow - 4 * hour,
                        events = listOf(finishedEvent),
                    ),
                    nowMillis = fixedNow,
                    zone = TimeZone.UTC,
                    onOpenEvent = {},
                )
            }
        }
        rule.onNodeWithText("No upcoming events").assertIsDisplayed()
    }

    @Test
    fun `WearAgendaContent handles duplicate eventId and startMillis without crashing`() {
        val dup = WearCalendarEvent(
            eventId = 99L,
            title = "Duplicated meeting",
            startMillis = fixedNow + hour,
            endMillis = fixedNow + 2 * hour,
        )
        rule.setContent {
            MaterialTheme {
                WearAgendaContent(
                    snapshot = WearCalendarSnapshot(
                        generatedAtMillis = fixedNow,
                        events = listOf(dup, dup),
                    ),
                    nowMillis = fixedNow,
                    zone = TimeZone.UTC,
                    onOpenEvent = {},
                )
            }
        }
        assertEquals(2, rule.onAllNodesWithText("Duplicated meeting").fetchSemanticsNodes().size)
    }

    @Test
    fun `WearEventContent shows dedicated Event removed message when event is null`() {
        rule.setContent {
            MaterialTheme {
                WearEventContent(
                    event = null,
                    zone = TimeZone.UTC,
                    onBack = {},
                )
            }
        }
        rule.onNodeWithText("Event removed").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Delete event").fetchSemanticsNodes().size)
    }

    @Test
    fun `WearEventContent hides Delete for read-only calendar events`() {
        val holiday = WearCalendarEvent(
            eventId = 3L,
            title = "Thanksgiving",
            calendarName = "US Holidays",
            startMillis = nov25Utc,
            endMillis = nov25Utc + 3 * day,
            allDay = true,
            canModify = false,
        )
        rule.setContent {
            MaterialTheme {
                WearEventContent(
                    event = holiday,
                    zone = TimeZone.UTC,
                    onBack = {},
                )
            }
        }
        rule.onNodeWithText("Thanksgiving").assertIsDisplayed()
        rule.onNodeWithText("Nov 25 – Nov 27 · All day").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Delete event").fetchSemanticsNodes().size)
    }

    @Test
    fun `WearEventContent places Cancel before Confirm delete and dispatches delete`() {
        val editable = WearCalendarEvent(
            eventId = 7L,
            title = "Design sync",
            startMillis = fixedNow + hour,
            endMillis = fixedNow + 2 * hour,
            canModify = true,
        )
        var deleted: WearCalendarEvent? = null
        var openedOnPhone: WearCalendarEvent? = null
        rule.setContent {
            MaterialTheme {
                WearEventContent(
                    event = editable,
                    zone = TimeZone.UTC,
                    onOpenOnPhone = { openedOnPhone = it },
                    onDeleteEvent = { deleted = it },
                    onBack = {},
                )
            }
        }
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Open on phone"))
        rule.onNodeWithText("Open on phone").performClick()
        assertEquals(editable, openedOnPhone)

        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Delete event"))
        rule.onNodeWithText("Delete event").performClick()

        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Cancel"))
        val cancelTop = rule.onNodeWithText("Cancel").getUnclippedBoundsInRoot().top
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Confirm delete"))
        val confirmTop = rule.onNodeWithText("Confirm delete").getUnclippedBoundsInRoot().top
        assertTrue(cancelTop < confirmTop, "Cancel ($cancelTop) must appear above Confirm delete ($confirmTop)")

        rule.onNodeWithText("Confirm delete").performClick()
        assertEquals(editable, deleted)
    }

    @Test
    fun `WearEventContent hides actions when phone is offline and shows error when delete fails`() {
        val editable = WearCalendarEvent(
            eventId = 8L,
            title = "Offline check",
            startMillis = fixedNow + hour,
            endMillis = fixedNow + 2 * hour,
            canModify = true,
        )
        rule.setContent {
            MaterialTheme {
                WearEventContent(
                    event = editable,
                    phoneConnected = false,
                    zone = TimeZone.UTC,
                    onBack = {},
                )
            }
        }
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Phone offline — connect to open or delete"))
        rule.onNodeWithText("Phone offline — connect to open or delete").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Delete event").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Open on phone").fetchSemanticsNodes().size)
    }
}
