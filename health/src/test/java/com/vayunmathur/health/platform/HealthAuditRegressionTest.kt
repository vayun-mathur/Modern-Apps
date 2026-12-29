package com.vayunmathur.health.platform

import android.app.Application
import android.os.Looper
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.ConditionEntry
import com.vayunmathur.health.data.ConditionStatus
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.domain.FhirRecords
import com.vayunmathur.library.util.databases
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.time.Instant
import java.util.Locale
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class HealthAuditRegressionTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setup() {
        synchronized(databases) {
            if (databases[HealthDatabase::class] == null) {
                databases[HealthDatabase::class] =
                    Room
                        .inMemoryDatabaseBuilder(context, HealthDatabase::class.java)
                        .allowMainThreadQueries()
                        .build()
            }
        }
    }

    private fun repo() = HealthRepository.get(context)

    private suspend fun settle(cond: suspend () -> Boolean) {
        repeat(200) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            delay(5)
        }
    }

    @Test
    fun `nextPeriodAnchor allows returning to current week month and year from later sub-days`() {
        // Week tab: today is Tue 2026-12-08; anchor is Fri 2026-12-04 (previous week).
        // Naive anchor + 7d = 2026-12-11 > today, which used to disable forward navigation.
        assertEquals(
            LocalDate(2026, 12, 8),
            HealthChartData.nextPeriodAnchor(
                LocalDate(2026, 12, 4),
                selectedTab = 1,
                today = LocalDate(2026, 12, 8),
                locale = Locale.US,
            ),
        )
        // Already in current week (Sun 2026-12-06..Sat 2026-12-12 in en-US): no next week.
        assertNull(
            HealthChartData.nextPeriodAnchor(
                LocalDate(2026, 12, 6),
                selectedTab = 1,
                today = LocalDate(2026, 12, 8),
                locale = Locale.US,
            ),
        )

        // Month tab: today is 2026-04-10; anchor is 2026-03-25. Next month (April) must be reachable.
        assertEquals(
            LocalDate(2026, 4, 10),
            HealthChartData.nextPeriodAnchor(LocalDate(2026, 3, 25), selectedTab = 2, today = LocalDate(2026, 4, 10)),
        )
        assertNull(
            HealthChartData.nextPeriodAnchor(LocalDate(2026, 4, 1), selectedTab = 2, today = LocalDate(2026, 4, 10)),
        )

        // Year tab: today is 2026-02-10; anchor is 2025-10-15. Next year (2026) must be reachable.
        assertEquals(
            LocalDate(2026, 2, 10),
            HealthChartData.nextPeriodAnchor(LocalDate(2025, 10, 15), selectedTab = 3, today = LocalDate(2026, 2, 10)),
        )
        assertNull(
            HealthChartData.nextPeriodAnchor(LocalDate(2026, 1, 1), selectedTab = 3, today = LocalDate(2026, 2, 10)),
        )

        // Day tab: strictly advances up to today.
        assertEquals(
            LocalDate(2026, 4, 10),
            HealthChartData.nextPeriodAnchor(LocalDate(2026, 4, 9), selectedTab = 0, today = LocalDate(2026, 4, 10)),
        )
        assertNull(
            HealthChartData.nextPeriodAnchor(LocalDate(2026, 4, 10), selectedTab = 0, today = LocalDate(2026, 4, 10)),
        )
    }

    @Test
    fun `fhir parsers tolerate non-primitive numeric fields without throwing`() {
        val malformedLab =
            """
            {
              "resourceType": "Observation",
              "id": "obs-bad-num",
              "code": {"text": "Glucose"},
              "effectiveDateTime": "2026-01-10",
              "valueQuantity": {"value": {"nested": 1}, "unit": "mg/dL"},
              "referenceRange": [{"low": {"value": []}, "high": {"value": {}}}]
            }
            """.trimIndent()
        val parsedLab = FhirRecords.parseLabResult(malformedLab, "src")
        assertNotNull(parsedLab)
        assertNull(parsedLab.value)
        assertNull(parsedLab.referenceLow)
        assertNull(parsedLab.referenceHigh)

        val malformedMed =
            """
            {
              "resourceType": "MedicationRequest",
              "id": "med-bad-period",
              "status": "active",
              "medicationCodeableConcept": {"text": "Aspirin"},
              "authoredOn": "2026-01-10",
              "dosageInstruction": [{
                "timing": {"repeat": {"timeOfDay": ["08:00:00"], "period": {}, "periodUnit": "d"}}
              }]
            }
            """.trimIndent()
        assertNotNull(FhirRecords.parseMedicationRequest(malformedMed, "src"))

        val malformedImm =
            """
            {
              "resourceType": "Immunization",
              "id": "imm-bad-dose",
              "vaccineCode": {"text": "Flu"},
              "occurrenceDateTime": "2026-01-10",
              "doseQuantity": {"value": [], "unit": "mL"}
            }
            """.trimIndent()
        val parsedImm = FhirRecords.parseImmunization(malformedImm, "src")
        assertNotNull(parsedImm)
        assertNull(parsedImm.doseQuantity)
    }

    @Test
    fun `saving a condition with non-resolved status clears hidden resolvedAt`() =
        runTest {
            val vm = MedicalViewModel(context, repo())
            val existing =
                ConditionEntry(
                    id = "cond-clear-resolved",
                    displayName = "Asthma",
                    status = ConditionStatus.Resolved,
                    onsetAt = Instant.parse("2020-01-01T00:00:00Z"),
                    resolvedAt = Instant.parse("2023-05-01T00:00:00Z"),
                )
            repo().upsertCondition(existing)

            vm.conditionDraftState.value =
                MedicalViewModel.ConditionDraft(
                    editingId = existing.id,
                    displayName = existing.displayName,
                    status = ConditionStatus.Recurrence,
                    onsetOn = LocalDate(2020, 1, 1),
                    resolvedOn = LocalDate(2023, 5, 1),
                )
            vm.saveConditionDraft()
            settle { repo().getCondition(existing.id)?.status == ConditionStatus.Recurrence }
            assertNull(repo().getCondition(existing.id)?.resolvedAt)
        }

    @Test
    fun `saving a lab draft parses thousands-separated numbers without corrupting magnitude`() =
        runTest {
            val vm = MedicalViewModel(context, repo())
            vm.labDraftState.value =
                MedicalViewModel.LabResultDraft(
                    displayName = "Platelet Audit Test",
                    value = "250,000",
                    unit = "K/uL",
                    referenceLow = "150,000",
                    referenceHigh = "400,000",
                    takenOn = LocalDate(2026, 2, 1),
                )
            vm.saveLabDraft()
            settle { repo().getLabResultsFlow().first().any { it.displayName == "Platelet Audit Test" } }
            val saved = repo().getLabResultsFlow().first().first { it.displayName == "Platelet Audit Test" }
            assertEquals(250000.0, saved.value)
            assertEquals(150000.0, saved.referenceLow)
            assertEquals(400000.0, saved.referenceHigh)
        }
}
