@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.health.platform

import android.content.Context
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.vayunmathur.health.data.LabDocument
import com.vayunmathur.health.data.LabResultEntry
import com.vayunmathur.health.data.LabTestCatalogEntry
import com.vayunmathur.health.data.MedicalKind
import com.vayunmathur.health.data.ReferenceCatalog
import com.vayunmathur.health.domain.ExtractedLabResult
import com.vayunmathur.health.domain.LabCatalogEntry
import com.vayunmathur.health.domain.LabCatalogMatcher
import com.vayunmathur.health.domain.LabCatalogSource
import com.vayunmathur.health.domain.LabExtraction
import com.vayunmathur.health.domain.LabExtractionParser
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.sdk.openassistant.OpenAssistant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.uuid.Uuid

/**
 * PDF lab import: pick -> store PDF -> render pages -> OpenAssistant vision
 * extraction -> review -> confirm writes. Nothing is written to the lab
 * tables before [confirmLabImport]; extraction failures are reported per
 * page and a total failure deletes the stored PDF and writes nothing.
 */
fun MedicalViewModel.startLabPdfImport(uri: Uri) {
    val app = getApplication<android.app.Application>()
    labImportStateFlow.value = MedicalViewModel.LabImportState(
        phase = MedicalViewModel.LabImportPhase.Working,
    )
    viewModelScope.launch {
        val assistant = OpenAssistant(app)
        if (!assistant.isAvailable()) {
            failLabImport(app, null, "Install OpenAssistant to import lab PDFs.")
            return@launch
        }
        val imported = withContext(Dispatchers.IO) { LabDocumentStore.import(app, uri) }
            ?: run { failLabImport(app, null, "Couldn't read PDF."); return@launch }
        val documentId = Uuid.random().toString()
        try {
            val rendered = withContext(Dispatchers.IO) {
                LabPdfRenderer.render(app, LabDocumentStore.fileFor(app, imported.fileName))
            }
            if (rendered.images.isEmpty()) {
                failLabImport(app, imported.fileName, "Couldn't render PDF.")
                return@launch
            }
            val failures = rendered.failedPages.map { "Couldn't render page $it." }.toMutableList()
            cappedPagesFailure(rendered)?.let { failures += it }
            val pages = rendered.images.mapNotNull { image ->
                image.nameWithoutExtension.removePrefix("page-").toIntOrNull()?.let { it to image }
            }
            // One extraction call per page, sequentially, on purpose:
            // the service keeps one warm model session across calls, each
            // page gets its own reply-token budget and its results stay
            // attributable to that page, and a slow or failing page is
            // reported for that page instead of sinking the whole document.
            // Sending every page in one call would share one reply budget
            // and one context across the document and lose page attribution.
            val extraction = extractLabResults(pages) { page, image ->
                assistant.generateJsonWithImages(
                    LabExtraction.prompt(page), LabExtraction.SCHEMA, listOf(image.absolutePath),
                )
            }
            val results = extraction.results
            failures += extraction.failures
            if (extraction.rejected > 0) {
                failures += "Skipped ${extraction.rejected} unreadable row(s)."
            }
            if (results.isEmpty()) {
                failLabImport(
                    app, imported.fileName,
                    failures.firstOrNull() ?: "No lab results found.",
                )
                return@launch
            }
            val catalog = buildLabCatalog()
            val matched = results.mapNotNull { r ->
                LabCatalogMatcher.match(r.name, catalog)?.let { LabExtraction.normalizeName(r.name) }
            }.toSet()
            labImportStateFlow.value = MedicalViewModel.LabImportState(
                phase = MedicalViewModel.LabImportPhase.Review,
                documentId = documentId,
                fileName = imported.fileName,
                displayName = imported.displayName,
                pageCount = rendered.pageCount,
                results = results,
                matchedNames = matched,
                failures = failures,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) {
                LabDocumentStore.delete(app, imported.fileName)
            }
            throw e
        } catch (e: Exception) {
            Log.error("MedicalLabImportOps", "Lab PDF import failed", e)
            failLabImport(app, imported.fileName, e.message ?: "Lab PDF import failed.")
        }
    }
}

/** Honest cap notice for a PDF longer than [LabPdfRenderer.MAX_PAGES], or null when nothing was capped. */
internal fun cappedPagesFailure(rendered: LabPdfRenderer.Rendered): String? =
    if (rendered.cappedPages.isEmpty()) {
        null
    } else {
        "Read ${LabPdfRenderer.MAX_PAGES} of ${rendered.pageCount} pages " +
            "(pages ${rendered.cappedPages.first()}–${rendered.cappedPages.last()} not extracted)."
    }

