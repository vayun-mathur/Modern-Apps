package com.vayunmathur.fooddelivery.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.fooddelivery.network.BitesAuth
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Account auth (OTP flow), signed-in profile/savings/referrals/email-verification/sign-out,
 * and restaurant loyalty join/leave E2E tests — 100% offline via [FoodDeliveryE2eHarness].
 */
@RunWith(AndroidJUnit4::class)
class AccountAndLoyaltyE2eTest {
    private val harness = FoodDeliveryE2eHarness()

    @Before
    fun setUp() {
        harness.setUp()
    }

    @After
    fun tearDown() {
        harness.tearDown()
    }

    @Test
    fun accountAuth_phoneOtpFlow_invalidStaysSignedOutAndValidSignsIn() {
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ACCOUNT_TAB)

        // Signed-out card renders with Send Code disabled until phone is entered.
        harness.waitText("Sign in to Food Delivery")
        harness.waitText("View orders and earn rewards")
        val sendBtn = harness.waitText("Send Code")
        assertFalse(
            "Send Code button should stay disabled while phone is blank",
            sendBtn.parent?.isEnabled == true && sendBtn.isEnabled,
        )

        // Enter phone number and request OTP code via fake /auth/verify_phone.
        harness.enterTextByLabel("Phone number", "5551234567")
        harness.clickClickableText("Send Code")
        harness.waitText("Verification code")
        harness.waitText("Verify")

        // Wrong OTP code keeps the user signed out.
        harness.enterTextByLabel("Verification code", "000000")
        harness.clickClickableText("Verify")
        Thread.sleep(FoodDeliveryE2eHarness.SETTLE_MS)
        assertFalse("invalid OTP must not sign the user in", BitesAuth.isLoggedIn())
        harness.waitText("Verification code")

        // Valid OTP code signs in and populates profile + savings + referrals.
        harness.enterTextByLabel("Verification code", harness.backend.validOtpCode)
        harness.clickClickableText("Verify")
        harness.waitText("Sam Rivera")
        harness.waitText("sam@example.com")
        harness.waitText("+15551234567")
        assertTrue("valid OTP must sign the user in", BitesAuth.isLoggedIn())
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun signedInAccount_profileSavingsReferralsVerificationAndSignOut() {
        harness.seedSignedIn()
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ACCOUNT_TAB)

        // Profile, savings, email verification, referrals, and platform savings render.
        harness.waitText("Sam Rivera")
        harness.waitText("sam@example.com")
        harness.waitText("Your Savings")
        harness.waitText("$12.40")
        harness.waitText("saved vs delivery apps")

        // Trigger email verification send and verify notice banner.
        harness.scrollToText("Send verification email")
        harness.clickClickableText("Send verification email")
        harness.scrollToText("Verification email sent to sam@example.com")
        assertEquals(1, harness.backend.sendVerificationEmailCount)

        // Referrals & platform savings render.
        harness.scrollToText("Referrals")
        harness.waitText("REF-SAM1")
        harness.waitText("Completed")
        harness.scrollToText("$1245.00 saved by customers")

        // Sign Out clears token and returns to signed-out auth card.
        harness.scrollToText("Sign Out")
        harness.clickClickableText("Sign Out")
        harness.scrollToTop()
        harness.waitText("Sign in to Food Delivery")
        assertFalse("Sign Out must clear BitesAuth token", BitesAuth.isLoggedIn())
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun restaurantLoyalty_joinAndLeaveUpdatesMerchantRewardsCard() {
        harness.seedSignedIn()
        val device = harness.launchDeepLink("fooddelivery://restaurant/1")

        // Initially unenrolled: shows No rewards yet + Invite code + Join.
        harness.waitText("Rewards")
        harness.waitText("No rewards yet")
        harness.enterTextByLabel("Invite code", "VIP50")
        harness.clickClickableText("Join")

        // Enrolled: shows rewards balance and Leave loyalty action.
        harness.waitText("$5.00 rewards available")
        harness.waitText("Leave loyalty")

        // Leaving removes loyalty and restores Join state.
        harness.clickClickableText("Leave loyalty")
        harness.waitText("No rewards yet")
        harness.waitText("Join")
        assertEquals(harness.packageName, device.currentPackageName)
    }
}
