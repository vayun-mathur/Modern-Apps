package com.vayunmathur.office.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Security & validation contract tests for [OfficeIntents]. */
@RunWith(AndroidJUnit4::class)
class OfficeIntentsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `valid join link parses docId and ownerId`() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("office://join/doc-42_a?owner=dev.7"))
        val res = OfficeIntents.parse(context, intent)
        assertIs<OfficeIntents.Incoming.JoinLink>(res)
        assertEquals("doc-42_a", res.docId)
        assertEquals("dev.7", res.ownerId)
    }

    @Test
    fun `malformed or traversal join links are rejected`() {
        val badLinks =
            listOf(
                "office://join/?owner=dev7",
                "office://join/doc-42",
                "office://join/..%2Fsecret?owner=dev7",
                "office://join/doc-42?owner=inbox:evil",
                "office://join/doc-42?owner=${"a".repeat(200)}",
                "office://other/doc-42?owner=dev7",
            )
        for (raw in badLinks) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(raw))
            assertEquals(OfficeIntents.Incoming.None, OfficeIntents.parse(context, intent), "Expected reject for $raw")
        }
    }

    @Test
    fun `non content or file document schemes are rejected on view and send`() {
        for (raw in listOf("https://example.org/doc.odt", "javascript:alert(1)", "geo:0,0")) {
            val view = Intent(Intent.ACTION_VIEW, Uri.parse(raw))
            assertEquals(OfficeIntents.Incoming.None, OfficeIntents.parse(context, view))
            val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Uri.parse(raw))
            assertEquals(OfficeIntents.Incoming.None, OfficeIntents.parse(context, send))
        }
    }

    @Test
    fun `content uri is accepted for view and send`() {
        val uri = Uri.parse("content://com.example.provider/docs/1")
        val view = OfficeIntents.parse(context, Intent(Intent.ACTION_VIEW, uri))
        assertIs<OfficeIntents.Incoming.OpenDocument>(view)
        assertEquals(uri, view.uri)

        val send = OfficeIntents.parse(context, Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uri))
        assertIs<OfficeIntents.Incoming.OpenDocument>(send)
        assertEquals(uri, send.uri)
    }

    @Test
    fun `file uri inside app private prefs or datastore is rejected`() {
        val privatePref = File(context.filesDir.parentFile, "shared_prefs/office_settings.xml")
        val intent = Intent(Intent.ACTION_VIEW, Uri.fromFile(privatePref))
        assertEquals(OfficeIntents.Incoming.None, OfficeIntents.parse(context, intent))

        val datastore = File(context.filesDir, "datastore_default.preferences_pb")
        val dsIntent = Intent(Intent.ACTION_VIEW, Uri.fromFile(datastore))
        assertEquals(OfficeIntents.Incoming.None, OfficeIntents.parse(context, dsIntent))
    }

    @Test
    fun `file uri in external temp path or own documents dir is accepted`() {
        val external = File("/tmp/shared-doc.odt")
        val res = OfficeIntents.parse(context, Intent(Intent.ACTION_VIEW, Uri.fromFile(external)))
        assertTrue(res is OfficeIntents.Incoming.OpenDocument)

        val ownDoc = File(context.filesDir, "documents/local.odt")
        val ownRes = OfficeIntents.parse(context, Intent(Intent.ACTION_VIEW, Uri.fromFile(ownDoc)))
        assertTrue(ownRes is OfficeIntents.Incoming.OpenDocument)
    }
}
