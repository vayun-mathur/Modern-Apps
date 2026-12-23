package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.R
import com.vayunmathur.library.ui.IconBackspace
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * 3×4 car-sized dialpad pane inside [CarPhoneScreen]: dialed-number readout,
 * backspace button, numeric keypad, and green Call button.
 */
@Composable
fun CarPhoneDialpadPane(
    onPlaceCall: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    var number by remember { mutableStateOf("") }
    val backspaceLabel = stringResource(R.string.car_phone_backspace)
    val callLabel = stringResource(R.string.car_phone_place_call)

    Row(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = number.ifBlank { stringResource(R.string.car_phone_dial_placeholder) },
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (number.isBlank()) palette.secondaryText else palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Surface(
                    onClick = { if (number.isNotEmpty()) number = number.dropLast(1) },
                    enabled = number.isNotEmpty(),
                    shape = CircleShape,
                    color = palette.cardSurfaceElevated,
                    modifier =
                        Modifier
                            .size(48.dp)
                            .semantics {
                                contentDescription = backspaceLabel
                                role = Role.Button
                            },
                ) {
                    Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                        IconBackspace(
                            modifier = Modifier.size(22.dp),
                            tint =
                                if (number.isNotEmpty()) {
                                    palette.primaryText
                                } else {
                                    palette.secondaryText.copy(alpha = 0.4f)
                                },
                        )
                    }
                }
            }
            Surface(
                onClick = { if (number.isNotBlank()) onPlaceCall(number) },
                enabled = number.isNotBlank(),
                shape = RoundedCornerShape(percent = 50),
                color = if (number.isNotBlank()) palette.callAnswer else palette.cardSurfaceElevated,
                modifier =
                    Modifier
                        .size(width = 152.dp, height = 64.dp)
                        .semantics {
                            contentDescription = callLabel
                            role = Role.Button
                        },
            ) {
                Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    IconCall(
                        modifier = Modifier.size(32.dp),
                        tint =
                            if (number.isNotBlank()) {
                                palette.onCallAction
                            } else {
                                palette.secondaryText.copy(alpha = 0.4f)
                            },
                    )
                }
            }
        }
        Column(
            modifier = Modifier.weight(1.2f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (row in DIALPAD_ROWS) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (digit in row) {
                        Surface(
                            onClick = { if (number.length < MAX_DIAL_DIGITS) number += digit },
                            shape = RoundedCornerShape(16.dp),
                            color = palette.cardSurfaceElevated,
                            modifier = Modifier.weight(1f).height(56.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = digit,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.primaryText,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val DIALPAD_ROWS =
    listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf("*", "0", "#"),
    )

private const val MAX_DIAL_DIGITS = 24
