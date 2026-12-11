package com.vayunmathur.parentalcontrols.platform

import android.content.Context
import com.vayunmathur.parentalcontrols.data.ParentalControlsPrefs

/**
 * The device-wide "Controls for this phone" master switch.
 *
 * Kept in [ParentalControlsPrefs] rather than Room: like [LimitState] it must be readable from a
 * broadcast receiver before any coroutine exists, and it gates enforcement at the top of
 * [Enforcer.reconcile]. When off, nothing is blocked and no observers are armed. Defaults to on
 * so a freshly provisioned device enforces the parent's rules immediately.
 */
object SupervisionMaster {
    fun isEnabled(context: Context): Boolean = ParentalControlsPrefs.get(context).isControlsEnabled()

    fun setEnabled(
        context: Context,
        enabled: Boolean,
    ) {
        ParentalControlsPrefs.get(context).setControlsEnabled(enabled)
    }
}
