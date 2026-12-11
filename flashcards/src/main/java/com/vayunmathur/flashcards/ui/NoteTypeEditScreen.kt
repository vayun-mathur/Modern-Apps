package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.vayunmathur.flashcards.R
import com.vayunmathur.flashcards.data.NoteTypeKind
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.R as UiR

@Composable
fun NoteTypeEditScreen(state: NoteTypeEditUiState, actions: NoteTypeEditActions) {
    var name by rememberSaveable { mutableStateOf(state.name) }
    var css by rememberSaveable { mutableStateOf(state.css) }
    var type by rememberSaveable { mutableIntStateOf(state.type) }
    var fields by rememberSaveable(stateSaver = StringListSaver) { mutableStateOf(state.fields) }
    var templates by rememberSaveable(stateSaver = TemplateDraftListSaver) { mutableStateOf(state.templates) }
    var hasEdited by rememberSaveable { mutableStateOf(false) }
    val builtIn = state.id in FlashcardsViewModel.BUILT_IN_NOTE_TYPE_IDS

    LaunchedEffect(state) {
        if (!hasEdited) {
            name = state.name
            css = state.css
            type = state.type
            fields = state.fields
            templates = state.templates
        }
    }

    AppScaffold(
        title = if (state.isNew) stringResource(R.string.new_note_type) else stringResource(R.string.edit_note_type),
        onNavigateBack = { actions.back() },
        actions = {
            IconButton(onClick = {
                actions.save(name.trim().ifBlank { "Note type" }, css, type, fields, templates)
            }) { IconSave() }
        },
    ) { paddingValues ->
        DesktopMaxWidthContainer(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        hasEdited = true
                        name = it
                    },
                    label = { Text(stringResource(UiR.string.name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = type == NoteTypeKind.STANDARD,
                        onClick = {
                            hasEdited = true
                            type = NoteTypeKind.STANDARD
                        },
                        label = { Text(stringResource(R.string.note_type_standard)) },
                        enabled = !builtIn,
                    )
                    FilterChip(
                        selected = type == NoteTypeKind.CLOZE,
                        onClick = {
                            hasEdited = true
                            type = NoteTypeKind.CLOZE
                            if (templates.size > 1) templates = templates.take(1)
                        },
                        label = { Text(stringResource(R.string.note_type_cloze)) },
                        enabled = !builtIn,
                    )
                }

                // Fields
                Text(
                    stringResource(R.string.fields),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 16.dp).semantics { heading() },
                )
                fields.forEachIndexed { index, fieldName ->
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = fieldName,
                            onValueChange = { updated ->
                                hasEdited = true
                                fields = fields.toMutableList().apply { this[index] = updated }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                if (index > 0) {
                                    hasEdited = true
                                    fields = fields.toMutableList().apply { add(index - 1, removeAt(index)) }
                                }
                            },
                            enabled = index > 0,
                        ) {
                            IconKeyboardArrowUp()
                        }
                        IconButton(
                            onClick = {
                                if (fields.size > 1) {
                                    hasEdited = true
                                    fields = fields.toMutableList().apply { removeAt(index) }
                                }
                            },
                            enabled = fields.size > 1,
                        ) { IconDelete() }
                    }
                }
                OutlinedButton(
                    onClick = {
                        hasEdited = true
                        fields = fields + "Field ${fields.size + 1}"
                    },
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    IconAdd()
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.add_field))
                }

                // Templates
                Text(
                    stringResource(R.string.templates),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 16.dp).semantics { heading() },
                )
                templates.forEachIndexed { index, draft ->
                    TemplateEditor(
                        draft = draft,
                        canDelete = templates.size > 1 && type != NoteTypeKind.CLOZE,
                        onChange = { updated ->
                            hasEdited = true
                            templates = templates.toMutableList().apply { this[index] = updated }
                        },
                        onDelete = {
                            hasEdited = true
                            templates = templates.toMutableList().apply { removeAt(index) }
                        },
                        fields = fields,
                        isCloze = type == NoteTypeKind.CLOZE,
                    )
                }
                if (type != NoteTypeKind.CLOZE) {
                    OutlinedButton(
                        onClick = {
                            hasEdited = true
                            templates = templates + TemplateDraft("Card ${templates.size + 1}", "{{Front}}", "{{Back}}")
                        },
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        IconAdd()
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.add_template))
                    }
                }

                if (!state.isNew && !builtIn) {
                    OutlinedButton(onClick = { actions.delete() }, modifier = Modifier.padding(top = 24.dp)) {
                        IconDelete()
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(UiR.string.delete))
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplateEditor(
    draft: TemplateDraft,
    canDelete: Boolean,
    onChange: (TemplateDraft) -> Unit,
    onDelete: () -> Unit,
    fields: List<String>,
    isCloze: Boolean,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { onChange(draft.copy(name = it)) },
                    label = { Text(stringResource(R.string.template_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.weight(1f),
                )
                if (canDelete) {
                    IconButton(onClick = onDelete) { IconDelete() }
                }
            }
            OutlinedTextField(
                value = draft.qfmt,
                onValueChange = { onChange(draft.copy(qfmt = it)) },
                label = { Text(stringResource(R.string.template_front)) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            OutlinedTextField(
                value = draft.afmt,
                onValueChange = { onChange(draft.copy(afmt = it)) },
                label = { Text(stringResource(R.string.template_back)) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            NoteTypeEditorSection(draft, fields, isCloze)
        }
    }
}

private val StringListSaver: Saver<List<String>, ArrayList<String>> = Saver(
    save = { ArrayList(it) },
    restore = { it.toList() },
)

private val TemplateDraftListSaver: Saver<List<TemplateDraft>, ArrayList<String>> = Saver(
    save = { list ->
        ArrayList<String>(list.size * 3).apply {
            list.forEach { draft ->
                add(draft.name)
                add(draft.qfmt)
                add(draft.afmt)
            }
        }
    },
    restore = { flat ->
        buildList {
            var i = 0
            while (i + 2 < flat.size) {
                add(TemplateDraft(flat[i], flat[i + 1], flat[i + 2]))
                i += 3
            }
        }
    },
)
