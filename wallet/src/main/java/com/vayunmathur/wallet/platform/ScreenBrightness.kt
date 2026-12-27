package com.vayunmathur.wallet.platform

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager

/** Finds the hosting [Activity] from a Compose [Context], or null in non-activity previews/tests. */
tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

/**
 * Sets [Activity.getWindow] brightness to maximum (`1.0f`) and returns the
 * previous [WindowManager.LayoutParams.screenBrightness] so callers restore it on dispose.
 */
fun Activity.applyMaxScreenBrightness(): Float {
    val attrs = window.attributes
    val previous = attrs.screenBrightness
    attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
    window.attributes = attrs
    return previous
}

/** Restores [Activity.getWindow] brightness to [previous]. */
fun Activity.restoreScreenBrightness(previous: Float) {
    val attrs = window.attributes
    attrs.screenBrightness = previous
    window.attributes = attrs
}
