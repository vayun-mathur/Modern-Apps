package com.vayunmathur.remote.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.FilledTonalIconButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconKeyboardArrowLeft
import com.vayunmathur.library.ui.IconKeyboardArrowRight
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberHaptics
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.TvKeyCode

/** Minimalist circular D-pad with directional arrows and a central OK button. */
@Composable
fun DpadControl(
    enabled: Boolean,
    onKey: (Int, RemoteProtocol.KeyDirection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val upA11y = stringResource(R.string.a11y_dpad_up)
    val downA11y = stringResource(R.string.a11y_dpad_down)
    val leftA11y = stringResource(R.string.a11y_dpad_left)
    val rightA11y = stringResource(R.string.a11y_dpad_right)
    val selectA11y = stringResource(R.string.a11y_dpad_select)

    fun fire(code: Int) {
        haptics.keyPress()
        onKey(code, RemoteProtocol.KeyDirection.SHORT)
    }

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.size(232.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(Spacing.sm)) {
            IconButton(
                onClick = { fire(TvKeyCode.DPAD_UP) },
                enabled = enabled,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .size(64.dp)
                        .semantics { contentDescription = upA11y },
            ) {
                IconKeyboardArrowUp(modifier = Modifier.size(30.dp))
            }

            IconButton(
                onClick = { fire(TvKeyCode.DPAD_DOWN) },
                enabled = enabled,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .size(64.dp)
                        .semantics { contentDescription = downA11y },
            ) {
                IconKeyboardArrowDown(modifier = Modifier.size(30.dp))
            }

            IconButton(
                onClick = { fire(TvKeyCode.DPAD_LEFT) },
                enabled = enabled,
                modifier =
                    Modifier
                        .align(Alignment.CenterStart)
                        .size(64.dp)
                        .semantics { contentDescription = leftA11y },
            ) {
                IconKeyboardArrowLeft(modifier = Modifier.size(30.dp))
            }

            IconButton(
                onClick = { fire(TvKeyCode.DPAD_RIGHT) },
                enabled = enabled,
                modifier =
                    Modifier
                        .align(Alignment.CenterEnd)
                        .size(64.dp)
                        .semantics { contentDescription = rightA11y },
            ) {
                IconKeyboardArrowRight(modifier = Modifier.size(30.dp))
            }

            FilledTonalIconButton(
                onClick = {
                    haptics.confirm()
                    onKey(TvKeyCode.DPAD_CENTER, RemoteProtocol.KeyDirection.SHORT)
                },
                enabled = enabled,
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .size(84.dp)
                        .semantics { contentDescription = selectA11y },
            ) {
                Text(
                    text = stringResource(R.string.control_ok),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }
}
