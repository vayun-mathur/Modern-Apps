package com.vayunmathur.notes.platform

import android.app.Application
import android.net.Uri
import com.vayunmathur.library.log.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.AnnotatedString
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.util.IntentHelper
import com.vayunmathur.library.util.parseMarkdown
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NotesRepository
import com.vayunmathur.notes.domain.TagCount
import com.vayunmathur.notes.domain.filterIndexedNotes
import com.vayunmathur.notes.domain.noteSearchHaystack
import com.vayunmathur.notes.domain.tagCounts as countTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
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
import java.io.File

/** ViewModel owning notes list, editor, import, and share state. */
class NotesViewModel(
    application: Application,
    private val repository: NotesRepository,
) : AndroidViewModel(application) {

    private val _hasLoadedNotes = MutableStateFlow(false)

    /** Flips true once the notes DAO emits at least once; the list starts empty. */
    val hasLoadedNotes: StateFlow<Boolean> = _hasLoadedNotes.asStateFlow()

    val notes: StateFlow<List<Note>> = repository.notes
        .onEach { _hasLoadedNotes.value = true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Every tag across the live notes, most used first: the list filter row and editor autocomplete. */
    val tagCounts: StateFlow<List<TagCount>> = notes
        .map { list -> countTags(list.map { it.tags }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedTag = MutableStateFlow<String?>(null)
    val selectedTag: StateFlow<String?> = _selectedTag.asStateFlow()

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSelectedTag(tag: String?) {
        _selectedTag.value = tag
    }

    /**
     * Each note paired with its precomputed lowercase search haystack.
     * Built once per change to the note list rather than once per keystroke
     * (the contacts `ContactViewModel` pattern): scanning full note bodies
     * between frames of typing was the expensive half of list search, and
     * none of it depends on what was typed.
     */
    private val searchIndex: StateFlow<List<Pair<Note, String>>> =
        notes
            .map { all -> all.map { it to noteSearchHaystack(it) } }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The list the UI draws: [searchIndex] filtered by the debounced query
     * and the selected tag, off the main thread. Filtering used to run in
     * `remember{}` on the composition thread in `NotesListScreen`.
     */
    @OptIn(FlowPreview::class)
    val filteredNotes: StateFlow<List<Note>> = combine(
        searchIndex,
        _searchQuery.debounce(SEARCH_DEBOUNCE_MS),
        _selectedTag,
    ) { indexed, query, tag ->
        filterIndexedNotes(indexed, query, tag)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Ids deleted from the editor, so a dispose-time flush of a pending edit
    // cannot resurrect a note the user just deleted.
    private val deletedNoteIds = mutableSetOf<Long>()

    fun delete(note: Note) {
        synchronized(deletedNoteIds) { deletedNoteIds.add(note.id) }
        viewModelScope.launch(Dispatchers.IO) { repository.delete(note) }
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
    fun deleteImageIfUnreferenced(fileName: String, excludingNoteId: Long, stillReferenced: Boolean) {
        if (stillReferenced) return
        viewModelScope.launch(Dispatchers.IO) {
            if (!repository.isImageReferenced(fileName, excludingNoteId)) {
                NoteImageStore.delete(getApplication(), fileName)
            }
        }
    }

    fun renameTag(from: String, to: String) {
        viewModelScope.launch(Dispatchers.IO) { repository.renameTag(from, to) }
    }

    fun deleteTag(tag: String) {
        viewModelScope.launch(Dispatchers.IO) { repository.deleteTag(tag) }
    }

    @OptIn(FlowPreview::class)
    @Composable
    fun editableNote(initialId: Long, default: () -> Note): MutableState<Note> {
        var currentId by remember { mutableLongStateOf(initialId) }

        val noteFlow = remember(currentId) { repository.noteByIdFlow(currentId) }
        val dbNote by noteFlow.collectAsStateWithLifecycle(initialValue = null)

        val localState = remember { mutableStateOf<Note?>(null) }
        val pendingWrites = remember { MutableStateFlow<Note?>(null) }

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

        LaunchedEffect(Unit) {
            pendingWrites.filterNotNull().debounce(SAVE_DEBOUNCE_MS).collectLatest { newValue ->
                // A brand-new note keeps id 0 in local state until the flow
                // round-trips; save under the already-assigned id instead of
                // inserting a duplicate row per debounce window.
                val toSave = if (newValue.id == 0L && currentId != 0L) {
                    newValue.copy(id = currentId)
                } else {
                    newValue
                }
                val newId = withContext(Dispatchers.IO) { repository.upsert(toSave) }
                if (currentId == 0L) {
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
        DisposableEffect(Unit) {
            onDispose {
                val pending = pendingWrites.value ?: return@onDispose
                val wasDeleted = synchronized(deletedNoteIds) { pending.id in deletedNoteIds }
                if (!wasDeleted) {
                    val toSave = if (pending.id == 0L && currentId != 0L) {
                        pending.copy(id = currentId)
                    } else {
                        pending
                    }
                    viewModelScope.launch(Dispatchers.IO) { repository.upsert(toSave) }
                }
            }
        }

        return remember {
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

    private val parsedCache = object : LinkedHashMap<ParsedKey, AnnotatedString>(32, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<ParsedKey, AnnotatedString>,
        ): Boolean = size > 32
    }

    @Synchronized
    fun parseDisplay(
        content: String,
        searchQuery: String = "",
        searchIndex: Int = -1,
    ): AnnotatedString {
        val key = ParsedKey(content, searchQuery, searchIndex)
        parsedCache[key]?.let { return it }
        val parsed = parseMarkdown(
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

    fun searchResultsCount(content: String, searchText: String): Int {
        if (searchText.isEmpty()) return 0
        val text = parseDisplay(content).text
        return Regex(Regex.escape(searchText), RegexOption.IGNORE_CASE).findAll(text).count()
    }

    /** Share request carrying the exported markdown and its output URI. */
    data class NoteShare(val uri: Uri, val markdown: String)

    private val _shareRequests = MutableSharedFlow<NoteShare>(extraBufferCapacity = 1)
    val shareRequests: SharedFlow<NoteShare> = _shareRequests.asSharedFlow()

    // Reads at most [maxBytes] from [uri]; null when the stream is missing or
    // larger (callers skip oversized files instead of OOMing on readText()).
    private fun readBoundedText(ctx: Application, uri: Uri, maxBytes: Int): String? {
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

    // Best-effort import of external files: any failure mode means "skip this
    // file" per this function's contract, and each failure is logged below.
    @Suppress("TooGenericExceptionCaught")
    fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            uris.forEach { uri ->
                try {
                    val content = readBoundedText(ctx, uri, MAX_IMPORT_BYTES)
                    if (content != null) {
                        val name = IntentHelper.getFileName(ctx, uri) ?: "Imported Note"
                        repository.upsert(Note(0, name, content))
                    } else {
                        Log.status(TAG, "skipping oversized import (> $MAX_IMPORT_BYTES bytes): $uri")
                    }
                } catch (e: Exception) {
                    Log.error(TAG, "Error importing file: $uri", e)
                }
            }
        }
    }

    fun requestShare(note: Note) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val share = withContext(Dispatchers.IO) {
                val markdown = exportNoteMarkdown(ctx, note)
                val cachePath = File(ctx.cacheDir, "shared_notes")
                cachePath.mkdirs()
                val file = File(cachePath, shareMarkdownFileName(note.title))
                file.writeText(markdown)
                val uri = FileProvider.getUriForFile(
                    ctx,
                    "${ctx.packageName}.fileprovider",
                    file,
                )
                NoteShare(uri, markdown)
            }
            _shareRequests.emit(share)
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
        _externalOpens.value = _externalOpens.value + uris.map { it.toString() }
    }

    fun consumeExternal(uri: String) {
        _externalOpens.value = _externalOpens.value.filterNot { it == uri }
    }

    /** Title and text read from an externally shared note file. */
    data class ExternalNoteContent(val title: String, val content: String)

    // Best-effort read of an external note: any failure mode means null per
    // this function's contract, and the failure is logged below.
    @Suppress("TooGenericExceptionCaught")
    suspend fun readExternal(uriString: String): ExternalNoteContent? = withContext(Dispatchers.IO) {
        val ctx = getApplication<Application>()
        try {
            val uri = uriString.toUri()
            // Bounded like imports: an arbitrary shared file must not OOM the
            // editor via readText(). Oversized reads return null, which the
            // caller surfaces as the existing "couldn't open file" message.
            val content = readBoundedText(ctx, uri, MAX_IMPORT_BYTES)
                ?: return@withContext null
            val name = IntentHelper.getFileName(ctx, uri) ?: "Untitled"
            ExternalNoteContent(name.removeSuffix(".markdown").removeSuffix(".md"), content)
        } catch (e: Exception) {
            Log.error(TAG, "Error reading external note: $uriString", e)
            null
        }
    }

    // Best-effort save to an external note: any failure mode means false per
    // this function's contract, and the failure is logged below.
    @Suppress("TooGenericExceptionCaught")
    fun saveExternal(uriString: String, content: String, onResult: (Boolean) -> Unit) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openOutputStream(uriString.toUri(), "wt")?.use {
                        it.write(content.toByteArray())
                    } ?: return@withContext false
                    true
                } catch (e: Exception) {
                    Log.error(TAG, "Error saving external note: $uriString", e)
                    false
                }
            }
            onResult(ok)
        }
    }

    fun addExternalToApp(title: String, content: String, onAdded: (Long) -> Unit) {
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) { repository.upsert(Note(0, title, content)) }
            onAdded(id)
        }
    }

    /** Constants for NotesViewModel. */
    companion object {
        private const val TAG = "NotesViewModel"
        private const val SAVE_DEBOUNCE_MS = 300L
        private const val SEARCH_DEBOUNCE_MS = 150L
        // Largest importable file: readText() on an arbitrary shared file is an
        // OOM vector, and a multi-MB note would also wedge the Room row and the
        // export/share path. Oversized files are skipped, never truncated.
        private const val MAX_IMPORT_BYTES = 1_000_000
    }
}

/** Factory for constructing [NotesViewModel] with the repository. */
class NotesViewModelFactory(
    private val application: Application,
    private val repository: NotesRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(NotesViewModel::class.java)) { "Unexpected ViewModel class: $modelClass" }
        return NotesViewModel(application, repository) as T
    }
}
