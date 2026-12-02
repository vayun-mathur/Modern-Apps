package com.vayunmathur.communicate.ui

import android.content.Context
import androidx.compose.runtime.Composable

/** No dev-only sync services in release. */
@Composable
internal fun LineSyncEffects(
    context: Context,
    waSignedIn: Boolean,
    sigSignedIn: Boolean,
) = Unit
