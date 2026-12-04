package com.vayunmathur.launcher.sync

import android.content.Context

/** Asks the phone for fresh favorites over the conduit; false when the conduit link is not connected. */
suspend fun requestWearSync(context: Context): Boolean = WearLinkBridge.requestSync(context)
