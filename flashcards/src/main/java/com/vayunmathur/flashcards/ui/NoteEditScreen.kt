package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.IconRestore
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconVisibilityOff
import com.vayunmathur.library.ui.MarkdownEditor
import com.vayunmathur.library.ui.MarkdownFormatToolbar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * The note editor, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview`. Draws a note-type dropdown, a deck picker, one
 * [MarkdownEditor] per field of the selected type, and a tags field.
 *
 * Draft edits (selected type/deck, tags, and field text keyed by field name) live in
 * `rememberSaveable` so rotation and process death never drop unsaved work, and
 * reactive updates such as toggling suspend never overwrite in-progress edits.
 */
@Composable
fun NoteEditScreen(
    state: NoteEditUiState,
    actions: NoteEditActions,
    onPickImage: (insert: (String) -> Unit) -> Unit = {},
    /** Seeds the focused field index so screenshot previews can capture the formatting toolbar. */
    initialActiveField: Int = -1,
) {
    var typeId by rememberSaveable { mutableLongStateOf(state.initialNoteTypeId) }
    var deckId by rememberSaveable { mutableLongStateOf(state.initialDeckId) }
    var tags by rememberSaveable { mutableStateOf(state.initialTags) }
    var activeField by rememberSaveable { mutableIntStateOf(initialActiveField) }
    var hasEdited by rememberSaveable { mutableStateOf(false) }
    // Field values keyed by field name so they survive note-type switches and process death.
    var values by rememberSaveable(stateSaver = StringMapSaver) {
        val initialFields = state.noteTypes.firstOrNull { it.id == state.initialNoteTypeId }?.fieldNames.orEmpty()
        mutableStateOf(
            initialFields.mapIndexed { i, name -> name to (state.initialFieldValues.getOrNull(i) ?: "") }.toMap(),
        )
    }

    fun currentFields(): List<String> = state.noteTypes.firstOrNull { it.id == typeId }?.fieldNames ?: emptyList()

    val fieldTfv = remember {
        mutableStateListOf<TextFieldValue>().apply {
            currentFields().forEach { name -> add(TextFieldValue(values[name].orEmpty())) }
        }
    }

    fun rebuildEditors() {
        val fields = currentFields()
        fieldTfv.clear()
        fields.forEach { name -> fieldTfv.add(TextFieldValue(values[name].orEmpty())) }
    }

    fun updateFieldValue(name: String, text: String) {
        hasEdited = true
        values = values + (name to text)
    }

    /** Inserts [text] at the active field's cursor (replacing any selection). */
    fun insertAtCursor(text: String) {
        val i = activeField
        if (i !in fieldTfv.indices) return
        val tfv = fieldTfv[i]
        val sel = tfv.selection
        val body = tfv.text
        val newText = body.substring(0, sel.start) + text + body.substring(sel.end)
        fieldTfv[i] = tfv.copy(text = newText, selection = TextRange(sel.start + text.length))
        updateFieldValue(currentFields()[i], newText)
    }

    /** Wraps the active field's selection in the next `{{cN::…}}` cloze. */
    fun insertCloze() {
        val i = activeField
        if (i !in fieldTfv.indices) return
        val tfv = fieldTfv[i]
        val sel = tfv.selection
        val body = tfv.text
        val next = (
            Regex("""\{\{c(\d+)::""").findAll(body)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .maxOrNull() ?: 0
            ) + 1
        val selected = body.substring(sel.start, sel.end)
        val wrapped = "{{c$next::$selected}}"
        val newText = body.substring(0, sel.start) + wrapped + body.substring(sel.end)
        fieldTfv[i] = tfv.copy(text = newText, selection = TextRange(sel.start + wrapped.length))
        updateFieldValue(currentFields()[i], newText)
    }

    // Seed from asynchronously-loaded DB state only while the user hasn't started editing;
    // also rebuild editors when noteTypes arrives after process restoration.
    LaunchedEffect(
        state.initialNoteTypeId,
        state.initialDeckId,
        state.initialFieldValues,
        state.initialTags,
        state.noteTypes,
    ) {
        if (!hasEdited) {
            typeId = state.initialNoteTypeId
            deckId = state.initialDeckId
            tags = state.initialTags
            val fields = state.noteTypes.firstOrNull { it.id == typeId }?.fieldNames ?: emptyList()
            values = fields.mapIndexed { i, name -> name to (state.initialFieldValues.getOrNull(i) ?: "") }.toMap()
            rebuildEditors()
        } else if (fieldTfv.size != currentFields().size) {
            rebuildEditors()
        }
    }

    AppScaffold(
        title = if (state.isNew) stringResource(R.string.new_card) else stringResource(R.string.edit_card),
        onNavigateBack = { actions.back() },
        actions = {
            if (!state.isNew) {
                IconButton(onClick = { actions.setSuspended(!state.isSuspended) }) {
                    if (state.isSuspended) IconRestore() else IconVisibilityOff()
                }
                IconButton(onClick = { actions.deleteNote() }) { IconDelete() }
            }
            IconButton(onClick = {
                val fields = currentFields()
                actions.save(typeId, deckId, fields.map { values[it].orEmpty() }, tags.trim())
            }) { IconSave() }
        },
        bottomBar = {
            val index = activeField
            if (index in fieldTfv.indices) {
                Column {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { onPickImage { name -> insertAtCursor("![]($name)") } }) {
                            IconImage()
                        }
                        TextButton(onClick = { insertCloze() }) {
                            Text(stringResource(R.string.insert_cloze))
                        }
                    }
                    MarkdownFormatToolbar(
                        value = fieldTfv[index],
                        onValueChange = {
                            fieldTfv[index] = it
                            updateFieldValue(currentFields()[index], it.text)
                        },
                    )
                }
            }
        },
    ) { paddingValues ->
        DesktopMaxWidthContainer(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                DropdownField(
                    label = stringResource(R.string.note_type),
                    selected = state.noteTypes.firstOrNull { it.id == typeId }?.name.orEmpty(),
                    options = state.noteTypes,
                    optionLabel = { it.name },
                    onSelect = { config ->
                        hasEdited = true
                        typeId = config.id
                        val updated = values.toMutableMap()
                        config.fieldNames.forEach { name -> updated.putIfAbsent(name, "") }
                        values = updated
                        rebuildEditors()
                        activeField = -1
                    },
                )
                DropdownField(
                    label = stringResource(R.string.deck),
                    selected = state.decks.firstOrNull { it.id == deckId }?.name.orEmpty(),
                    options = state.decks,
                    optionLabel = { it.name },
                    onSelect = { deck ->
                        deck.id?.let {
                            hasEdited = true
                            deckId = it
                        }
                    },
                )

                currentFields().forEachIndexed { index, name ->
                    if (index in fieldTfv.indices) {
                        Text(
                            name,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        MarkdownEditor(
                            value = fieldTfv[index],
                            onValueChange = {
                                fieldTfv[index] = it
                                updateFieldValue(name, it.text)
                            },
                            placeholder = name,
                            onFocusChanged = { if (it) activeField = index },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    }
                }

                OutlinedTextField(
                    value = tags,
                    onValueChange = {
                        hasEdited = true
                        tags = it
                    },
                    label = { Text(stringResource(R.string.tags)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp),
                )
            }
        }
    }
}

private val StringMapSaver: Saver<Map<String, String>, ArrayList<String>> = Saver(
    save = { map ->
        ArrayList<String>(map.size * 2).apply {
            map.forEach { (k, v) ->
                add(k)
                add(v)
            }
        }
    },
    restore = { flat ->
        buildMap {
            var i = 0
            while (i + 1 < flat.size) {
                put(flat[i], flat[i + 1])
                i += 2
            }
        }
    },
)
