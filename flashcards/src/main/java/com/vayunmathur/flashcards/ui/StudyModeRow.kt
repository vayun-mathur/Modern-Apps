package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text

@Composable
fun ModeRow(
    labelRes: Int,
    value: StudyMode,
    selected: StudyMode,
    onSelect: (StudyMode) -> Unit,
) {
    val isSelected = selected == value
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(
                selected = isSelected,
                onClick = { onSelect(value) },
                role = Role.RadioButton,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Visual only: the row owns the selectable Role.RadioButton semantics and click target.
        RadioButton(selected = isSelected, onClick = null)
        Text(
            stringResource(labelRes),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
    }
}
