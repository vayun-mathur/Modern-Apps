package com.vayunmathur.recorder.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.recorder.R

/** Fixed recording red independent of dynamic theme colors (WCAG AA contrast against white). */
val RecordButtonColor: Color = Color(0xFFD32F2F)

/**
 * Centered circular red record/stop button used on the recordings list and loading
 * screens: shows a classic concentric record mark when idle and a stop square while
 * capturing, independent of dynamic Material You colors.
 */
@Composable
fun RecordButton(
    isRecording: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(if (isRecording) R.string.stop_recording else R.string.start_recording)
    FloatingActionButton(
        onClick = onClick,
        shape = CircleShape,
        containerColor = RecordButtonColor,
        contentColor = Color.White,
        modifier =
            modifier
                .size(RECORD_BUTTON_SIZE)
                .semantics { contentDescription = description },
    ) {
        Box(
            modifier = Modifier.clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            if (isRecording) {
                IconStop(
                    modifier = Modifier.size(STOP_ICON_SIZE),
                    tint = Color.White,
                )
            } else {
                Box(
                    modifier =
                        Modifier
                            .size(RECORD_RING_SIZE)
                            .border(RECORD_RING_STROKE, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(RECORD_DOT_SIZE)
                                .background(Color.White, CircleShape),
                    )
                }
            }
        }
    }
}

private val RECORD_BUTTON_SIZE = 64.dp
private val RECORD_RING_SIZE = 28.dp
private val RECORD_RING_STROKE = 2.5.dp
private val RECORD_DOT_SIZE = 14.dp
private val STOP_ICON_SIZE = 32.dp
