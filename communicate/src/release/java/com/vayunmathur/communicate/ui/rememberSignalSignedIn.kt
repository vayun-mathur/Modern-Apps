package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable

/** Signal is never signed in in release. */
@Composable
internal fun rememberSignalSignedIn(): Boolean = false
