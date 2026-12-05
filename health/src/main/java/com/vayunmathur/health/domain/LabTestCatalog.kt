package com.vayunmathur.health.domain

/** Where a catalogue entry came from. No source invents reference ranges. */
enum class LabCatalogSource { Bundled, Recorded, Custom, Proposed }

/** A pickable lab test: name plus the unit/range the app actually knows. */
data class LabCatalogEntry(
    val name: String,
    val loincCode: String? = null,
    val unit: String? = null,
    val referenceLow: Double? = null,
    val referenceHigh: Double? = null,
    val panel: String? = null,
    val source: LabCatalogSource = LabCatalogSource.Custom,
)

/** Pure picker filtering over a merged catalogue. */
object LabCatalogSearch {
    fun filter(entries: List<LabCatalogEntry>, query: String): List<LabCatalogEntry> {
        val q = LabExtraction.normalizeName(query)
        if (q.isBlank()) return entries
        return entries.filter { LabExtraction.normalizeName(it.name).contains(q) }
    }

    /** Dedupe by normalized name; Recorded beats Custom beats Bundled (richest known fields win). */
    fun merge(entries: List<LabCatalogEntry>): List<LabCatalogEntry> {
        val rank = mapOf(
            LabCatalogSource.Recorded to 0, LabCatalogSource.Custom to 1,
            LabCatalogSource.Proposed to 2, LabCatalogSource.Bundled to 3,
        )
        return entries.groupBy { LabExtraction.normalizeName(it.name) }
            .values.map { group -> group.minBy { rank[it.source] ?: 9 } }
            .sortedBy { LabExtraction.normalizeName(it.name) }
    }
}

/** Extraction-to-catalogue matching by normalized name. */
object LabCatalogMatcher {
    fun match(name: String, catalog: List<LabCatalogEntry>): LabCatalogEntry? {
        val n = LabExtraction.normalizeName(name)
        return catalog.firstOrNull { LabExtraction.normalizeName(it.name) == n }
    }
}