/** Outcome of extracting every rendered page: what parsed, what failed per page, what was dropped. */
internal data class LabPageExtraction(
    val results: List<ExtractedLabResult>,
    val failures: List<String>,
    val rejected: Int,
)

/**
 * Runs [extract] once per (page, image) in order and collects the outcome.
 * A page that throws (including the assistant's explicit timeout error) is
 * reported for that page and extraction continues with the next one; no
 * page's failure is hidden and no results are invented for it. Split out
 * so the flow is testable with a fake extractor — the production extractor
 * is OpenAssistant vision inference, which needs a device and a model.
 */
internal suspend fun extractLabResults(
    pages: List<Pair<Int, java.io.File>>,
    extract: suspend (page: Int, image: java.io.File) -> String,
): LabPageExtraction {
    val results = mutableListOf<ExtractedLabResult>()
    val failures = mutableListOf<String>()
    var rejected = 0
    for ((page, image) in pages) {
        try {
            val parsed = LabExtractionParser.parse(extract(page, image), page)
            results += parsed.results
            rejected += parsed.rejectedRows
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failures += "Page $page: ${e.message ?: "extraction failed"}"
        }
    }
    return LabPageExtraction(results, failures, rejected)
}

private suspend fun MedicalViewModel.failLabImport(app: Context, fileName: String?, message: String) {
    if (fileName != null) {
        withContext(Dispatchers.IO) { LabDocumentStore.delete(app, fileName) }
    }
    labImportStateFlow.value = MedicalViewModel.LabImportState(
        phase = MedicalViewModel.LabImportPhase.Failed, error = message,
    )
}

/** Catalogue from app-known data only: recorded tests, custom entries, bundled LOINC names/units. */
suspend fun MedicalViewModel.buildLabCatalog(query: String = ""): List<LabCatalogEntry> {
    val recorded = repository.getLabResultsFlow().first()
        .groupBy { LabExtraction.normalizeName(it.displayName) }
        .values.map { group ->
            val latest = group.maxBy { it.takenAt }
            LabCatalogEntry(
                latest.displayName, latest.loincCode, latest.unit,
                latest.referenceLow, latest.referenceHigh, latest.panel, LabCatalogSource.Recorded,
            )
        }
    val custom = repository.getLabCatalogEntries().map {
        LabCatalogEntry(it.displayName, it.loincCode, it.unit, it.referenceLow, it.referenceHigh, it.panel, LabCatalogSource.Custom)
    }
    val bundled = runCatching {
        if (query.isBlank()) ReferenceCatalog.browseLabs() else ReferenceCatalog.searchLabs(query)
    }.getOrDefault(emptyList()).map {
        LabCatalogEntry(it.name, it.code, it.unit, null, null, null, LabCatalogSource.Bundled)
    }
    val merged = com.vayunmathur.health.domain.LabCatalogSearch.merge(recorded + custom + bundled)
    return if (query.isBlank()) merged else {
        // Keep FTS-matched bundled entries even when the match came from LOINC's hidden alias column
        // (e.g. "HbA1c" or "ALT"), while still filtering recorded/custom entries by normalized name.
        val bundledKeys = bundled.mapTo(mutableSetOf()) { LabExtraction.normalizeName(it.name) }
        val q = LabExtraction.normalizeName(query)
        merged.filter { entry ->
            val norm = LabExtraction.normalizeName(entry.name)
            norm.contains(q) || norm in bundledKeys
        }
    }
}

/** Persists a genuinely new test name as a custom catalogue entry (no invented data). */
fun MedicalViewModel.ensureLabCatalogEntry(name: String, unit: String?) {
    viewModelScope.launch {
        val catalog = buildLabCatalog()
        if (LabCatalogMatcher.match(name, catalog) == null) {
            repository.upsertLabCatalogEntry(
                LabTestCatalogEntry(
                    id = Uuid.random().toString(), displayName = name.trim(),
                    unit = unit?.ifBlank { null },
                ),
            )
        }
    }
}

fun MedicalViewModel.removeExtractedResult(index: Int) {
    labImportStateFlow.value = labImportStateFlow.value.copy(
        results = labImportStateFlow.value.results.filterIndexed { i, _ -> i != index },
    )
}

fun MedicalViewModel.cancelLabImport() {
    val state = labImportStateFlow.value
    labImportStateFlow.value = MedicalViewModel.LabImportState()
    if (state.fileName.isNotBlank()) {
        val app = getApplication<android.app.Application>()
        viewModelScope.launch(Dispatchers.IO) {
            LabDocumentStore.delete(app, state.fileName)
        }
    }
}

