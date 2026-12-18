// SCAFFOLD SEARCH EXCEPTION: TV-only AlertDialog app-search overlay over the home grid (not a scaffold screen)
package com.vayunmathur.launcher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.launcher.platform.TvHomeState
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * TV app search overlay opened by `KEYCODE_SEARCH` on the remote.
 *
 * Filters installed TV apps live by label and launches the selected app on OK or IME Search.
 */
@Composable
fun TvSearchDialog(
    state: TvHomeState,
    onQueryChange: (String) -> Unit,
    onPickApp: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!state.showSearch) return
    val query = state.searchQuery
    val matches =
        remember(state.allInstalledApps, query) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                state.allInstalledApps
            } else {
                state.allInstalledApps.filter { it.label.contains(trimmed, ignoreCase = true) }
            }
        }
    val inputFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { inputFocus.requestFocus() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Search apps", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text(text = "Search") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions =
                        KeyboardActions(
                            onSearch = { matches.firstOrNull()?.let { onPickApp(it.packageName) } },
                        ),
                    modifier = Modifier.fillMaxWidth().focusRequester(inputFocus),
                )
                if (matches.isEmpty()) {
                    Text(
                        text = "No matching apps",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color(0xB3FFFFFF),
                    )
                } else {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        for (app in matches) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = Color(0xE6FFFFFF),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .focusable()
                                        .clickable(role = Role.Button) { onPickApp(app.packageName) }
                                        .padding(vertical = 14.dp, horizontal = 8.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(text = "Close") }
        },
    )
}
