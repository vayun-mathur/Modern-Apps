package com.vayunmathur.library.util

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.sdk.games.GameHubClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class CoreLibraryAuditRegressionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    class DenyingProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = throw SecurityException("Permission Denial: reading $uri")

        override fun getType(uri: Uri): String? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    @Test
    fun intentHelperFallsBackToPathWhenContentResolverDeniesAccess() {
        Robolectric
            .buildContentProvider(DenyingProvider::class.java)
            .create("com.vayunmathur.test.denied")
        val uri = Uri.parse("content://com.vayunmathur.test.denied/docs/report.pdf")
        assertEquals("report.pdf", IntentHelper.getFileName(context, uri))
    }

    @Test
    fun intentHelperExtractsUrisFromActionViewAndSend() {
        val uri = Uri.parse("content://example/item.txt")
        val viewIntent = Intent(Intent.ACTION_VIEW).apply { data = uri }
        assertEquals(listOf(uri), IntentHelper.getUrisFromIntent(viewIntent))

        val sendIntent = Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_STREAM, uri) }
        assertEquals(listOf(uri), IntentHelper.getUrisFromIntent(sendIntent))
    }

    @Test
    fun parseMarkdownHandlesAllConstructsWithoutForceUnwrapCrash() {
        val sample =
            listOf(
                "# Heading 1",
                "- [x] Done task",
                "- [ ] Open task",
                "  1. Nested numbered",
                "**Bold** and *italic* and `code` and [link](https://example.com)",
                "```",
                "val x = 1",
                "```",
                "\$\\mathbf{x} + \\frac{1}{2}\$",
            ).joinToString("\n")
        val withMarkers = parseMarkdown(sample, showMarkers = true)
        val withoutMarkers = parseMarkdown(sample, showMarkers = false)
        assertTrue(withMarkers.text.contains("Heading 1"))
        assertTrue(withoutMarkers.text.contains("link"))
    }

    @Test
    fun dailyStreakReporterPropagatesCancellation() =
        runBlocking {
            val job =
                launch {
                    cancel(CancellationException("cancelled before report"))
                    DailyStreakReporter.report(context, "chess", DailyChallengeStore.Streak(1, 2), 100L)
                }
            job.join()
            assertTrue(job.isCancelled)
        }

    @Test
    fun gameHubSessionReporterCloseStopsScopeCleanly() {
        val reporter = GameHubSessionReporter(GameHubClient(context, "chess"))
        reporter.start()
        reporter.end()
        reporter.close()
    }
}
