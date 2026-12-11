package com.vayunmathur.findfamily.intents

import android.content.Intent
import android.net.Uri
import com.vayunmathur.findfamily.MainActivity
import com.vayunmathur.findfamily.domain.AddInvite
import com.vayunmathur.findfamily.notifications.EXTRA_NOSHOW_USER_ID
import com.vayunmathur.findfamily.notifications.EXTRA_NOSHOW_WAYPOINT_ID
import com.vayunmathur.findfamily.ui.dialogs.decodeBase26

/**
 * Validated ingress contract for exported [MainActivity] intents:
 * `findfamily://add/<base26>` deep links, no-show notification targets, and
 * UWB Find Nearby notification peer IDs.
 *
 * All untrusted URI segments and intent extras are validated here so
 * [MainActivity] consumes only bounded, valid domain values.
 */
object MainActivityIntentContract {
    private const val SCHEME_FINDFAMILY = "findfamily"
    private const val HOST_ADD = "add"

    /**
     * Decodes a `findfamily://add/<base26Userid>` invite from [intent], or
     * returns null for any other or malformed intent. A `k=` query left by an
     * older invite link is ignored.
     */
    fun parseAddDeepLink(intent: Intent?): AddInvite? = parseAddDeepLinkUri(intent?.data)

    /** Pure URI parser for [parseAddDeepLink], unit-testable without an [Intent]. */
    fun parseAddDeepLinkUri(data: Uri?): AddInvite? {
        if (data == null || data.scheme != SCHEME_FINDFAMILY || data.host != HOST_ADD) return null
        val segment =
            data.pathSegments
                .takeIf { it.size == 1 }
                ?.first()
                ?.trim()
                ?.uppercase()
                ?.takeIf { it.isNotEmpty() && it.all { c -> c in 'A'..'Z' } }
                ?: return null
        val id = runCatching { segment.decodeBase26() }.getOrNull()?.takeIf { it > 0L } ?: return null
        return AddInvite(id)
    }

    /** Reads a validated positive UWB peer id from [intent], or null. */
    fun parseUwbPeerId(intent: Intent?): Long? =
        intent
            ?.takeIf { it.hasExtra(MainActivity.EXTRA_UWB_PEER_ID) }
            ?.getLongExtra(MainActivity.EXTRA_UWB_PEER_ID, -1L)
            ?.takeIf { it > 0L }

    /** Reads validated no-show notification extras into a (userId, waypointId?) pair, or null. */
    fun parseNoShowTarget(intent: Intent?): Pair<Long, Long?>? {
        val userId =
            intent
                ?.takeIf { it.hasExtra(EXTRA_NOSHOW_USER_ID) }
                ?.getLongExtra(EXTRA_NOSHOW_USER_ID, -1L)
                ?.takeIf { it > 0L }
                ?: return null
        val waypointId =
            intent
                .takeIf { it.hasExtra(EXTRA_NOSHOW_WAYPOINT_ID) }
                ?.getLongExtra(EXTRA_NOSHOW_WAYPOINT_ID, -1L)
                ?.takeIf { it > 0L }
        return userId to waypointId
    }
}
