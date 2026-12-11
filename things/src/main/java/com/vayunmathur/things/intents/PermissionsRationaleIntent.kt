package com.vayunmathur.things.intents

import android.content.Intent
import com.vayunmathur.library.log.Log

/**
 * Validated contract for the exported [com.vayunmathur.things.ui.PermissionsRationaleActivity]
 * and its `ViewPermissionUsageActivity` alias.
 *
 * Only the two Health Connect system actions are recognized; all extras and data URIs from the
 * incoming [Intent] are ignored so untrusted callers cannot inject content into the rationale UI.
 */
object PermissionsRationaleIntent {
    private const val TAG = "PermissionsRationaleIntent"

    /** Health Connect rationale action declared in the manifest. */
    const val ACTION_SHOW_PERMISSIONS_RATIONALE =
        "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE"

    /** System permission-usage action declared on `ViewPermissionUsageActivity`. */
    const val ACTION_VIEW_PERMISSION_USAGE = Intent.ACTION_VIEW_PERMISSION_USAGE

    /** Health permissions category paired with [ACTION_VIEW_PERMISSION_USAGE]. */
    const val CATEGORY_HEALTH_PERMISSIONS = "android.intent.category.HEALTH_PERMISSIONS"

    /** Which rationale copy the activity should present. */
    enum class Mode {
        SHOW_RATIONALE,
        VIEW_USAGE,
    }

    /** Validated payload consumed by [com.vayunmathur.things.ui.PermissionsRationaleActivity]. */
    data class Request(
        val mode: Mode,
    )

    /** Parses and validates an incoming launch [Intent] into a safe [Request]. */
    fun parse(intent: Intent?): Request {
        val action = intent?.action
        return when {
            action == ACTION_VIEW_PERMISSION_USAGE &&
                intent.hasCategory(CATEGORY_HEALTH_PERMISSIONS) -> Request(Mode.VIEW_USAGE)
            action == ACTION_SHOW_PERMISSIONS_RATIONALE -> Request(Mode.SHOW_RATIONALE)
            action == null -> Request(Mode.SHOW_RATIONALE)
            else -> {
                Log.status(TAG, "Ignoring unexpected rationale intent action=$action")
                Request(Mode.SHOW_RATIONALE)
            }
        }
    }
}
