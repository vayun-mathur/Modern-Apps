package com.vayunmathur.education.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full launch E2E test: resets persistent state, launches the app, grants every
 * requested permission, asserts it gets past the permission screen onto the
 * Learn catalog, verifies empty-progress home chrome and the Settings -> Parent
 * settings -> Back core interaction, and confirms the process stays alive.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    @Test
    fun launch_grantsPermissions_showsLearnCatalog() {
        val device = EducationE2eHarness.launchClean()

        // Empty-progress home state: Learn title, 0-day streak, 0 stars, bundled Math subject.
        EducationE2eHarness.waitText(device, EducationE2eHarness.LEARN_TITLE)
        EducationE2eHarness.waitText(device, ZERO_DAYS)
        EducationE2eHarness.waitDescContains(device, ZERO_STARS_DESC)
        EducationE2eHarness.waitText(device, MATH_SUBJECT)

        // Core interaction: with no PIN on a clean install the Settings action
        // opens Parent settings directly; verify it, then return to the catalog.
        EducationE2eHarness.openParentArea(device)
        EducationE2eHarness.waitText(device, EducationE2eHarness.PARENT_TITLE)
        EducationE2eHarness.waitText(device, NAME_LABEL)

        device.pressBack()
        assertNotNull(
            "learn catalog never reappeared after Back",
            device.wait(
                Until.findObject(By.text(EducationE2eHarness.LEARN_TITLE)),
                EducationE2eHarness.CONTENT_TIMEOUT_MS,
            ),
        )
        assertEquals(EducationE2eHarness.packageName(), device.currentPackageName)
    }

    private companion object {
        private const val ZERO_DAYS = "0 days"
        private const val ZERO_STARS_DESC = "0 stars"
        private const val MATH_SUBJECT = "Math"
        private const val NAME_LABEL = "Name"
    }
}
