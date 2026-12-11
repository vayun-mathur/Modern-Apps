package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvTextField
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.TitleNote

/**
 * TV detail notes section: existing notes plus an add-a-note field,
 * mirroring the phone detail's host-supplied notes slot. The TV detail
 * page is its own host, so it supplies the notes and the add op here.
 */
@Composable
fun TvDetailNotes(notes: List<TitleNote>, onAddNote: (String) -> Unit) {
    var noteDraft by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.title_notes),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        notes.forEach { note ->
            Text(
                text = note.body,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TvTextField(
            value = noteDraft,
            onValueChange = { noteDraft = it },
            placeholder = stringResource(R.string.add_a_note),
            imeAction = ImeAction.Done,
        )
        TvButton(
            text = stringResource(R.string.save_note),
            onClick = {
                onAddNote(noteDraft.trim())
                noteDraft = ""
            },
            enabled = noteDraft.isNotBlank(),
        )
    }
}
