package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable

/** RCS is unavailable in release (its accounts card is gated off anyway). */
@Composable
internal fun rememberRcsStatusText(): String = "Unavailable"
