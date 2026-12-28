package com.vayunmathur.auto.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure JVM unit tests for [CarUiFormatters]: contact monograms, deterministic
 * avatar/app colors, relative time bucketing, conversation grouping, dialpad
 * formatting/T9 matching, DTMF tone validation, A–Z indexing, and media grid grouping.
 */
class CarUiFormattersTest {
    private data class StubMsg(
        val id: String,
        val threadId: String,
        val body: String,
    )

    private data class StubContact(
        val name: String,
        val number: String,
    )

    private data class StubMedia(
        val id: String,
        val group: String? = null,
        val preferGrid: Boolean? = null,
        val hasArt: Boolean = false,
        val browsable: Boolean = false,
    )

    @Test
    fun `monogramInitials extracts 1 or 2 uppercase letters and returns empty for phone numbers`() {
        assertEquals("AM", CarUiFormatters.monogramInitials("Alex Morgan"))
        assertEquals("S", CarUiFormatters.monogramInitials("Sam"))
        assertEquals("JD", CarUiFormatters.monogramInitials("  Jean-Luc   Dupont "))
        assertEquals("", CarUiFormatters.monogramInitials("+1 (555) 0199"))
    }

    @Test
    fun `avatarColorIndex and messagingAppBadgeArgb are deterministic and distinguish known apps`() {
        val idx1 = CarUiFormatters.avatarColorIndex("Alex Morgan", 8)
        val idx2 = CarUiFormatters.avatarColorIndex("alex morgan", 8)
        assertEquals(idx1, idx2)
        assertTrue(idx1 in 0 until 8)

        val whatsapp = CarUiFormatters.messagingAppBadgeArgb("com.whatsapp", "WhatsApp")
        val signal = CarUiFormatters.messagingAppBadgeArgb("org.thoughtcrime.securesms", "Signal")
        assertNotEquals(whatsapp, signal)
    }

    @Test
    fun `relativeTimeParts buckets just now, minutes, hours, older, and invalid timestamps`() {
        val now = 1_768_651_200_000L
        assertNull(CarUiFormatters.relativeTimeParts(0L, now))
        assertEquals(
            RelativeTimeParts(RelativeTimeBucket.JUST_NOW),
            CarUiFormatters.relativeTimeParts(now - 20_000L, now),
        )
        assertEquals(
            RelativeTimeParts(RelativeTimeBucket.MINUTES, 5),
            CarUiFormatters.relativeTimeParts(now - 300_000L, now),
        )
        assertEquals(
            RelativeTimeParts(RelativeTimeBucket.HOURS, 3),
            CarUiFormatters.relativeTimeParts(now - 10_800_000L, now),
        )
        assertEquals(
            RelativeTimeParts(RelativeTimeBucket.OLDER),
            CarUiFormatters.relativeTimeParts(now - 90_000_000L, now),
        )
    }

    @Test
    fun `groupConversations merges same-thread messages up to maxLinesPerThread in chronological preview order`() {
        val msgs =
            listOf(
                StubMsg("m4", "t1", "Fourth"),
                StubMsg("m3", "t1", "Third"),
                StubMsg("m2", "t2", "Other thread"),
                StubMsg("m1", "t1", "Second"),
                StubMsg("m0", "t1", "First"),
            )
        val grouped = CarUiFormatters.groupConversations(msgs, threadIdOf = { it.threadId }, maxLinesPerThread = 3)
        assertEquals(2, grouped.size)
        assertEquals("t1", grouped[0].threadId)
        assertEquals("m4", grouped[0].latest.id)
        assertEquals(4, grouped[0].unreadCount)
        assertEquals(listOf("Second", "Third", "Fourth"), grouped[0].recentMessages.map { it.body })
        assertEquals("t2", grouped[1].threadId)
        assertEquals(1, grouped[1].unreadCount)
    }

    @Test
    fun `formatDialedNumber, findMatchingContact, appendDtmfDigit, and buildAlphabetIndex behave cleanly`() {
        assertEquals("(555) 123-4567", CarUiFormatters.formatDialedNumber("5551234567"))
        assertEquals("+1 (555) 123-4567", CarUiFormatters.formatDialedNumber("+15551234567"))
        assertEquals("555-0199", CarUiFormatters.formatDialedNumber("5550199"))
        assertEquals("*67#", CarUiFormatters.formatDialedNumber("*67#"))

        val contacts =
            listOf(
                StubContact("Alex Morgan", "+1 555-0101"),
                StubContact("Jordan Lee", "+1 555-0104"),
                StubContact("Sam Rivera", "+1 555-0102"),
            )
        assertEquals(
            "Jordan Lee",
            CarUiFormatters.findMatchingContact("0104", contacts, { it.number }, { it.name })?.name,
        )
        // T9: "253" -> A-L-E ("Alex Morgan")
        assertEquals(
            "Alex Morgan",
            CarUiFormatters.findMatchingContact("253", contacts, { it.number }, { it.name })?.name,
        )
        assertNull(CarUiFormatters.findMatchingContact("55", contacts, { it.number }, { it.name }))

        assertEquals("1*#", CarUiFormatters.appendDtmfDigit(CarUiFormatters.appendDtmfDigit("1", '*'), '#'))
        assertEquals("12", CarUiFormatters.appendDtmfDigit("12", 'A'))

        val alpha = CarUiFormatters.buildAlphabetIndex(listOf("Alex", "Amanda", "Jordan", "123 Support"))
        assertEquals(mapOf('A' to 0, 'J' to 2, '#' to 3), alpha)
    }

    @Test
    fun `groupMediaBrowseItems groups by groupTitle and uses explicit hints or artwork heuristic`() {
        val items =
            listOf(
                StubMedia("a1", group = "Made for you", preferGrid = true, hasArt = true, browsable = true),
                StubMedia("a2", group = "Made for you", preferGrid = true, hasArt = true, browsable = true),
                StubMedia("f1", group = "Albums", preferGrid = null, hasArt = true, browsable = true),
                StubMedia("f2", group = "Albums", preferGrid = null, hasArt = true, browsable = true),
                StubMedia("t1", group = "Tracks", preferGrid = null, hasArt = true, browsable = false),
                StubMedia("t2", group = "Tracks", preferGrid = null, hasArt = true, browsable = false),
            )
        val sections =
            CarUiFormatters.groupMediaBrowseItems(
                items = items,
                groupTitleOf = { it.group },
                preferGridOf = { it.preferGrid },
                hasArtworkOf = { it.hasArt },
                browsableOf = { it.browsable },
            )
        assertEquals(3, sections.size)
        assertTrue(sections[0].useGrid)
        assertTrue(sections[1].useGrid)
        assertFalse(sections[2].useGrid)
    }
}