/** The only writer in the import flow. Dedupe: same normalized test + date + value is skipped. */
@Suppress("TooGenericExceptionCaught")
fun MedicalViewModel.confirmLabImport() {
    val state = labImportStateFlow.value
    if (state.phase != MedicalViewModel.LabImportPhase.Review) return
    // Atomically leave Review before launching so a double-tap cannot run two imports concurrently.
    if (!labImportStateFlow.compareAndSet(state, MedicalViewModel.LabImportState())) return
    viewModelScope.launch {
        try {
            val catalog = buildLabCatalog().toMutableList()
            val existingKeys = repository.getLabResultsFlow().first().map { entry ->
                LabExtraction.dedupeKey(
                    ExtractedLabResult(
                        entry.displayName, entry.value, entry.valueText, entry.unit,
                        entry.referenceLow, entry.referenceHigh,
                        entry.takenAt.toLocalDate(), entry.panel, entry.sourcePage ?: 0,
                    ),
                )
            }.toMutableSet()
            val sizeBytes = withContext(Dispatchers.IO) {
                LabDocumentStore.fileFor(getApplication(), state.fileName).length()
            }
            repository.upsertLabDocument(
                LabDocument(
                    id = state.documentId, fileName = state.fileName, displayName = state.displayName,
                    sizeBytes = sizeBytes,
                    pageCount = state.pageCount, importedAt = Instant.now(),
                ),
            )
            val fallbackDate = today()
            for (result in state.results) {
                val effectiveDate = result.date ?: fallbackDate
                val key = LabExtraction.dedupeKey(result.copy(date = effectiveDate))
                if (key in existingKeys) continue
                existingKeys += key
                val match = LabCatalogMatcher.match(result.name, catalog)
                if (match == null) {
                    val trimmedName = result.name.trim()
                    repository.upsertLabCatalogEntry(
                        LabTestCatalogEntry(
                            id = Uuid.random().toString(), displayName = trimmedName,
                            unit = result.unit, referenceLow = result.referenceLow,
                            referenceHigh = result.referenceHigh, panel = result.panel,
                        ),
                    )
                    catalog += LabCatalogEntry(
                        name = trimmedName, unit = result.unit,
                        referenceLow = result.referenceLow, referenceHigh = result.referenceHigh,
                        panel = result.panel, source = LabCatalogSource.Custom,
                    )
                }
                val entry = LabResultEntry(
                    id = Uuid.random().toString(),
                    loincCode = match?.loincCode,
                    displayName = match?.name ?: result.name.trim(),
                    value = result.value, valueText = result.valueText,
                    unit = result.unit ?: match?.unit,
                    referenceLow = result.referenceLow ?: match?.referenceLow,
                    referenceHigh = result.referenceHigh ?: match?.referenceHigh,
                    takenAt = effectiveDate.toInstant(),
                    sourceDocumentId = state.documentId, sourcePage = result.page, panel = result.panel,
                )
                repository.upsertLabResult(entry)
                repository.markPending(MedicalKind.LabResult, entry.id)
                mirrorLabResult(entry.id)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error("MedicalLabImportOps", "Could not save imported lab results", e)
            AppMessages.show("Couldn\u2019t save imported lab results.")
        }
    }
}

/**
 * Opens the source PDF in the system viewer (the pdf app when installed).
 * Returns `false` when the stored file is missing or cannot be opened; missing
 * viewer apps are reported via [ExternalIntents] / [AppMessages].
 */
fun openLabDocument(context: Context, fileName: String): Boolean {
    if (!LabDocumentStore.exists(context, fileName)) return false
    val uri = try {
        LabDocumentStore.uriFor(context, fileName)
    } catch (e: IllegalArgumentException) {
        Log.error("MedicalLabImportOps", "Could not build FileProvider URI for lab PDF", e)
        return false
    }
    return try {
        ExternalIntents.openFile(context, uri, "application/pdf")
    } catch (e: SecurityException) {
        Log.error("MedicalLabImportOps", "Not allowed to open lab PDF", e)
        AppMessages.show("Couldn\u2019t open lab PDF.")
        false
    }
}

/**
 * Deletes the PDF but keeps its results: their source link then honestly
 * reports the document as gone instead of pretending it never existed.
 */
fun MedicalViewModel.deleteLabDocument(document: LabDocument) {
    viewModelScope.launch {
        repository.deleteLabDocument(document)
        withContext(Dispatchers.IO) {
            LabDocumentStore.delete(getApplication(), document.fileName)
        }
    }
}
