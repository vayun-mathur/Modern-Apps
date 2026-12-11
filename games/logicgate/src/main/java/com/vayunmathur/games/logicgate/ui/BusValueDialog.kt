package com.vayunmathur.games.logicgate.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.logicgate.R
import com.vayunmathur.games.logicgate.domain.model.Pin
import com.vayunmathur.games.logicgate.domain.model.formatValue
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconKeyboardArrowLeft
import com.vayunmathur.library.ui.IconKeyboardArrowRight
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Sets a bus input: a −/+ stepper plus one toggle per bit. Changes apply live. */
@Composable
fun BusValueDialog(
    pin: Pin,
    value: Int,
    onValue: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var current by rememberSaveable(pin.name, pin.width) { mutableIntStateOf(value) }
    val decLabel = stringResource(R.string.lg_cd_decrease_value)
    val incLabel = stringResource(R.string.lg_cd_increase_value)

    fun set(v: Int) {
        current = v and pin.mask
        onValue(current)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.lg_done)) } },
        title = {
            Text(
                stringResource(R.string.lg_set_value, pin.name),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { set(current - 1) },
                        modifier = Modifier.semantics { contentDescription = decLabel },
                    ) { IconKeyboardArrowLeft(Modifier.clearAndSetSemantics {}) }
                    Text(
                        "${formatValue(current, pin.width)}  ·  $current",
                        style = MaterialTheme.typography.headlineSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(
                        onClick = { set(current + 1) },
                        modifier = Modifier.semantics { contentDescription = incLabel },
                    ) { IconKeyboardArrowRight(Modifier.clearAndSetSemantics {}) }
                }
                BusBitRows(
                    width = pin.width,
                    current = current,
                    onToggle = { bit -> set(current xor (1 shl bit)) },
                )
            }
        },
    )
}

@Composable
private fun BusBitRows(
    width: Int,
    current: Int,
    onToggle: (Int) -> Unit,
) {
    // Group into 4-bit nibble rows so every bit toggle keeps a >=48dp touch target on phones too.
    val rows = (width - 1 downTo 0).chunked(BITS_PER_ROW)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (bits in rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterHorizontally),
            ) {
                for (bit in bits) {
                    val on = (current shr bit) and 1 == 1
                    val bitDescription = stringResource(R.string.lg_cd_bit, bit, if (on) 1 else 0)
                    Surface(
                        onClick = { onToggle(bit) },
                        modifier =
                            Modifier
                                .size(BIT_SIZE)
                                .semantics {
                                    contentDescription = bitDescription
                                    role = Role.Checkbox
                                    toggleableState = if (on) ToggleableState.On else ToggleableState.Off
                                },
                        shape = RoundedCornerShape(Spacing.xs),
                        color =
                            if (on) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                if (on) "1" else "0",
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                    }
                }
            }
        }
    }
}

private val BIT_SIZE = 48.dp
private const val BITS_PER_ROW = 4
