package com.vayunmathur.notes.platform

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.AnnotatedString
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.IntentHelper
import com.vayunmathur.library.util.parseMarkdown
import com.vayunmathur.notes.R
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NotesRepository
import com.vayunmathur.notes.domain.TagCount
import com.vayunmathur.notes.domain.filterIndexedNotes
import com.vayunmathur.notes.domain.noteSearchHaystack
import com.vayunmathur.notes.domain.tagKey
import com.vayunmathur.notes.intents.LaunchIntentContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import com.vayunmathur.notes.domain.tagCounts as countTags

/** ViewModel owning notes list, editor, import, and share state. */
class NotesViewModel(
    application: Application,
    private val repository: NotesRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : AndroidViewModel(application) {
    private val loadedNotes: StateFlow<Pair<List<Note>, Boolean>> =
        repository.notes
            .map { it to true }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList<Note>() to false)

    val notes: StateFlow<List<Note>> =
        loadedNotes
            .map { it.first }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Every tag across the live notes, most used first: the list filter row and editor autocomplete. */
    val tagCounts: StateFlow<List<TagCount>> =
        notes
            .map { list -> countTags(list.map { it.tags }) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** ISO-8601 (`YYYY-MM-DD`) dates that currently have a saved live journal entry. */
    val journalDates: StateFlow<Set<String>> =
        repository.journalDates
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Live Room flow for the journal entry on [dateIso] (`YYYY-MM-DD`), or null if none exists. */
    fun journalNoteByDateFlow(dateIso: String): Flow<Note?> = repository.journalNoteByDateFlow(dateIso)

    val searchQuery: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SEARCH_QUERY, "")

    val selectedTag: StateFlow<String?> = savedStateHandle.getStateFlow(KEY_SELECTED_TAG, null)

    fun setSearchQuery(query: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = query
    }

    fun setSelectedTag(tag: String?) {
        savedStateHandle[KEY_SELECTED_TAG] = tag
    }

    /**
     * Each note paired with its precomputed lowercase search haystack.
     * Built once per change to the note list rather than once per keystroke
     * (the contacts `ContactViewModel` pattern): scanning full note bodies
     * between frames of typing was the expensive half of list search, and
     * none of it depends on what was typed.
     */
    private val searchIndex: StateFlow<Pair<List<Pair<Note, String>>, Boolean>> =
        loadedNotes
            .map { (all, loaded) -> all.map { it to noteSearchHaystack(it) } to loaded }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList<Pair<Note, String>>() to false)

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once the notes DAO emits at least once and initial filtering finishes. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    /** Alias kept for callers checking whether initial notes have loaded. */
    val hasLoadedNotes: StateFlow<Boolean> = hasLoaded

    /**
     * The list the UI draws: [searchIndex] filtered by the debounced query
     * and the selected tag, off the main thread. Filtering used to run in
     * `remember{}` on the composition thread in `NotesListScreen`.
     */
    @OptIn(FlowPreview::class)
    val filteredNotes: StateFlow<List<Note>> =
        combine(
            searchIndex,
            searchQuery.debounce { if (it.isEmpty()) 0L else SEARCH_DEBOUNCE_MS },
            selectedTag,
        ) { (indexed, loaded), query, tag ->
            filterIndexedNotes(indexed, query, tag) to loaded
        }.flowOn(Dispatchers.Default)
            .onEach { (_, loaded) -> if (loaded) _hasLoaded.value = true }
            .map { it.first }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Ids and syncIds deleted from the UI, so a debounced save or dispose-time
    // flush cannot resurrect a note the user just deleted. Never records id 0:
    // unsaved drafts are matched by their unique syncId so deleting one draft
    // never drops future new notes.
    private val deletedNoteIds = mutableSetOf<Long>()
    private val deletedSyncIds = mutableSetOf<String>()

    private fun isNoteDeleted(note: Note): Boolean =
        synchronized(deletedNoteIds) {
            (note.id != 0L && note.id in deletedNoteIds) ||
                (note.syncId.isNotBlank() && note.syncId in deletedSyncIds)
        }

    fun delete(note: Note) {
        synchronized(deletedNoteIds) {
            if (note.id != 0L) deletedNoteIds.add(note.id)
            if (note.syncId.isNotBlank()) deletedSyncIds.add(note.syncId)
        }
        viewModelScope.launch(Dispatchers.IO) { repository.delete(note) }
    }

    /**
     * Tombstones every persisted note matching [ids] or [syncIds] and marks those
     * identifiers deleted synchronously so a disposing editor's debounced flush
     * cannot resurrect a just-deleted note or unsaved draft.
     */
    fun deleteNotes(
        ids: List<Long>,
        syncIds: List<String> = emptyList(),
    ) {
        val idSet = ids.filter { it != 0L }.toSet()
        val syncIdSet = syncIds.filter { it.isNotBlank() }.toSet()
        if (idSet.isEmpty() && syncIdSet.isEmpty()) return
        synchronized(deletedNoteIds) {
            deletedNoteIds.addAll(idSet)
            deletedSyncIds.addAll(syncIdSet)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val matches =
                repository.getAllIncludingDeleted().filter {
                    !it.deleted && (it.id in idSet || it.syncId in syncIdSet)
                }
            matches.forEach { repository.delete(it) }
            val deletedSyncs = matches.mapTo(HashSet()) { it.syncId }
            syncIdSet.filter { it !in deletedSyncs }.forEach { syncId ->
                repository.tombstoneBySyncId(syncId)
            }
        }
    }

    fun upsertAll(notes: List<Note>) {
        viewModelScope.launch(Dispatchers.IO) { repository.upsertAll(notes) }
    }

    /**
     * Deletes the image file [fileName] only when nothing still references
     * it. Image files are content-addressed (see [NoteImageStore.import]):
     * identical images dedupe to one shared file, so deleting one image
     * block must not delete the file while another note — or another block
     * in the same note ([stillReferenced], computed by the caller after the
     * block is removed locally) — still points at it. The note being edited
     * is excluded from the database check because its stored copy still
     * contains the just-removed block until the debounced save lands.
     */
    fun deleteImageIfUnreferenced(
        fileName: String,
        excludingNoteId: Long,
        stillReferenced: Boolean,
    ) {
        if (stillReferenced) return
        viewModelScope.launch(Dispatchers.IO) {
            if (!repository.isImageReferenced(fileName, excludingNoteId)) {
                NoteImageStore.delete(getApplication(), fileName)
            }
        }
    }

    fun renameTag(
        from: String,
        to: String,
    ) {
        val selected = selectedTag.value
        if (selected != null && tagKey(selected) == tagKey(from)) {
            setSelectedTag(to)
        }
        viewModelScope.launch(Dispatchers.IO) { repository.renameTag(from, to) }
    }

    fun deleteTag(tag: String) {
        val selected = selectedTag.value
        if (selected != null && tagKey(selected) == tagKey(tag)) {
            setSelectedTag(null)
        }
        viewModelScope.launch(Dispatchers.IO) { repository.deleteTag(tag) }
    }

    internal suspend fun persistPendingNote(
        newValue: Note,
        currentId: Long,
    ): Long? {
        val toSave = resolveNoteId(newValue, currentId)
        if (isNoteDeleted(toSave)) return null
        return withContext(Dispatchers.IO) { repository.upsert(toSave) }
    }

    internal fun flushPendingOnDispose(
        pending: Note?,
        currentId: Long,
    ) {
        val toSave = pending?.let { resolveNoteId(it, currentId) } ?: return
        if (isNoteDeleted(toSave)) return
        viewModelScope.launch(Dispatchers.IO) {
            if (!isNoteDeleted(toSave)) repository.upsert(toSave)
        }
    }

    @OptIn(FlowPreview::class)
    @Composable
    fun editableNote(
        initialId: Long,
        default: () -> Note,
    ): MutableState<Note> {
        var currentId by remember(initialId) { mutableLongStateOf(initialId) }

        val noteFlow = remember(currentId) { repository.noteByIdFlow(currentId) }
        val dbNote by noteFlow.collectAsStateWithLifecycle(initialValue = null)

        val localState = remember(initialId) { mutableStateOf<Note?>(null) }
        val pendingWrites = remember(initialId) { MutableStateFlow<Note?>(null) }

        // Only adopt the database copy when there is no unsaved local edit.
        // Unconditionally copying dbNote here reverted the title field to the
        // last saved value whenever a save landed mid-typing, dropping the
        // keystrokes typed since that save was enqueued.
        LaunchedEffect(dbNote, currentId) {
            val db = dbNote ?: return@LaunchedEffect
            if (localState.value == null || pendingWrites.value == null) {
                localState.value = db
            }
        }

        LaunchedEffect(initialId) {
            pendingWrites.filterNotNull().debounce(SAVE_DEBOUNCE_MS).collect { newValue ->
                val newId = persistPendingNote(newValue, currentId)
                if (newId != null && currentId == 0L && newId > 0L) {
                    currentId = newId
                    if (localState.value?.id == 0L) {
                        localState.value = localState.value?.copy(id = newId)
                    }
                }
                if (pendingWrites.value == newValue) pendingWrites.value = null
            }
        }

        // Leaving the editor inside the debounce window must not lose the
        // last edit: flush any pending write from the ViewModel scope (which
        // outlives the composition), unless the note was just deleted.
        DisposableEffect(initialId) {
            onDispose { flushPendingOnDispose(pendingWrites.value, currentId) }
        }

        return remember(initialId) {
            object : MutableState<Note> {
                override var value: Note
                    get() = localState.value ?: default()
                    set(newValue) {
                        localState.value = newValue
                        pendingWrites.value = newValue
                    }

                override fun component1(): Note = value

                override fun component2(): (Note) -> Unit = { value = it }
            }
        }
    }

    private data class ParsedKey(
        val content: String,
        val searchQuery: String,
        val searchIndex: Int,
    )

    private val parsedCache =
        object : LinkedHashMap<ParsedKey, AnnotatedString>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ParsedKey, AnnotatedString>): Boolean =
                size > 32
        }

    @Synchronized
    fun parseDisplay(
        content: String,
        searchQuery: String = "",
        searchIndex: Int = -1,
    ): AnnotatedString {
        val key = ParsedKey(content, searchQuery, searchIndex)
        parsedCache[key]?.let { return it }
        val parsed =
            parseMarkdown(
                content,
                showMarkers = false,
                process = false,
                softWrap = false,
                searchQuery = searchQuery,
                searchIndex = searchIndex,
            )
        parsedCache[key] = parsed
        return parsed
    }

    fun searchResultsCount(
        content: String,
        searchText: String,
    ): Int {
        if (searchText.isEmpty()) return 0
        val text = parseDisplay(content).text
        return Regex(Regex.escape(searchText), RegexOption.IGNORE_CASE).findAll(text).count()
    }

    /** Share request carrying the exported markdown and its output URI. */
    data class NoteShare(
        val uri: Uri,
        val markdown: String,
    )

    private val _shareRequests = MutableSharedFlow<NoteShare>(extraBufferCapacity = 1)
    val shareRequests: SharedFlow<NoteShare> = _shareRequests.asSharedFlow()

    // Best-effort import of external files: any failure mode means "skip this
    // file" per this function's contract, and each failure is logged below.
    @Suppress("TooGenericExceptionCaught")
    fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            var anyFailed = false
            uris.forEach { uri ->
                if (!LaunchIntentContract.isAllowedExternalUri(ctx, uri)) {
                    anyFailed = true
                    return@forEach
                }
                try {
                    val content = readBoundedText(ctx, uri, MAX_IMPORT_BYTES)
                    if (content != null) {
                        val name = IntentHelper.getFileName(ctx, uri) ?: ctx.getString(R.string.untitled)
                        repository.upsert(Note(0, name, content))
                    } else {
                        Log.status(TAG, "skipping oversized import (> $MAX_IMPORT_BYTES bytes): $uri")
                        anyFailed = true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.error(TAG, "Error importing file: $uri", e)
                    anyFailed = true
                }
            }
            if (anyFailed) AppMessages.show(ctx.getString(R.string.import_file_failed))
        }
    }

    // Best-effort share export: disk/provider errors log and notify the user
    // rather than crashing viewModelScope or failing silently.
    @Suppress("TooGenericExceptionCaught")
    fun requestShare(note: Note) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val share =
                withContext(Dispatchers.IO) {
                    try {
                        val markdown = exportNoteMarkdown(ctx, note)
                        val uri = markdownCacheUri(ctx, note, markdown)
                        NoteShare(uri, markdown)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.error(TAG, "Error preparing note share", e)
                        null
                    }
                }
            if (share != null) {
                _shareRequests.emit(share)
            } else {
                AppMessages.show(ctx.getString(R.string.share_note_failed))
            }
        }
    }

    private val _externalOpens = MutableStateFlow<List<String>>(emptyList())
    val externalOpens: StateFlow<List<String>> = _externalOpens.asStateFlow()

    private val _noteOpens = MutableStateFlow<List<Long>>(emptyList())
    val noteOpens: StateFlow<List<Long>> = _noteOpens.asStateFlow()

    fun openBySyncId(syncId: String) {
        if (syncId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val note = repository.getBySyncId(syncId)
            if (note != null && !note.deleted) {
                _noteOpens.update { it + note.id }
            }
        }
    }

    fun consumeNoteOpen(noteId: Long) {
        _noteOpens.update { it.filterNot { id -> id == noteId } }
    }

    fun openExternal(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val strings = uris.map { it.toString() }
        _externalOpens.update { it + strings }
    }

    fun consumeExternal(uri: String) {
        _externalOpens.update { it.filterNot { existing -> existing == uri } }
    }

    /** Title and text read from an externally shared note file. */
    data class ExternalNoteContent(
        val title: String,
        val content: String,
    )

    // Best-effort read of an external note: any failure mode means null per
    // this function's contract, and the failure is logged below.
    @Suppress("TooGenericExceptionCaught")
    suspend fun readExternal(uriString: String): ExternalNoteContent? =
        withContext(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            try {
                val uri = uriString.toUri()
                if (!LaunchIntentContract.isAllowedExternalUri(ctx, uri)) return@withContext null
                // Bounded like imports: an arbitrary shared file must not OOM the
                // editor via readText(). Oversized reads return null, which the
                // caller surfaces as the existing "couldn't open file" message.
                val content =
                    readBoundedText(ctx, uri, MAX_IMPORT_BYTES)
                        ?: return@withContext null
                val name = IntentHelper.getFileName(ctx, uri) ?: ctx.getString(R.string.untitled)
                ExternalNoteContent(name.removeSuffix(".markdown").removeSuffix(".md"), content)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Error reading external note: $uriString", e)
                null
            }
        }

    // Best-effort save to an external note: any failure mode means false per
    // this function's contract, and the failure is logged below.
    @Suppress("TooGenericExceptionCaught")
    fun saveExternal(
        uriString: String,
        content: String,
        onResult: (Boolean) -> Unit,
    ) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    try {
                        val uri = uriString.toUri()
                        if (!LaunchIntentContract.isAllowedExternalUri(ctx, uri)) return@withContext false
                        ctx.contentResolver.openOutputStream(uri, "wt")?.use {
                            it.write(content.toByteArray())
                        } ?: return@withContext false
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.error(TAG, "Error saving external note: $uriString", e)
                        false
                    }
                }
            onResult(ok)
        }
    }

    fun addExternalToApp(
        title: String,
        content: String,
        onAdded: (Long) -> Unit,
    ) {
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) { repository.upsert(Note(0, title, content)) }
            onAdded(id)
        }
    }

    /** Constants for NotesViewModel. */
    companion object {
        private const val TAG = "NotesViewModel"
        private const val KEY_SEARCH_QUERY = "search_query"
        private const val KEY_SELECTED_TAG = "selected_tag"
        internal const val SAVE_DEBOUNCE_MS = 300L
        private const val SEARCH_DEBOUNCE_MS = 150L

        // Largest importable file: readText() on an arbitrary shared file is an
        // OOM vector, and a multi-MB note would also wedge the Room row and the
        // export/share path. Oversized files are skipped, never truncated.
        private const val MAX_IMPORT_BYTES = 1_000_000
    }
}

/** Factory for constructing [NotesViewModel] with the repository and SavedStateHandle. */
class NotesViewModelFactory(
    private val application: Application,
    private val repository: NotesRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(
        modelClass: Class<T>,
        extras: CreationExtras,
    ): T {
        require(modelClass.isAssignableFrom(NotesViewModel::class.java)) { "Unexpected ViewModel class: $modelClass" }
        return NotesViewModel(application, repository, extras.createSavedStateHandle()) as T
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(NotesViewModel::class.java)) { "Unexpected ViewModel class: $modelClass" }
        return NotesViewModel(application, repository) as T
    }
}

private fun resolveNoteId(
    note: Note,
    currentId: Long,
): Note = if (note.id == 0L && currentId != 0L) note.copy(id = currentId) else note

// Reads at most [maxBytes] from [uri]; null when the stream is missing or
// larger (callers skip oversized files instead of OOMing on readText()).
private fun readBoundedText(
    ctx: Application,
    uri: Uri,
    maxBytes: Int,
): String? {
    ctx.contentResolver.openInputStream(uri)?.use { stream ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8_192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }
    return null
}
