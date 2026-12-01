package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable

/**
 * Release variant: no WhatsApp/Signal Telecom account to register (the
 * in-app call lines are dev-only), so the telecom effects are a no-op.
 */
@Composable
internal fun AppTelecomEffects(
    context: android.content.Context,
    waSignedIn: Boolean,
    sigSignedIn: Boolean,
) = Unit
