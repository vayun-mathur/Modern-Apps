package com.vayunmathur.findfamily.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The watch system feature is the single-APK routing signal. */
class FormFactorTest {

    @Test
    fun watchFeatureMeansWatch() {
        assertTrue(FormFactor.isWatch(hasWatchSystemFeature = true))
    }

    @Test
    fun noWatchFeatureMeansPhone() {
        assertFalse(FormFactor.isWatch(hasWatchSystemFeature = false))
    }
}
