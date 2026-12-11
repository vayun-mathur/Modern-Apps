package com.vayunmathur.tuner.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.platform.TunerUiState

/**
 * Chooses the instrument, which sets the analysis range and decides whether the Chord tab draws
 * a keyboard or a fret diagram.
 */
@Composable
fun InstrumentMenu(
    state: TunerUiState,
    onSelect: (String) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val selectedName = stringResource(instrumentLabel(state.instrument.familyId))
    val selectorDescription = stringResource(R.string.instrument_selector_description, selectedName)
    Box {
        TextButton(
            onClick = { expanded = true },
            modifier =
                Modifier
                    .defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET)
                    .semantics { contentDescription = selectorDescription },
        ) {
            Text(
                text = selectedName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(Modifier.clearAndSetSemantics {}) {
                IconArrowDropDown()
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            state.instruments.forEach { instrument ->
                SelectableDropdownMenuItem(
                    selected = instrument.id == state.instrument.id,
                    selectedLeadingIcon = { IconCheck() },
                    text = {
                        Text(
                            text = stringResource(instrumentLabel(instrument.familyId)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = {
                        onSelect(instrument.id)
                        expanded = false
                    },
                )
            }
        }
    }
}

/**
 * The one place adding a whole new instrument *family* needs a code change.
 *
 * A new tuning of an existing family is pure data - the UI labels it from the string letters -
 * but a JSON file cannot add a string resource, and hardcoding the name would be worse.
 */
@StringRes
internal fun instrumentLabel(familyId: String): Int =
    when (familyId) {
        "ukulele" -> R.string.instrument_ukulele
        "piano" -> R.string.instrument_piano
        else -> R.string.instrument_guitar
    }

private val MIN_TOUCH_TARGET = 48.dp
