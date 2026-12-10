package com.vayunmathur.games.wordmaker.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

@Composable
fun DefinitionDialog(word: String, definition: List<String>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = word.replaceFirstChar { it.uppercase() },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                // The bundled dictionary does not cover every word the puzzles use, so an
                // empty list is a normal outcome and has to be said out loud — otherwise the
                // tap looks like it did nothing (#627).
                if (definition.isEmpty()) {
                    Text(text = stringResource(R.string.no_definition_available))
                } else {
                    Text(text = definition.joinToString("\n\n"))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.close))
            }
        },
    )
}
