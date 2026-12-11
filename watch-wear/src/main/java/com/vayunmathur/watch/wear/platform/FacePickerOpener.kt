package com.vayunmathur.watch.wear.platform

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.watchfaces.PickerCandidate
import com.vayunmathur.library.wearlink.watchfaces.WearWatchFacesProtocol
import com.vayunmathur.library.wearlink.watchfaces.pickerCandidates

/**
 * Opens the stock system watch-face picker for one face, on the watch.
 *
 * There is no public API by which a third-party app sets the current
 * face, so this never tries: it fires an explicit-component
 * [WearWatchFacesProtocol.ACTION_CHANGE_LIVE_WALLPAPER] intent
 * addressed to the sysui all-faces picker
 * ([WearWatchFacesProtocol.SYSTEM_PICKER_COMPONENT], the stock
 * `WatchFacePickerAllFacesActivity` that is the default handler for
 * that action on Wear OS), carrying the requested face as the
 * [WearWatchFacesProtocol.EXTRA_LIVE_WALLPAPER_COMPONENT] extra
 * (a [ComponentName], for preselection). The user therefore lands in
 * the same scrollable all-faces list the stock flow opens — every
 * installed face, this app's included — and confirms the switch
 * there. An implicit `ACTION_CHANGE_LIVE_WALLPAPER` is never fired:
 * on-device it resolves to a per-face editor (the Photos watch-face
 * editor was observed), whose list holds none of the enumerated
 * faces. When the explicit sysui picker does not resolve on this
 * build, the fallback is the plain live-wallpaper chooser. Only
 * candidates that actually resolve are started; when none does, the
 * caller falls back to the Watch app's own face list (whose taps
 * retry this opener), so the flow never fires an intent into a
 * disabled or absent component — in particular it never targets the
 * stock Create Watch Face (rwf) editor, whose disabled state is the
 * suspected cause of the hanging system "Add new" entry.
 */
object FacePickerOpener {
    private const val TAG = "FacePickerOpener"

    /** Intent for one picker [candidate]: explicit component first, then its extra. */
    fun intentFor(candidate: PickerCandidate): Intent =
        Intent(candidate.action).apply {
            candidate.explicitComponent
                ?.let { ComponentName.unflattenFromString(it) }
                ?.let { component = it }
            candidate.componentExtra
                ?.let { ComponentName.unflattenFromString(it) }
                ?.let {
                    putExtra(WearWatchFacesProtocol.EXTRA_LIVE_WALLPAPER_COMPONENT, it)
                }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /**
     * Start the first resolving system candidate for [component]
     * (empty component means the plain picker). True when a system
     * surface was started; false means the caller should show the
     * in-app face list instead.
     */
    fun open(
        context: Context,
        component: String,
    ): Boolean {
        val pm = context.packageManager
        for (candidate in pickerCandidates(component)) {
            val intent = intentFor(candidate)
            // Never allow an explicit-component candidate to degrade into an
            // implicit live-wallpaper change intent if unflatten fails.
            val explicitOk = candidate.explicitComponent == null || intent.component != null
            if (explicitOk && resolves(pm, intent) && startCandidate(context, intent)) return true
        }
        return false
    }

    private fun resolves(
        pm: PackageManager,
        intent: Intent,
    ): Boolean =
        try {
            val resolved =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.resolveActivity(intent, 0)
                }
            resolved != null
        } catch (e: SecurityException) {
            Log.status(TAG, "Picker candidate resolve denied for ${intent.action}", e)
            false
        }

    private fun startCandidate(
        context: Context,
        intent: Intent,
    ): Boolean =
        try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.status(TAG, "Picker candidate missing for ${intent.action}", e)
            false
        } catch (e: SecurityException) {
            Log.status(TAG, "Picker candidate launch denied for ${intent.action}", e)
            false
        }
}
