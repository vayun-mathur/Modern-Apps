package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable

/** WhatsApp account state: never registered in release. */
@Composable
internal fun rememberWhatsAppAccount(): LineAccountState = LineAccountState(false, null) {}
