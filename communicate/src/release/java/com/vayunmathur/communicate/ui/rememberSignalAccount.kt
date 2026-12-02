package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable

/** Signal account state: never registered in release. */
@Composable
internal fun rememberSignalAccount(): LineAccountState = LineAccountState(false, null) {}
