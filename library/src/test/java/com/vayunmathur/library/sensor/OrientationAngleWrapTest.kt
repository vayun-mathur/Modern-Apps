package com.vayunmathur.library.sensor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OrientationAngleWrapTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun angleDeltaStaysInHalfOpenSignedRangeAcrossMultiTurnNegativeDeltas() {
        val manager = OrientationManager(context)
        // Previously `(to - from + 540.0) % 360.0 - 180.0` yielded -360.0 when `to - from == -1080.0`.
        assertTrue(abs(manager.angleDelta(from = 1080.0, to = 0.0)) < 1e-9)
        assertTrue(abs(manager.angleDelta(from = 750.0, to = 30.0)) < 1e-9)
        assertTrue(abs(manager.angleDelta(from = 350.0, to = 10.0) - 20.0) < 1e-9)
        assertTrue(abs(manager.angleDelta(from = 10.0, to = 350.0) - (-20.0)) < 1e-9)
        assertTrue(abs(manager.angleDelta(from = 360.0, to = -190.0) - 170.0) < 1e-9)
        for (deg in listOf(-1080.0, -540.0, -181.0, 0.0, 179.0, 540.0, 1095.0)) {
            val w = manager.wrapSigned(deg)
            assertTrue(w >= -180.0 && w < 180.0, "wrapSigned($deg) = $w out of [-180, 180)")
        }
    }
}
