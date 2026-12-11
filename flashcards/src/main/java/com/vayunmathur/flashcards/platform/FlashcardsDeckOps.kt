package com.vayunmathur.flashcards.platform

import android.app.Application
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.flashcards.R
import com.vayunmathur.flashcards.data.Deck
import com.vayunmathur.flashcards.data.FIELD_SEPARATOR
import com.vayunmathur.flashcards.data.Note
import com.vayunmathur.flashcards.data.deleteCardsByDeckImpl
import com.vayunmathur.flashcards.data.deleteDeckImpl
import com.vayunmathur.flashcards.data.deleteNotesByDeckImpl
import com.vayunmathur.flashcards.data.deleteReviewLogsByDeckImpl
import com.vayunmathur.flashcards.data.getCardsByDeckImpl
import com.vayunmathur.flashcards.data.getDeckImpl
import com.vayunmathur.flashcards.data.getNotesByDeckImpl
import com.vayunmathur.flashcards.data.getReviewLogsByDeckOrderedImpl
import com.vayunmathur.flashcards.data.insertReviewLogImpl
import com.vayunmathur.flashcards.data.regenerateCardsImpl
import com.vayunmathur.flashcards.data.upsertCardsImpl
import com.vayunmathur.flashcards.data.upsertDeckImpl
import com.vayunmathur.flashcards.data.upsertNoteImpl
import com.vayunmathur.flashcards.data.upsertNotesImpl
import com.vayunmathur.flashcards.domain.DeckIo
import com.vayunmathur.flashcards.ui.isZip
import com.vayunmathur.flashcards.ui.queryFileName
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import com.vayunmathur.library.ui.R as UiR

// ------------------------------------------------------------------
// Deck writes + CSV import/export — moved from FlashcardsViewModel.kt
// (TooManyFunctions/LargeClass split); behavior identical.
// ------------------------------------------------------------------

internal fun FlashcardsViewModel.launchIoImpl(block: suspend () -> Unit): kotlinx.coroutines.Job =
    viewModelScope.launch(Dispatchers.IO) { block() }

internal fun FlashcardsViewModel.upsertDeckImpl(deck: Deck): kotlinx.coroutines.Job =
    launchIoImpl { repository.upsertDeckImpl(deck) }

internal fun FlashcardsViewModel.addDeckImpl(name: String) = launchIoImpl {
    val s = settings.value
    repository.upsertDeckImpl(
        Deck(
            name = name,
            newPerDay = s.newPerDay,
            maxReviewsPerDay = s.maxReviews,
            desiredRetention = s.desiredRetention,
        ),
    )
}

internal fun FlashcardsViewModel.deleteDeckImpl(deck: Deck) = launchIoImpl {
    val notes = repository.getNotesByDeckImpl(deck.id)
    val cards = repository.getCardsByDeckImpl(deck.id)
    val logs = repository.getReviewLogsByDeckOrderedImpl(deck.id)
    repository.deleteCardsByDeckImpl(deck.id)
    repository.deleteNotesByDeckImpl(deck.id)
    repository.deleteReviewLogsByDeckImpl(deck.id)
    repository.deleteDeckImpl(deck)
    AppMessages.show(
        getApplication<Application>().getString(R.string.deleted),
        actionLabel = getApplication<Application>().getString(UiR.string.undo),
        duration = AppMessages.Duration.Long,
    ) {
        launchIoImpl {
            repository.upsertDeckImpl(deck)
            if (notes.isNotEmpty()) repository.upsertNotesImpl(notes)
            if (cards.isNotEmpty()) repository.upsertCardsImpl(cards)
            logs.forEach { repository.insertReviewLogImpl(it) }
        }
    }
}

internal fun FlashcardsViewModel.reorderDecksImpl(decks: List<Deck>) =
    launchIoImpl { decks.forEach { repository.upsertDeckImpl(it) } }

/** Detects whether [uri] is an `.apkg` zip or CSV on an IO thread and imports it. */
internal fun FlashcardsViewModel.importFileImpl(deckId: Long, uri: Uri) = launchIoImpl {
    val context = getApplication<Application>()
    val isApkg = withContext(Dispatchers.IO) {
        val name = queryFileName(context, uri).orEmpty()
        name.endsWith(".apkg", ignoreCase = true) || isZip(context, uri)
    }
    if (isApkg) importApkgImpl(uri) else importCsvImpl(deckId, uri)
}

