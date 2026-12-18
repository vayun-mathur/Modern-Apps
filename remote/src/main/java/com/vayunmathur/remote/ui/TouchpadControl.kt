package com.vayunmathur.remote.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconSwipe
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberHaptics
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.TvKeyCode
import kotlin.math.abs

private const val SWIPE_THRESHOLD_PX = 64f

/** Minimalist swipe-to-navigate and tap-to-select touchpad surface. */
@Composable
fun TouchpadControl(
    enabled: Boolean,
    onKey: (Int, RemoteProtocol.KeyDirection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            modifier
                .fillMaxWidth()
                .height(232.dp)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onTap = {
                            haptics.confirm()
                            onKey(TvKeyCode.DPAD_CENTER, RemoteProtocol.KeyDirection.SHORT)
                        },
                    )
                }.pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    var accX = 0f
                    var accY = 0f
                    detectDragGestures(
                        onDragStart = {
                            accX = 0f
                            accY = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            accX += dragAmount.x
                            accY += dragAmount.y
                            if (abs(accX) >= SWIPE_THRESHOLD_PX && abs(accX) >= abs(accY)) {
                                val code = if (accX > 0f) TvKeyCode.DPAD_RIGHT else TvKeyCode.DPAD_LEFT
                                haptics.tick()
                                onKey(code, RemoteProtocol.KeyDirection.SHORT)
                                accX = 0f
                                accY = 0f
                            } else if (abs(accY) >= SWIPE_THRESHOLD_PX) {
                                val code = if (accY > 0f) TvKeyCode.DPAD_DOWN else TvKeyCode.DPAD_UP
                                haptics.tick()
                                onKey(code, RemoteProtocol.KeyDirection.SHORT)
                                accX = 0f
                                accY = 0f
                            }
                        },
                    )
                },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconSwipe(
                modifier = Modifier.size(32.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.touchpad_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
