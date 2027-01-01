package com.vayunmathur.notes

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.intents.notes.NoteData
import com.vayunmathur.notes.data.Note
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class IntentsAndRouteTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val repo get() = seedNotesDb(context)

    @BeforeTest fun purge() =
        runBlocking {
            repo.purge()
            repo.deleteAllSnapshots()
        }

    private class CapturingReceiver : ResultReceiver(Handler(Looper.getMainLooper())) {
        val latch = CountDownLatch(1)

        @Volatile var code: Int = Int.MIN_VALUE

        @Volatile var data: Bundle? = null

        override fun onReceiveResult(
            resultCode: Int,
            resultData: Bundle?,
        ) {
            code = resultCode
            data = resultData
            latch.countDown()
        }
    }

    private fun awaitReceiver(r: CapturingReceiver) {
        val deadline = System.currentTimeMillis() + 8000
        while (!r.latch.await(50, TimeUnit.MILLISECONDS)) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue(System.currentTimeMillis() < deadline, "receiver never called, code=${r.code}")
        }
    }

    @Test fun insertIntentAddsNoteAndGetIntentListsNotes() {
        val insertReceiver = CapturingReceiver()
        val insertIntent =
            Intent(context, com.vayunmathur.notes.intents.InsertIntent::class.java).apply {
                putExtra(
                    "DATA",
                    Json.encodeToString(NoteData.serializer(), NoteData("From Assistant", "assistant body")),
                )
                putExtra("RECEIVER", insertReceiver)
            }
        Robolectric.buildActivity(com.vayunmathur.notes.intents.InsertIntent::class.java, insertIntent).create()
        awaitReceiver(insertReceiver)
        assertEquals(Activity.RESULT_OK, insertReceiver.code)
        assertEquals(listOf("From Assistant"), runBlocking { repo.getAll() }.map { it.title })

        val getReceiver = CapturingReceiver()
        val getIntent =
            Intent(context, com.vayunmathur.notes.intents.GetIntent::class.java).apply {
                putExtra("DATA", Json.encodeToString(Unit.serializer(), Unit))
                putExtra("RECEIVER", getReceiver)
            }
        Robolectric.buildActivity(com.vayunmathur.notes.intents.GetIntent::class.java, getIntent).create()
        awaitReceiver(getReceiver)
        assertEquals(Activity.RESULT_OK, getReceiver.code)
        val response = getReceiver.data!!.getString("RESPONSE_DATA")!!
        val notes =
            Json.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(NoteData.serializer()),
                response,
            )
        assertEquals(listOf(NoteData("From Assistant", "assistant body")), notes)
    }

    @Test fun getIntentWithMissingDataCancels() {
        val receiver = CapturingReceiver()
        val intent =
            Intent(context, com.vayunmathur.notes.intents.GetIntent::class.java).apply {
                putExtra("RECEIVER", receiver)
            }
        Robolectric.buildActivity(com.vayunmathur.notes.intents.GetIntent::class.java, intent).create()
        awaitReceiver(receiver)
        assertEquals(Activity.RESULT_CANCELED, receiver.code)
    }

    @Test fun routesHoldValues() {
        assertEquals(Route.NotesList, Route.NotesList)
        assertEquals(42L, Route.Note(42).id)
        assertEquals(Route.Note(42), Route.Note(42))
        assertEquals("content://x/a.md", Route.ExternalNote("content://x/a.md").uri)
        assertNotNull(Route.Note.serializer())
        // Ink blocks are identified by their stable String block id.
        val ink = Route.InkEditor(noteId = 42L, blockId = "ink-block-1")
        assertEquals(42L, ink.noteId)
        assertEquals("ink-block-1", ink.blockId)
        assertEquals(Route.InkEditor(42L, "ink-block-1"), ink)
        assertNotNull(Route.InkEditor.serializer())
        val deleteNote =
            Route.DeleteNoteDialog(
                noteIds = listOf(42L),
                syncIds = listOf("sync-42"),
                noteTitle = "Title",
                popNoteRoute = true,
            )
        assertEquals(listOf(42L), deleteNote.noteIds)
        assertEquals(listOf("sync-42"), deleteNote.syncIds)
        assertEquals("Title", deleteNote.noteTitle)
        assertEquals(true, deleteNote.popNoteRoute)
        assertNotNull(Route.DeleteNoteDialog.serializer())
    }

    @Test fun inAppBackupInputsCoverDbAndImages() {
        // Cloud/device backup is governed by data_extraction_rules.xml (no
        // backupAgent). These delegates now feed only the user-triggered
        // in-app backup buttons: the note_images dir must travel with the
        // database backup, or a restore renders embedded images blank.
        assertEquals(
            listOf(java.io.File(context.filesDir, "note_images").absolutePath),
            com.vayunmathur.notes.platform.NoteImageStore
                .backupFiles(context)
                .map { it.absolutePath },
        )
        FakeAndroidKeyStore.install()
        runCatching {
            com.vayunmathur.library.util
                .DatabaseHelper(context)
                .storePassphrase("test-passphrase")
        }
        val configs =
            com.vayunmathur.notes.data
                .noteDbConfigs(context)
        assertEquals(1, configs.size)
        assertEquals(com.vayunmathur.notes.data.DB_NAME, configs.single().first)
        assertTrue(configs.single().second.isNotEmpty())
    }

    @Test fun routeSerializationRoundTrips() {
        val json = Json { }
        val loading = Json.decodeFromString(Route.serializer(), json.encodeToString(Route.serializer(), Route.Loading))
        assertEquals(Route.Loading, loading)
        val list = Json.decodeFromString(Route.serializer(), json.encodeToString(Route.serializer(), Route.NotesList))
        assertEquals(Route.NotesList, list)
        val note = Json.decodeFromString(Route.serializer(), json.encodeToString(Route.serializer(), Route.Note(77)))
        assertEquals(Route.Note(77), note)
        val ext =
            Json.decodeFromString(
                Route.serializer(),
                json.encodeToString(Route.serializer(), Route.ExternalNote("content://a/b.md")),
            )
        assertEquals(Route.ExternalNote("content://a/b.md"), ext)
        val ink =
            Json.decodeFromString(
                Route.serializer(),
                json.encodeToString(Route.serializer(), Route.InkEditor(77L, "block-9")),
            )
        assertEquals(Route.InkEditor(77L, "block-9"), ink)
        val del = Route.DeleteNoteDialog(listOf(77L, 78L), listOf("s77", "s78"), "", false)
        val delRoundTrip = Json.decodeFromString(Route.serializer(), json.encodeToString(Route.serializer(), del))
        assertEquals(del, delRoundTrip)
        val journal = Json.decodeFromString(Route.serializer(), json.encodeToString(Route.serializer(), Route.Journal))
        assertEquals(Route.Journal, journal)
        val picker = Route.JournalDatePickerDialog("2026-12-31", "2027-01-01")
        val pickerRoundTrip = Json.decodeFromString(Route.serializer(), json.encodeToString(Route.serializer(), picker))
        assertEquals(picker, pickerRoundTrip)
    }
}
