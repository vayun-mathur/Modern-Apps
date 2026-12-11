package com.vayunmathur.health.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedCard
import com.vayunmathur.library.ui.SwappedContent
import com.vayunmathur.library.ui.Text

/**
 * A form row that opens a picker screen instead of the keyboard.
 *
 * Deliberately a row rather than a read-only [com.vayunmathur.library.ui.LabeledTextField]. A text
 * field that cannot be typed into has to be disabled to stop it taking focus and raising the IME,
 * and a disabled field greys out its contents — so a vaccine the user has already chosen would
 * render as though it were unavailable. The chevron also says "this opens something", which a text
 * field does not.
 */
@Composable
fun PickerField(
    label: String,
    value: String,
    placeholder: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClear: (() -> Unit)? = null,
) {
    val clearLabel = stringResource(R.string.a11y_clear_field, label)
    OutlinedCard(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        ListItem(
            overlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            headlineContent = {
                if (value.isNotBlank()) {
                    Text(value, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(
                        placeholder,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            trailingContent = {
                val clearAction = if (enabled && value.isNotBlank()) onClear else null
                SwappedContent(state = clearAction != null) { showClear ->
                    if (showClear && clearAction != null) {
                        IconButton(
                            onClick = clearAction,
                            modifier = Modifier.semantics { contentDescription = clearLabel },
                        ) { IconClose() }
                    } else {
                        IconChevronRight()
                    }
                }
            },
        )
    }
}
