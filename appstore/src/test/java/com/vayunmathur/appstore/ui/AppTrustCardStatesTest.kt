package com.vayunmathur.appstore.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.security.VerificationResult
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The trust card's verification states: a verified install names
 * what was checked, and no verification yet shows the source name
 * only.
 */
@RunWith(RobolectricTestRunner::class)
class AppTrustCardStatesTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `a verified install names the checks that passed`() {
        rule.setContent {
            AppTrustCard(
                source = AppSource.FDROID,
                verification = VerificationResult.Verified("hash matches; signed by the key"),
            )
        }

        rule.onNodeWithText("Checked on install: hash matches; signed by the key")
            .assertIsDisplayed()
    }

    @Test
    fun `no verification yet shows the source name only`() {
        rule.setContent {
            AppTrustCard(
                source = AppSource.FDROID,
                verification = null,
            )
        }

        rule.onNodeWithText("F-Droid").assertIsDisplayed()
    }
}