/** Imports a `front,back` CSV into [deckId] with a size cap and error surfacing. */
internal fun FlashcardsViewModel.importCsvImpl(deckId: Long, uri: Uri) = launchIoImpl {
    val context = getApplication<Application>()
    try {
        val basicId = FlashcardsViewModel.BASIC_NOTE_TYPE_ID
        val cfg = loadNoteTypesImpl().firstOrNull { it.noteType.id == basicId } ?: return@launchIoImpl
        val text = withContext(Dispatchers.IO) { readBoundedUtf8(context, uri, MAX_CSV_BYTES) }
            ?: run {
                AppMessages.show(context.getString(R.string.import_failed))
                return@launchIoImpl
            }
        val rows = DeckIo.parseCsv(text)
        if (rows.isEmpty()) return@launchIoImpl
        var position = repository.getNotesByDeckImpl(deckId).maxOfOrNull { it.position } ?: 0.0
        rows.forEach { (front, back) ->
            position += 1.0
            val note = Note(
                noteTypeId = FlashcardsViewModel.BASIC_NOTE_TYPE_ID,
                deckId = deckId,
                guid = FlashcardsViewModel.randomGuid(),
                flds = listOf(front, back).joinToString(FIELD_SEPARATOR),
                sortField = front,
                mod = FlashcardsViewModel.nowSeconds(),
                position = position,
            )
            val id = repository.upsertNoteImpl(note)
            repository.regenerateCardsImpl(note.copy(id = id), cfg.noteType, cfg.templates, cfg.fields)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Log.error(DECK_OPS_TAG, "CSV import IO failure", e)
        AppMessages.show(context.getString(R.string.import_failed))
    } catch (e: SecurityException) {
        Log.error(DECK_OPS_TAG, "CSV import permission denied", e)
        AppMessages.show(context.getString(R.string.import_failed))
    }
}

private fun readBoundedUtf8(context: Application, uri: Uri, maxBytes: Int): String? =
    context.contentResolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(CSV_BUFFER_BYTES)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) throw IOException("CSV exceeds $maxBytes bytes")
            out.write(buf, 0, n)
        }
        out.toString(Charsets.UTF_8.name())
    }

/** Exports a deck's notes as `front,back` CSV and shares it. */
internal fun FlashcardsViewModel.exportCsvImpl(deckId: Long) = launchIoImpl {
    val context = getApplication<Application>()
    try {
        val notes = repository.getNotesByDeckImpl(deckId).sortedBy { it.position }
        val rows = notes.map { note ->
            val fields = note.fieldList
            stripTextImpl(fields.getOrNull(0).orEmpty()) to stripTextImpl(fields.getOrNull(1).orEmpty())
        }
        val uri = withContext(Dispatchers.IO) {
            val dir = java.io.File(context.cacheDir, "shared_decks").apply { mkdirs() }
            val deck = repository.getDeckImpl(deckId)
            val safe = (deck?.name ?: "deck").replace(Regex("[^A-Za-z0-9._-]"), "_")
            val file = java.io.File(dir, "$safe.csv")
            file.writeText(DeckIo.writeCsv(rows))
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
        shareRequestsFlow.emit(uri)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Log.error(DECK_OPS_TAG, "CSV export failed", e)
        AppMessages.show(context.getString(R.string.export_failed))
    } catch (e: IllegalArgumentException) {
        Log.error(DECK_OPS_TAG, "CSV export URI resolution failed", e)
        AppMessages.show(context.getString(R.string.export_failed))
    }
}

internal fun FlashcardsViewModel.stripTextImpl(md: String): String =
    Regex("<[^>]+>").replace(md, "").replace("\n", " ").trim()

private const val DECK_OPS_TAG = "FlashcardsDeckOps"
private const val MAX_CSV_BYTES = 20 * 1024 * 1024
private const val CSV_BUFFER_BYTES = 8 * 1024
