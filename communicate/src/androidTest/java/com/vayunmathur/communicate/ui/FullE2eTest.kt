package com.vayunmathur.communicate.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches Communicate, grants every requested permission, and
 * verifies startup loading resolves onto the Messages tab, then visits Dialer
 * and Call logs tabs and returns to Messages.
 *
 * Every surface label matches `communicate/src/main/res/values/strings.xml`:
 * a fresh emulator may not hold the default SMS/phone roles, so each tab
 * deterministically renders its honest default-app gate or its live/empty state.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private val harness = CommunicateE2eHarness()

    @Test
    fun launch_grantsPermissions_showsMessagesAndSiblingTabs() {
        harness.launch()

        harness.waitAny(*CommunicateE2eHarness.MESSAGES_SURFACES)

        harness.clickText(CommunicateE2eHarness.DIALER_TAB)
        harness.waitAny(*CommunicateE2eHarness.DIALER_SURFACES)

        harness.clickText(CommunicateE2eHarness.CALL_LOGS_TAB)
        harness.waitAny(*CommunicateE2eHarness.CALL_LOG_SURFACES)

        harness.clickText(CommunicateE2eHarness.MESSAGES_TAB)
        harness.waitAny(*CommunicateE2eHarness.MESSAGES_SURFACES)

        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
