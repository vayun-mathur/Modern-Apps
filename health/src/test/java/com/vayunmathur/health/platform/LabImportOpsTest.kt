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
}
