package com.vayunmathur.things.intents

import android.content.Intent
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class PermissionsRationaleIntentTest {
    @Test
    fun `parses Health Connect rationale and permission usage intents safely`() {
        assertEquals(
            PermissionsRationaleIntent.Mode.SHOW_RATIONALE,
            PermissionsRationaleIntent.parse(null).mode,
        )
        assertEquals(
            PermissionsRationaleIntent.Mode.SHOW_RATIONALE,
            PermissionsRationaleIntent
                .parse(Intent(PermissionsRationaleIntent.ACTION_SHOW_PERMISSIONS_RATIONALE))
                .mode,
        )
        val usageIntent =
            Intent(PermissionsRationaleIntent.ACTION_VIEW_PERMISSION_USAGE).apply {
                addCategory(PermissionsRationaleIntent.CATEGORY_HEALTH_PERMISSIONS)
            }
        assertEquals(
            PermissionsRationaleIntent.Mode.VIEW_USAGE,
            PermissionsRationaleIntent.parse(usageIntent).mode,
        )
        // Missing HEALTH_PERMISSIONS category or unexpected action falls back to SHOW_RATIONALE.
        assertEquals(
            PermissionsRationaleIntent.Mode.SHOW_RATIONALE,
            PermissionsRationaleIntent
                .parse(Intent(PermissionsRationaleIntent.ACTION_VIEW_PERMISSION_USAGE))
                .mode,
        )
        assertEquals(
            PermissionsRationaleIntent.Mode.SHOW_RATIONALE,
            PermissionsRationaleIntent
                .parse(Intent("com.example.UNTRUSTED").putExtra("payload", "ignored"))
                .mode,
        )
    }
}
