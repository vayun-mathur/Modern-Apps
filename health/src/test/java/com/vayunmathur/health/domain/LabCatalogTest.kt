package com.vayunmathur.health.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LabCatalogTest {
    private val catalog = listOf(
        LabCatalogEntry("Glucose", "2345-7", "mg/dL", 70.0, 99.0, null, LabCatalogSource.Recorded),
        LabCatalogEntry("Sodium", "2951-2", "mmol/L", null, null, null, LabCatalogSource.Bundled),
        LabCatalogEntry("Hemoglobin A1c", null, "%", null, null, null, LabCatalogSource.Custom),
    )

    @Test fun pickerFilterBlankShowsCatalogue() {
        assertEquals(3, LabCatalogSearch.filter(catalog, "").size)
        assertEquals(listOf("Glucose"), LabCatalogSearch.filter(catalog, "glu").map { it.name })
        assertEquals(listOf("Hemoglobin A1c"), LabCatalogSearch.filter(catalog, "A1C").map { it.name })
    }

    @Test fun matcherMatchesNormalizedName() {
        assertEquals("Glucose", LabCatalogMatcher.match(" glucose ", catalog)?.name)
        assertEquals("Hemoglobin A1c", LabCatalogMatcher.match("hemoglobin a1c", catalog)?.name)
        assertEquals(null, LabCatalogMatcher.match("Ferritin", catalog))
    }

    @Test fun mergeDedupesByNamePreferringRecorded() {
        val merged = LabCatalogSearch.merge(
            catalog + LabCatalogEntry("glucose", null, "g/L", null, null, null, LabCatalogSource.Bundled),
        )
        assertEquals(3, merged.size)
        assertEquals("mg/dL", merged.first { it.name == "Glucose" }.unit)
        assertTrue(merged.first { it.name == "Glucose" }.source == LabCatalogSource.Recorded)
    }
}
