package com.vayunmathur.games.wordmaker.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.IconInfo
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

@Composable
fun BonusWordsDialog(
    bonusWords: Set<String>,
    getDefinition: (String) -> List<String>,
    loadDefinition: suspend (String) -> List<String> = { getDefinition(it) },
    onDismiss: () -> Unit,
) {
    var selectedWord by rememberSaveable { mutableStateOf<String?>(null) }
    var definitionDialog by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    val showDefinitionLabel = stringResource(R.string.cd_show_definition)

    LaunchedEffect(selectedWord) {
        val word = selectedWord
        if (word == null) {
            definitionDialog = null
        } else {
            val definition = loadDefinition(word)
            if (selectedWord == word) {
                definitionDialog = word to definition
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        // The count of this puzzle's bonus words found so far (#915).
        title = {
            Text(
                text = pluralStringResource(R.plurals.bonus_words_title, bonusWords.size, bonusWords.size),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            // Plain scrolling Column, not a LazyColumn: the dialog's text slot
            // is measured with bounded height, and a lazy container nested in
            // it is a nested-scroll hazard (the launcher's TvEditMenu add-app
            // picker follows the same rule) — bonus-word lists are short.
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                // Full-height list rows (the old ~28 dp text lines were hard to hit) with a
                // visible info affordance, so it is clear a tap shows the word's definition.
                bonusWords.sorted().forEach { word ->
                    ListItem(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable(onClickLabel = showDefinitionLabel) {
                                    selectedWord = word
                                },
                        trailingContent = {
                            // Decorative: the row itself is the button.
                            IconInfo(
                                modifier = Modifier.clearAndSetSemantics {},
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        Text(
                            text = word,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.close))
            }
        },
    )
    definitionDialog?.let { (w, d) ->
        DefinitionDialog(word = w, definition = d) {
            selectedWord = null
            definitionDialog = null
        }
    }
}
