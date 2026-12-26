package com.vayunmathur.things.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.things.intents.PermissionsRationaleIntent
import com.vayunmathur.things.ui.ThingsE2eHarness.NO_DEVICES
import com.vayunmathur.things.ui.ThingsE2eHarness.RATIONALE_BODY_SNIPPET
import com.vayunmathur.things.ui.ThingsE2eHarness.RATIONALE_DONE
import com.vayunmathur.things.ui.ThingsE2eHarness.RATIONALE_TITLE
import com.vayunmathur.things.ui.ThingsE2eHarness.RATIONALE_USAGE_SNIPPET
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E entry-point tests: MainActivity launch past the consolidated permission gate
 * plus exported [PermissionsRationaleActivity] intent modes (`SHOW_RATIONALE`, `VIEW_USAGE`,
 * and untrusted action/extra fallback).
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun setUp() {
        ThingsE2eHarness.resetState()
    }

    @After
    fun tearDown() {
        ThingsE2eHarness.resetState()
    }

    @Test
    fun launch_grantsPermissions_showsHome() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun permissionsRationaleActivity_showRationaleMode_rendersAndDoneCloses() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        val intent =
            Intent(PermissionsRationaleIntent.ACTION_SHOW_PERMISSIONS_RATIONALE).apply {
                setClassName(ThingsE2eHarness.packageName, PermissionsRationaleActivity::class.java.name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ThingsE2eHarness.targetContext.startActivity(intent)

        ThingsE2eHarness.waitText(RATIONALE_TITLE)
        ThingsE2eHarness.waitTextContains(RATIONALE_BODY_SNIPPET)
        ThingsE2eHarness.clickText(RATIONALE_DONE)

        ThingsE2eHarness.waitTextGone(RATIONALE_TITLE)
        ThingsE2eHarness.waitText(NO_DEVICES)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun permissionsRationaleActivity_viewUsageMode_rendersUsageCopyAndDoneCloses() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        val intent =
            Intent(PermissionsRationaleIntent.ACTION_VIEW_PERMISSION_USAGE).apply {
                addCategory(PermissionsRationaleIntent.CATEGORY_HEALTH_PERMISSIONS)
                setClassName(ThingsE2eHarness.packageName, PermissionsRationaleActivity::class.java.name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ThingsE2eHarness.targetContext.startActivity(intent)

        ThingsE2eHarness.waitText(RATIONALE_TITLE)
        ThingsE2eHarness.waitTextContains(RATIONALE_USAGE_SNIPPET)
        ThingsE2eHarness.clickText(RATIONALE_DONE)

        ThingsE2eHarness.waitTextGone(RATIONALE_TITLE)
        ThingsE2eHarness.waitText(NO_DEVICES)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun permissionsRationaleActivity_unexpectedActionWithExtras_ignoresExtrasAndFallsBack() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        val injectedText = "UNTRUSTED_EXTRA_PAYLOAD"
        val intent =
            Intent("com.example.UNEXPECTED_ACTION").apply {
                setClassName(ThingsE2eHarness.packageName, PermissionsRationaleActivity::class.java.name)
                putExtra("title", injectedText)
                putExtra("body", injectedText)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ThingsE2eHarness.targetContext.startActivity(intent)

        ThingsE2eHarness.waitText(RATIONALE_TITLE)
        ThingsE2eHarness.waitTextContains(RATIONALE_BODY_SNIPPET)
        assertNull(
            "untrusted extra leaked into UI",
            ThingsE2eHarness.device.findObject(By.textContains(injectedText)),
        )
        ThingsE2eHarness.clickText(RATIONALE_DONE)
        ThingsE2eHarness.waitText(NO_DEVICES)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }
}
