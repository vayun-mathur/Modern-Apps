package com.vayunmathur.auto.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.domain.CarUiFormatters
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Inline toggleable DTMF keypad overlay inside [CarInCallScreen] for voicemail
 * and IVR menus: displays entered dial tones, 3×4 car-sized keys with T9
 * sub-labels, and a Hide keypad button.
 */
@Composable
fun CarInCallKeypadOverlay(
    dtmfDigits: String,
    onDigit: (Char) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    Surface(
        modifier = modifier.widthIn(max = 520.dp).fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = palette.cardSurfaceElevated,
        border = BorderStroke(1.dp, palette.divider),
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = dtmfDigits.ifBlank { stringResource(R.string.car_call_keypad_title) },
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (dtmfDigits.isBlank()) palette.secondaryText else palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = onClose,
                    shape = RoundedCornerShape(percent = 50),
                    color = palette.cardSurface,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.car_call_hide_keypad),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.primaryText,
                            maxLines = 1,
                        )
                    }
                }
            }
            for (row in DTMF_ROWS) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (digit in row) {
                        val letters = CarUiFormatters.t9Letters(digit)
                        Surface(
                            onClick = { onDigit(digit.first()) },
                            shape = RoundedCornerShape(14.dp),
                            color = palette.cardSurface,
                            modifier = Modifier.weight(1f).height(54.dp),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = digit,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.primaryText,
                                    maxLines = 1,
                                )
                                if (letters.isNotEmpty()) {
                                    Text(
                                        text = letters,
                                        fontSize = 10.sp,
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

private val DTMF_ROWS =
    listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf("*", "0", "#"),
    )
