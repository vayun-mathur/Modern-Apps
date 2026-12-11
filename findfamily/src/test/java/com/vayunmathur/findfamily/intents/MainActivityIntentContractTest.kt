package com.vayunmathur.findfamily.intents

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.MainActivity
import com.vayunmathur.findfamily.notifications.EXTRA_NOSHOW_USER_ID
import com.vayunmathur.findfamily.notifications.EXTRA_NOSHOW_WAYPOINT_ID
import com.vayunmathur.findfamily.ui.dialogs.encodeBase26
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Validation tests for [MainActivityIntentContract]. */
@RunWith(AndroidJUnit4::class)
class MainActivityIntentContractTest {
    @Test
    fun parseAddDeepLinkAcceptsValidBase26Invite() {
        val expectedId = 123_456L
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("findfamily://add/${expectedId.encodeBase26()}"))
        assertEquals(expectedId, MainActivityIntentContract.parseAddDeepLink(intent)?.id)
    }

    @Test
    fun parseAddDeepLinkNormalizesLowercaseAndIgnoresLegacyQuery() {
        val expectedId = 42L
        val lower = expectedId.encodeBase26().lowercase()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("findfamily://add/$lower?k=legacy-fp"))
        assertEquals(expectedId, MainActivityIntentContract.parseAddDeepLink(intent)?.id)
    }

    @Test
    fun parseAddDeepLinkRejectsMalformedOrMultiSegmentUris() {
        val badUris =
            listOf(
                "findfamily://add/",
                "findfamily://add/A",
                "findfamily://add/123",
                "findfamily://add/extra/CD",
                "findfamily://other/CD",
                "https://maproj.org/add/CD",
                "findfamily://add/${"Z".repeat(20)}",
            )
        for (raw in badUris) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(raw))
            assertNull(MainActivityIntentContract.parseAddDeepLink(intent), "expected null for $raw")
        }
        assertNull(MainActivityIntentContract.parseAddDeepLink(null))
    }

    @Test
    fun parseNoShowTargetValidatesPositiveIds() {
        val valid =
            Intent().apply {
                putExtra(EXTRA_NOSHOW_USER_ID, 77L)
                putExtra(EXTRA_NOSHOW_WAYPOINT_ID, 5L)
            }
        assertEquals(77L to 5L, MainActivityIntentContract.parseNoShowTarget(valid))

        val withoutWaypoint =
            Intent().apply {
                putExtra(EXTRA_NOSHOW_USER_ID, 77L)
                putExtra(EXTRA_NOSHOW_WAYPOINT_ID, -1L)
            }
        assertEquals(77L to null, MainActivityIntentContract.parseNoShowTarget(withoutWaypoint))

        val invalidUser =
            Intent().apply {
                putExtra(EXTRA_NOSHOW_USER_ID, 0L)
            }
        assertNull(MainActivityIntentContract.parseNoShowTarget(invalidUser))
    }

    @Test
    fun parseUwbPeerIdValidatesPositivePeerId() {
        val valid = Intent().apply { putExtra(MainActivity.EXTRA_UWB_PEER_ID, 99L) }
        assertEquals(99L, MainActivityIntentContract.parseUwbPeerId(valid))

        val zero = Intent().apply { putExtra(MainActivity.EXTRA_UWB_PEER_ID, 0L) }
        assertNull(MainActivityIntentContract.parseUwbPeerId(zero))

        val negative = Intent().apply { putExtra(MainActivity.EXTRA_UWB_PEER_ID, -5L) }
        assertNull(MainActivityIntentContract.parseUwbPeerId(negative))
    }
}
