package com.vayunmathur.watch.wear.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.wearlink.watchfaces.WearWatchFacesProtocol
import com.vayunmathur.library.wearlink.watchfaces.pickerCandidates

/**
 * Opens the system watch-face picker for one face, on the watch.
 *
 * There is no public API by which a third-party app sets the current
 * face, so this never tries: it hands the requested component to the
 * documented live-wallpaper change surface
 * ([WearWatchFacesProtocol.ACTION_CHANGE_LIVE_WALLPAPER] with the
 * flattened component as the live-wallpaper extra), which Wear OS
 * routes to its system face picker/preview, and the user confirms the
 * switch there. When that surface does not resolve on this build it
 * falls back to the plain live-wallpaper chooser. Only candidates that
 * actually resolve are started; when none does, the caller falls back
 * to the Watch app's own face list (whose taps retry this opener), so
 * the flow never fires an intent into a disabled or absent component —
 * in particular it never targets the stock Create Watch Face (rwf)
 * editor, whose disabled state is the suspected cause of the hanging
 * system "Add new" entry.
 */
object FacePickerOpener {

    /** Intent for one picker [candidate] action, with its component extra when it carries one. */
    fun intentFor(action: String, componentExtra: String?): Intent =
        Intent(action).apply {
            if (componentExtra != null) {
                putExtra(
                    WearWatchFacesProtocol.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName.unflattenFromString(componentExtra),
                )
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /**
     * Start the first resolving system candidate for [component]
     * (empty component means the plain picker). True when a system
     * surface was started; false means the caller should show the
     * in-app face list instead.
     */
    fun open(context: Context, component: String): Boolean {
        val pm = context.packageManager
        for (candidate in pickerCandidates(component)) {
            val intent = intentFor(candidate.action, candidate.componentExtra)
            val resolves = runCatching { pm.resolveActivity(intent, 0) }.getOrNull() != null
            if (!resolves) continue
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }
}
