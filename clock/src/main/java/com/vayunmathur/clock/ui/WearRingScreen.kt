package com.vayunmathur.clock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.vayunmathur.clock.R
import com.vayunmathur.clock.platform.RingKind
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconSnooze
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.clock.WearClockAlarm

/** Watch ringing UI rendered inside [WearRingActivity] for an active alarm or timer alert. */
@Composable
internal fun WearRingScreen(
    alert: WearRingAlert,
    onSnooze: (WearClockAlarm) -> Unit,
    onDismiss: () -> Unit,
) {
    val alarm = alert.alarm
    MaterialTheme {
        Scaffold {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colors.background),
            ) {
                ScalingLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding =
                        PaddingValues(
                            top = 32.dp,
                            bottom = 48.dp,
                            start = 10.dp,
                            end = 10.dp,
                        ),
                ) {
                    item {
                        Text(
                            stringResource(
                                if (alert.kind == RingKind.ALARM) {
                                    R.string.wear_ringing_alarm
                                } else {
                                    R.string.wear_ringing_timer
                                },
                            ),
                            style = MaterialTheme.typography.title3,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .semantics { heading() },
                        )
                    }
                    if (alert.label.isNotBlank()) {
                        item {
                            Text(
                                alert.label,
                                style = MaterialTheme.typography.body2,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            )
                        }
                    }
                    if (alert.kind == RingKind.ALARM && alarm != null) {
                        item {
                            WearFilledButton(
                                label = stringResource(R.string.wear_snooze, alarm.snoozeMinutes),
                                onClick = { onSnooze(alarm) },
                                icon = { IconSnooze(tint = LocalContentColor.current) },
                            )
                        }
                    }
                    item {
                        WearFilledButton(
                            label = stringResource(R.string.wear_dismiss),
                            onClick = onDismiss,
                            icon = { IconClose(tint = LocalContentColor.current) },
                        )
                    }
                }
            }
        }
    }
}
