package com.vayunmathur.watch.wear.intents

import android.content.ComponentName
import android.content.Intent
import android.os.BadParcelableException
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.watchfaces.WearWatchFacesProtocol
import com.vayunmathur.library.wearlink.watchfaces.capWatchFaceText
import com.vayunmathur.watch.wear.platform.MediaControlReceiver
import com.vayunmathur.watch.wear.ui.FacePickerActivity
import com.vayunmathur.watch.wear.ui.WearMainActivity
import com.vayunmathur.watch.wear.ui.WearRoute

/**
 * Validated entry-point intent contracts for every exported and internal
 * Android component in `:watch:wear`. Entry points consume only the
 * sanitized results returned here so malformed external extras or
 * unexpected actions never crash or bypass validation.
 */
object WatchWearEntryIntents {
    private const val TAG = "WatchWearEntryIntents"

    /** Wear OS system media-controls launch action declared in the manifest. */
    const val ACTION_MEDIA_CONTROLS = "com.google.android.wearable.action.MEDIA_CONTROLS"

    /** Resolve the initial [WearRoute] from a [WearMainActivity] launch intent. */
    fun parseMainLaunch(intent: Intent?): WearRoute {
        val showFaces = readBooleanExtraSafe(intent, WearMainActivity.EXTRA_SHOW_FACES)
        return if (showFaces) WearRoute.Faces else WearRoute.Status
    }

    /** True when [intent] carries a valid launch action for [com.vayunmathur.watch.wear.ui.MediaControlsActivity]. */
    fun isSupportedMediaControlsIntent(intent: Intent?): Boolean {
        val action = intent?.action ?: return true
        return action == Intent.ACTION_MAIN || action == ACTION_MEDIA_CONTROLS
    }

    /** True when [intent] is a boot or package-replacement broadcast handled by `BootReceiver`. */
    fun isBootOrReplaceIntent(intent: Intent?): Boolean =
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> true
            else -> false
        }

    /** Map a `MediaControlReceiver` action intent to its transport op, or null if unsupported. */
    fun parseMediaControlOp(intent: Intent?): MediaControlOp? =
        when (intent?.action) {
            MediaControlReceiver.ACTION_PLAY_PAUSE -> MediaControlOp(MediaOpKind.PLAY_PAUSE)
            MediaControlReceiver.ACTION_NEXT -> MediaControlOp(MediaOpKind.SKIP_NEXT)
            MediaControlReceiver.ACTION_PREVIOUS -> MediaControlOp(MediaOpKind.SKIP_PREVIOUS)
            else -> null
        }

    /**
     * Extract and validate a watch-face flattened component (`pkg/class`) from a
     * [FacePickerActivity] trampoline intent. Malformed or oversized strings collapse
     * to empty so the opener falls back to the plain picker.
     */
    fun parseFacePickerComponent(intent: Intent?): String {
        val raw = readStringExtraSafe(intent, FacePickerActivity.EXTRA_COMPONENT) ?: return ""
        val capped = capWatchFaceText(raw, WearWatchFacesProtocol.MAX_COMPONENT_CHARS)
        if (capped.isEmpty()) return ""
        return if (ComponentName.unflattenFromString(capped) != null) capped else ""
    }

    /** True when [intent] is an expected bind/start intent for `ConduitService`. */
    fun isSupportedConduitIntent(intent: Intent?): Boolean {
        val action = intent?.action ?: return true
        return action == ConduitProtocol.ACTION
    }

    private fun readBooleanExtraSafe(
        intent: Intent?,
        key: String,
    ): Boolean {
        if (intent == null) return false
        return try {
            intent.getBooleanExtra(key, false)
        } catch (e: BadParcelableException) {
            Log.status(TAG, "Ignoring malformed boolean extra $key", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Ignoring invalid boolean extra $key", e)
            false
        } catch (e: ClassCastException) {
            Log.status(TAG, "Ignoring mistyped boolean extra $key", e)
            false
        }
    }

    private fun readStringExtraSafe(
        intent: Intent?,
        key: String,
    ): String? {
        if (intent == null) return null
        return try {
            intent.getStringExtra(key)
        } catch (e: BadParcelableException) {
            Log.status(TAG, "Ignoring malformed string extra $key", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Ignoring invalid string extra $key", e)
            null
        } catch (e: ClassCastException) {
            Log.status(TAG, "Ignoring mistyped string extra $key", e)
            null
        }
    }
}
