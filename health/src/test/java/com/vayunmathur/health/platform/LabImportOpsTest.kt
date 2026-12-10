package com.vayunmathur.health.platform

import android.app.Application
import android.os.Looper
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.domain.ExtractedLabResult
import com.vayunmathur.library.util.databases
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class LabImportOpsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest fun setup() {
        synchronized(databases) {
            if (databases[HealthDatabase::class] == null) {
                databases[HealthDatabase::class] = Room
                    .inMemoryDatabaseBuilder(context, HealthDatabase::class.java)
                    .allowMainThreadQueries().build()
            }
        }
    }

    private fun repo() = HealthRepository.get(context)
    private fun vm() = MedicalViewModel(context, repo())

    private suspend fun settle(cond: suspend () -> Boolean) {
        repeat(200) { Shadows.shadowOf(Looper.getMainLooper()).idle(); if (cond()) return; delay(5) }
    }

    // Slow pages must complete through the extraction flow: the fake pays
    // a delay per page (the shape of real on-device inference, which the
    // old 45 s service / 60 s SDK budgets cut off) and every page's rows
    // still arrive, attributed to their own page.
    @Test fun delayedPagesCompleteThroughExtractionFlow() = runTest {
        val pages = (1..3).map { page -> page to java.io.File("page-$page.png") }
        val out = extractLabResults(pages) { page, _ ->
            delay(50)
            """{"results":[{"name":"Test$page","value":$page,"unit":"mg/dL"}]}"""
        }
        assertEquals(listOf("Test1", "Test2", "Test3"), out.results.map { it.name })
        assertEquals(listOf(1, 2, 3), out.results.map { it.page })
        assertTrue(out.failures.isEmpty(), out.failures.toString())
        assertEquals(0, out.rejected)
    }

    @Test fun failedPageIsReportedAndOtherPagesContinue() = runTest {
        val pages = (1..3).map { page -> page to java.io.File("page-$page.png") }
        val out = extractLabResults(pages) { page, _ ->
            if (page == 2) throw IllegalStateException("OpenAssistant did not respond within 330 seconds")
            """{"results":[{"name":"Test$page","value":$page}]}"""
        }
        assertEquals(listOf("Test1", "Test3"), out.results.map { it.name })
        assertEquals(1, out.failures.size)
        assertTrue(out.failures.single().startsWith("Page 2:"), out.failures.toString())
        assertTrue(out.failures.single().contains("did not respond"), out.failures.toString())
    }

    @Test fun malformedRowsCountAsRejectedNotResults() = runTest {
        val out = extractLabResults(listOf(1 to java.io.File("page-1.png"))) { _, _ ->
            """{"results":[{"value":3},{"name":"Glucose","value":95}]}"""
        }
        assertEquals(listOf("Glucose"), out.results.map { it.name })
        assertEquals(1, out.rejected)
    }

    @Test fun cappedPagesAreReportedAsCapNotRenderFailure() {
        val capped = LabPdfRenderer.Rendered(
            pageCount = 57, images = emptyList(), failedPages = emptyList(), cappedPages = (51..57).toList(),
        )
        val message = cappedPagesFailure(capped)
        assertTrue(message!!.contains("57 pages"), message)
        assertTrue(message.contains("51–57"), message)
        assertTrue(message.contains("not extracted"), message)
        val uncapped = LabPdfRenderer.Rendered(pageCount = 3, images = emptyList(), failedPages = emptyList())
        assertEquals(null, cappedPagesFailure(uncapped))
    }

    @Test fun confirmationGateWritesLinkageAndDedupes() = runTest {
        val vm = vm()
        val result = ExtractedLabResult(
            "Glucose", 95.0, null, "mg/dL", 70.0, 99.0, LocalDate(2026, 1, 2), "Metabolic", 2,
        )
        vm.labImportStateFlow.value = MedicalViewModel.LabImportState(
            phase = MedicalViewModel.LabImportPhase.Review,
            documentId = "doc-1", fileName = "missing.pdf", displayName = "labs.pdf",
            pageCount = 3, results = listOf(result),
        )
        // Gate: review state alone writes nothing.
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(repo().getLabResultsFlow().first().none { it.sourceDocumentId == "doc-1" })

        vm.confirmLabImport()
        settle { repo().getLabResultsForDocument("doc-1").isNotEmpty() }
        val rows = repo().getLabResultsForDocument("doc-1")
        assertEquals(1, rows.size)
        assertEquals(2, rows[0].sourcePage)
        assertEquals("Metabolic", rows[0].panel)
        assertEquals("doc-1", repo().getLabDocument("doc-1")?.id)

        // Re-import of same test+date+value is deduped.
        vm.labImportStateFlow.value = MedicalViewModel.LabImportState(
            phase = MedicalViewModel.LabImportPhase.Review,
            documentId = "doc-2", fileName = "missing2.pdf", displayName = "labs2.pdf",
            pageCount = 1, results = listOf(result),
        )
        vm.confirmLabImport()
        settle { repo().getLabDocument("doc-2") != null }
        assertEquals(1, repo().getLabResultsFlow().first().count { it.displayName == "Glucose" })
    }

    @Test fun confirmDedupesUndatedResultsAndAvoidsDuplicateCustomCatalogEntries() = runTest {
        val vm = vm()
        val undated1 = ExtractedLabResult(
            "Unique Marker X", 12.0, null, "U/L", null, null, null, null, 1,
        )
        val undated2 = ExtractedLabResult(
            "Unique Marker X", 18.0, null, "U/L", null, null, null, null, 2,
        )
        vm.labImportStateFlow.value = MedicalViewModel.LabImportState(
            phase = MedicalViewModel.LabImportPhase.Review,
            documentId = "doc-undated-1", fileName = "u1.pdf", displayName = "u1.pdf",
            pageCount = 2, results = listOf(undated1, undated2),
        )
        vm.confirmLabImport()
        // Immediate double-confirm must be a no-op.
        vm.confirmLabImport()
        settle { repo().getLabResultsForDocument("doc-undated-1").size == 2 }

        assertEquals(
            1,
            repo().getLabCatalogEntries().count { it.displayName == "Unique Marker X" },
            "duplicate custom catalog entries must not be created within one import",
        )

        // Re-importing the exact same undated result on the same day must dedupe.
        vm.labImportStateFlow.value = MedicalViewModel.LabImportState(
            phase = MedicalViewModel.LabImportPhase.Review,
            documentId = "doc-undated-2", fileName = "u2.pdf", displayName = "u2.pdf",
            pageCount = 1, results = listOf(undated1),
        )
        vm.confirmLabImport()
        settle { repo().getLabDocument("doc-undated-2") != null }
        assertEquals(
            2,
            repo().getLabResultsFlow().first().count { it.displayName == "Unique Marker X" },
        )
    }

    @Test fun extractLabResultsPropagatesCancellationException() = runTest {
        var threwCancellation = false
        try {
            extractLabResults(listOf(1 to java.io.File("page-1.png"))) { _, _ ->
                throw kotlinx.coroutines.CancellationException("cancelled")
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            threwCancellation = true
        }
        assertTrue(threwCancellation)
    }
}
