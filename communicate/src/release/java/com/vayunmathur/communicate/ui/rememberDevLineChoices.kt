package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.communicate.data.LineChoice

/** No dev-only line choices in release. */
@Composable
internal fun rememberDevLineChoices(): List<LineChoice> = emptyList()
