package com.vayunmathur.camera.domain

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionPhotoEligibilityTest {

    private val eligible = MotionPhotoInputs(
        enabled = true,
        plainPhoto = true,
        noBake = true,
        nativeFourThree = true,
    )

    @Test
    fun onKeepsPreviousEligibleCase() {
        assertTrue(MotionPhotoEligibility.isEligible(eligible))
    }

    @Test
    fun offNeverEligibleEvenWhenEverythingElseAllows() {
        assertFalse(MotionPhotoEligibility.isEligible(eligible.copy(enabled = false)))
    }

    @Test
    fun onPreviousMatrixUnchanged() {
        assertFalse(MotionPhotoEligibility.isEligible(eligible.copy(plainPhoto = false)))
        assertFalse(MotionPhotoEligibility.isEligible(eligible.copy(noBake = false)))
        assertFalse(MotionPhotoEligibility.isEligible(eligible.copy(nativeFourThree = false)))
    }

    @Test
    fun offVetoesEveryOtherCombination() {
        for (plain in listOf(true, false)) {
            for (bake in listOf(true, false)) {
                for (ratio in listOf(true, false)) {
                    assertFalse(
                        MotionPhotoEligibility.isEligible(
                            MotionPhotoInputs(
                                enabled = false, plainPhoto = plain, noBake = bake,
                                nativeFourThree = ratio,
                            )
                        ),
                        "off must veto plain=$plain bake=$bake ratio=$ratio",
                    )
                }
            }
        }
    }
}
