package com.vayunmathur.auto.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.domain.CarUiFormatters
import com.vayunmathur.auto.platform.PhoneContactItem
import com.vayunmathur.library.ui.IconBackspace
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * 3×4 car-sized dialpad pane inside [CarPhoneScreen]: live formatted phone
 * readout, matching contact banner, `52dp` backspace, rounded T9 keypad tiles
 * with letter sub-labels, and a prominent green Call pill.
 */
@Composable
fun CarPhoneDialpadPane(
    onPlaceCall: (String) -> Unit,
    modifier: Modifier = Modifier,
    contacts: List<PhoneContactItem> = emptyList(),
) {
    val palette = LocalCarPalette.current
    var number by remember { mutableStateOf("") }
    val formatted = remember(number) { CarUiFormatters.formatDialedNumber(number) }
    val match =
        remember(number, contacts) {
            CarUiFormatters.findMatchingContact(
                digits = number,
                contacts = contacts,
                numberOf = { it.number },
                nameOf = { it.name },
            )
        }
    val backspaceLabel = stringResource(R.string.car_phone_backspace)
    val callLabel = stringResource(R.string.car_phone_place_call)

    Row(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (match != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.cardSurfaceElevated,
                    border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.5f)),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(role = Role.Button, onClick = { onPlaceCall(match.number) }),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CarContactAvatar(displayName = match.name, size = 40.dp)
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = match.name,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = CarUiFormatters.formatDialedNumber(match.number),
                                fontSize = 14.sp,
                                color = palette.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconCall(modifier = Modifier.size(20.dp), tint = palette.callAnswer)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatted.ifBlank { stringResource(R.string.car_phone_dial_placeholder) },
                    fontSize = 28.sp,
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
                        Modifier.size(52.dp).semantics {
                            contentDescription = backspaceLabel
                            role = Role.Button
                        },
                ) {
                    Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                        IconBackspace(
                            modifier = Modifier.size(24.dp),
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
                        .widthIn(min = 176.dp)
                        .height(64.dp)
                        .semantics {
                            contentDescription = callLabel
                            role = Role.Button
                        },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 28.dp).clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val fg = if (number.isNotBlank()) palette.onCallAction else palette.secondaryText.copy(alpha = 0.4f)
                    IconCall(modifier = Modifier.size(28.dp), tint = fg)
                    Text(
                        text = stringResource(R.string.car_phone_call_button),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = fg,
                        maxLines = 1,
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
                        val letters = CarUiFormatters.t9Letters(digit)
                        Surface(
                            onClick = { if (number.length < MAX_DIAL_DIGITS) number += digit },
                            shape = RoundedCornerShape(16.dp),
                            color = palette.cardSurfaceElevated,
                            border = BorderStroke(1.dp, palette.divider.copy(alpha = 0.5f)),
                            modifier = Modifier.weight(1f).height(58.dp),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = digit,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.primaryText,
                                    maxLines = 1,
                                )
                                if (letters.isNotEmpty()) {
                                    Text(
                                        text = letters,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = palette.secondaryText,
                                        maxLines = 1,
                                    )
                                }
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
