package com.vayunmathur.passwords.domain

import com.vayunmathur.passwords.data.Converters
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.sync.EntryMapper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The pending-website merge is the hand-off behind the edit form's explicit add
 * actions: the form keeps the field's text outside the draft until the IME Send
 * action or the trailing + icon commits it (scheme-less and full URLs alike),
 * and the merged value must then round-trip through the Room converter and the
 * KDBX field map.
 */
class WebsiteInputTest {

    private fun base() = Password(
        id = 5,
        name = "Example",
        username = "alice",
        email = "alice@example.com",
        password = "s3cret",
        note = "a note",
        totpSecret = "JBSWY3DPEHPK3PXP",
        syncId = "sync-web",
        updatedAt = 1_700_000_000_000,
    )

    private fun accepted(result: PendingWebsite): Password {
        assertTrue(result is PendingWebsite.Accepted, "expected Accepted, got $result")
        return result.password
    }

    @Test fun schemeLessWebsiteIsMergedAndRoundTrips() {
        val merged = accepted(base().withPendingWebsite("example.com"))
        assertEquals(listOf("example.com"), merged.websites)
        // Neighbouring fields are untouched by the merge.
        assertEquals(base().copy(websites = listOf("example.com")), merged)
        assertRoundTrips(merged)
    }

    @Test fun fullUrlIsMergedVerbatimAndRoundTrips() {
        val merged = accepted(base().withPendingWebsite("  https://example.com/login?next=/home  "))
        assertEquals(listOf("https://example.com/login?next=/home"), merged.websites)
        assertRoundTrips(merged)
    }

    @Test fun httpUrlIsMergedAndRoundTrips() {
        val merged = accepted(base().withPendingWebsite("http://example.com"))
        assertEquals(listOf("http://example.com"), merged.websites)
        assertRoundTrips(merged)
    }

    @Test fun pendingWebsiteAppendsAfterExistingWebsites() {
        val start = base().copy(websites = listOf("first.example"))
        val merged = accepted(start.withPendingWebsite("second.example"))
        assertEquals(listOf("first.example", "second.example"), merged.websites)
        assertRoundTrips(merged)
    }

    @Test fun blankPendingWebsiteChangesNothing() {
        val start = base().copy(websites = listOf("first.example"))
        assertEquals(start, accepted(start.withPendingWebsite("   ")))
        assertEquals(start, accepted(start.withPendingWebsite("")))
    }

    @Test fun duplicatePendingWebsiteIsNotAddedTwice() {
        val start = base().copy(websites = listOf("example.com"))
        assertEquals(start, accepted(start.withPendingWebsite("example.com")))
    }

    @Test fun implausibleWebsitesAreRejectedNotDropped() {
        for (bad in listOf("exa mple.com", "https://", "http://", "://", "https:///path")) {
            val result = base().withPendingWebsite(bad)
            assertTrue(result is PendingWebsite.Rejected, "expected Rejected for <$bad>, got $result")
            assertEquals(bad.trim(), result.input)
        }
        // A rejection carries no merged password, so nothing reaches the vault.
        assertEquals(emptyList(), base().websites)
    }

    @Test fun existingEntryWebsitesStillLoadFromVaultFields() {
        // Entries written by other KeePass clients carry only the standard URL field.
        val loaded = EntryMapper.toPassword(
            mapOf("Title" to "Old", "UserName" to "bob", "URL" to "example.com"),
        )
        assertEquals(listOf("example.com"), loaded.websites)
        // And the Room converter restores the stored list verbatim.
        assertEquals(
            listOf("example.com", "https://other.example"),
            Converters.toWebsites(Converters.fromWebsites(listOf("example.com", "https://other.example"))),
        )
    }

    private fun assertRoundTrips(pw: Password) {
        // Vault (Room) round-trip.
        assertEquals(pw.websites, Converters.toWebsites(Converters.fromWebsites(pw.websites)))
        // KDBX field-map round-trip: URL holds the first website, the rest survive too.
        val fields = EntryMapper.toFields(pw)
        assertEquals(pw.websites.first(), fields["URL"])
        assertEquals(pw, EntryMapper.toPassword(fields).copy(id = pw.id))
    }
}
