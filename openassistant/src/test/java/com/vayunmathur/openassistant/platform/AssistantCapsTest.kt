package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.calendar.EventData
import com.vayunmathur.library.intents.contacts.ContactData
import com.vayunmathur.library.intents.email.EmailData
import com.vayunmathur.library.intents.findfamily.FamilyMemberData
import com.vayunmathur.library.intents.music.MusicSearchResult
import com.vayunmathur.library.intents.notes.NoteData
import com.vayunmathur.library.intents.todo.TodoData
import com.vayunmathur.openassistant.data.Memory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pins every context-flood cap (audit §3.1): count, per-field chars, truncation notice. */
class AssistantCapsTest {
    @Test fun notesCap() {
        val out = summarizeNotes((1..25).map { NoteData("t".repeat(200), "c".repeat(500)) })
        assertEquals(20, out.lines().count { it.startsWith("- ") })
        assertTrue(out.endsWith("…and 5 more"))
        assertTrue(out.lines().all { it.length <= 2 + NOTE_TITLE_CHARS + 2 + NOTE_CONTENT_CHARS })
    }

    @Test fun contactsCap() {
        val out = summarizeContacts((1..60).map { ContactData("n".repeat(100), "1".repeat(50)) })
        assertEquals(50, out.lines().count { it.startsWith("- ") })
        assertTrue(out.endsWith("…and 10 more"))
    }

    @Test fun calendarCap() {
        val out = summarizeCalendarEvents((1..60).map { EventData("e".repeat(200), 1, 2, "l".repeat(100)) })
        assertEquals(50, out.lines().count { it.startsWith("- ") })
        assertTrue(out.endsWith("…and 10 more"))
    }

    @Test fun todosCap() {
        val out = summarizeTodos((1..60).map { TodoData("$it", "t".repeat(200), "n".repeat(300)) })
        assertEquals(50, out.lines().count { it.startsWith("- ") })
        assertTrue(out.endsWith("…and 10 more"))
    }

    @Test fun familyCap() {
        val out = summarizeFamilyLocations((1..60).map { FamilyMemberData("f".repeat(100), "l".repeat(200), 1.0, 2.0) })
        assertEquals(50, out.lines().count { it.startsWith("- ") })
        assertTrue(out.endsWith("…and 10 more"))
    }

    @Test fun musicCap() {
        val out = summarizeMusicResults((1..30).map { MusicSearchResult(it.toLong(), "m".repeat(200), "song") })
        assertEquals(20, out.lines().count { it.startsWith("- ") })
        assertTrue(out.endsWith("…and 10 more"))
    }

    @Test fun emailsCapCountAndBody() {
        val out = summarizeEmails((1..15).map { EmailData("s".repeat(200), "f".repeat(100), null, "d", "b".repeat(2000), false) })
        assertEquals(10, out.lines().count { it.startsWith("- ") })
        assertTrue(out.endsWith("…and 5 more"))
        // Before: 30 × 2000-char bodies ≈ 66k chars. Now at most 10 × ~530.
        assertTrue(out.length < 6_000, "was ${out.length}")
    }

    @Test fun appListCapSorted() {
        val out = summarizeAppList((1..150).map { "App $it" }.reversed())
        assertEquals(100, out.lines().count { it.startsWith("- ") })
        assertTrue(out.endsWith("…and 50 more"))
        assertTrue(out.lines()[0].contains("App 1"))
    }

    @Test fun memoriesCapLast100() {
        val out = summarizeMemories((1..120).map { Memory("m".repeat(300), it.toLong()) })
        assertEquals(100, out.lines().size - 1)
        assertTrue(out.endsWith("…and 20 more"))
        assertTrue(out.startsWith("[21]"))
    }

    @Test fun noNoticeWhenUnderCap() {
        assertTrue(!summarizeNotes(listOf(NoteData("a", "b"))).contains("more"))
        assertEquals("No notes found", summarizeNotes(emptyList()))
        assertEquals("No emails found", summarizeEmails(emptyList()))
    }
}
