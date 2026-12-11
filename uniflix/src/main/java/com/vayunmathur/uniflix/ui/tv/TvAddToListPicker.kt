package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvDialog
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.TvListRow
import com.vayunmathur.library.tv.TvTextField
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.data.UserList

// DIALOG LOCAL EXCEPTION: the picker files the DetailViewModel's current
// detail title into a live user-lists flow; both are in-memory screen state
// that cannot be serialised into TvRoute arguments, so it stays local to
// the TV detail screen (same pattern as the TvWatch pickers).

/** TV list picker: one row per list to file the title, plus create-and-add for a new list. */
@Composable
fun TvAddToListPicker(
    lists: List<UserList>,
    onDismiss: () -> Unit,
    onAddToList: (UserList) -> Unit,
    onCreateListAndAdd: (String) -> Unit,
) {
    var newName by rememberSaveable { mutableStateOf("") }
    val initialFocus = remember { FocusRequester() }
    val fieldFocus = remember { FocusRequester() }
    TvInitialFocus(initialFocus, key = lists.isEmpty())
    TvDialog(
        title = stringResource(R.string.add_to_list_title),
        onDismissRequest = onDismiss,
        content = {
            Column(
                modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (lists.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_lists_create_first),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                lists.forEachIndexed { index, list ->
                    TvListRow(
                        headline = list.name,
                        onClick = { onAddToList(list) },
                        modifier = if (index == 0) Modifier.focusRequester(initialFocus) else Modifier,
                    )
                }
                TvTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    placeholder = stringResource(R.string.new_list_name),
                    imeAction = ImeAction.Done,
                    focusRequester = if (lists.isEmpty()) initialFocus else fieldFocus,
                )
                TvButton(
                    text = stringResource(R.string.create_and_add),
                    onClick = { onCreateListAndAdd(newName.trim()) },
                    enabled = newName.isNotBlank(),
                )
            }
        },
        buttons = {
            TvButton(text = stringResource(UiR.string.cancel), onClick = onDismiss)
        },
    )
}
