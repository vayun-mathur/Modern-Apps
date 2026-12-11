package com.vayunmathur.files.intents

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.intents.files.FileHitData
import com.vayunmathur.library.intents.files.FileSearchQuery
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Files assistant provider intent against fake index entries. Pins the
 * validated contract: tokenized name-only matching, limit clamped to 10,
 * text truncated provider-side, and a metadata-only wire shape (name, folder
 * label, size, modified — no contents, no path).
 */
@RunWith(RobolectricTestRunner::class)
class FilesAssistantIntentsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private class FakeBackend(
        var entries: List<FileEntry> = emptyList(),
    ) : FilesAssistantBackend {
        var loadCalls = 0

        override fun loadEntries(context: Context): List<FileEntry> {
            loadCalls++
            return entries
        }
    }

    private fun entry(
        name: String,
        label: String = "Download",
        size: Long? = 42L,
        modified: Long = 1_700_000_000_000L,
        dir: Boolean = false,
    ) = FileEntry(name, label, size, modified, dir)

    private var fake = FakeBackend()

    @BeforeTest
    fun setUp() {
        fake = FakeBackend()
        filesAssistantBackendForTest = fake
    }

    @AfterTest
    fun tearDown() {
        filesAssistantBackendForTest = null
    }

    @Test
    fun `blank query returns nothing without touching the index`() {
        fake.entries = listOf(entry("report.pdf"))
        assertEquals(emptyList(), searchFiles(ctx, FileSearchQuery("  ", 5), fake))
        assertEquals(0, fake.loadCalls)
    }

    @Test
    fun `name match is tokenized AND case-insensitive`() {
        fake.entries =
            listOf(
                entry("Annual Report.PDF"),
                entry("report.txt"),
                entry("notes.pdf"),
            )
        val hits = searchFiles(ctx, FileSearchQuery("report pdf", 5), fake)
        assertEquals(listOf("Annual Report.PDF"), hits.map { it.name })
        val one = searchFiles(ctx, FileSearchQuery("REPORT", 5), fake)
        assertEquals(listOf("Annual Report.PDF", "report.txt"), one.map { it.name })
    }

    @Test
    fun `limit defaults to 5 and clamps to 10`() {
        fake.entries = (1..20).map { entry("match-$it.txt") }
        assertEquals(5, searchFiles(ctx, FileSearchQuery("match", 0), fake).size)
        assertEquals(5, searchFiles(ctx, FileSearchQuery("match", -3), fake).size)
        assertEquals(3, searchFiles(ctx, FileSearchQuery("match", 3), fake).size)
        assertEquals(MAX_FILE_SEARCH_LIMIT, searchFiles(ctx, FileSearchQuery("match", 99), fake).size)
        assertEquals(10, MAX_FILE_SEARCH_LIMIT)
        assertEquals(5, DEFAULT_FILE_SEARCH_LIMIT)
    }

    @Test
    fun `hits carry only name size modified and a folder label`() {
        fake.entries = listOf(entry("a.txt", label = "Docs", size = 7L, modified = 123L))
        val hit = searchFiles(ctx, FileSearchQuery("a", 5), fake).single()
        assertEquals(FileHitData("a.txt", "Docs", 7L, 123L, false), hit)
        val json = Json.encodeToString(FileHitData.serializer(), hit)
        assertTrue("sizeBytes" in json && "modifiedMillis" in json, json)
        assertFalse("content" in json.lowercase(), json)
        assertFalse("path" in json.lowercase(), json)
        assertFalse("/" in hit.directoryLabel, hit.directoryLabel)
    }

    @Test
    fun `long names and labels are truncated provider-side`() {
        fake.entries = listOf(entry("m".repeat(200) + ".txt", label = "L".repeat(100)))
        val hit = searchFiles(ctx, FileSearchQuery("m", 5), fake).single()
        assertEquals(MAX_FILE_NAME_CHARS, hit.name.length)
        assertEquals(MAX_DIRECTORY_LABEL_CHARS, hit.directoryLabel.length)
    }

    @Test
    fun `backend failure returns empty instead of throwing`() {
        val failing =
            object : FilesAssistantBackend {
                override fun loadEntries(context: Context): List<FileEntry> = throw SecurityException("denied")
            }
        assertEquals(emptyList(), searchFiles(ctx, FileSearchQuery("x", 5), failing))
    }
}
