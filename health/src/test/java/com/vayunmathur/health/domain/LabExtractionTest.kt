package com.vayunmathur.health.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LabExtractionTest {
    @Test fun parsesNumericAndQualitativeRows() {
        val out = LabExtractionParser.parse(
            """{"results":[{"name":"Glucose","value":95,"unit":"mg/dL","referenceLow":70,"referenceHigh":99,"date":"2026-01-02","panel":"Metabolic"},{"name":"HIV screen","value":"Not detected","date":"2026-01-02"}]}""",
            page = 1,
        )
        assertEquals(2, out.results.size)
        assertEquals(95.0, out.results[0].value)
        assertEquals("Metabolic", out.results[0].panel)
        assertEquals(1, out.results[0].page)
        assertNull(out.results[1].value)
        assertEquals("Not detected", out.results[1].valueText)
    }

    @Test fun malformedOutputRejected() {
        assertTrue(LabExtractionParser.parse("not json", 1).results.isEmpty())
        assertTrue(LabExtractionParser.parse("""{"nope":[]}""", 1).results.isEmpty())
        val out = LabExtractionParser.parse("""{"results":[{"name":"  "},{"name":"Sodium","value":"140"}]}""", 2)
        assertEquals(1, out.results.size)
        assertEquals(1, out.rejectedRows)
        assertEquals(140.0, out.results[0].value)
    }

    @Test fun clampsLengthsAndDropsInvertedRange() {
        val long = "x".repeat(300)
        val out = LabExtractionParser.parse(
            """{"results":[{"name":"$long","value":1,"unit":"$long","referenceLow":10,"referenceHigh":5,"date":"bad"}]}""",
            page = 3,
        )
        val r = out.results.single()
        assertTrue(r.name.length <= LabExtraction.MAX_NAME)
        assertTrue((r.unit?.length ?: 0) <= LabExtraction.MAX_UNIT)
        assertNull(r.referenceLow); assertNull(r.referenceHigh); assertNull(r.date)
    }

    @Test fun dedupeKeyIgnoresCaseAndWhitespace() {
        val a = ExtractedLabResult(" Glucose ", 95.0, null, "mg/dL", null, null, kotlinx.datetime.LocalDate(2026,1,2), null, 1)
        val b = a.copy(name = "glucose")
        assertEquals(LabExtraction.dedupeKey(a), LabExtraction.dedupeKey(b))
    }

    @Test fun parsesThousandsCommasAndEuropeanDecimalsAndRejectsNonFinite() {
        assertEquals(1200.0, LabExtraction.parseLabDouble("1,200"))
        assertEquals(250000.0, LabExtraction.parseLabDouble("250,000"))
        assertEquals(1234.5, LabExtraction.parseLabDouble("1,234.5"))
        assertEquals(5.4, LabExtraction.parseLabDouble("5,4"))
        assertEquals(12.35, LabExtraction.parseLabDouble("12,35"))
        assertNull(LabExtraction.parseLabDouble("NaN"))
        assertNull(LabExtraction.parseLabDouble("Infinity"))

        val out = LabExtractionParser.parse(
            """{"results":[{"name":"Platelets","value":"250,000","unit":"K/uL"},{"name":"A1c","value":"5,6","unit":"%"},{"name":"Bad","value":"Infinity"}]}""",
            page = 1,
        )
        assertEquals(3, out.results.size)
        assertEquals(250000.0, out.results[0].value)
        assertEquals(5.6, out.results[1].value)
        assertNull(out.results[2].value)
        assertEquals("Infinity", out.results[2].valueText)
    }
}
