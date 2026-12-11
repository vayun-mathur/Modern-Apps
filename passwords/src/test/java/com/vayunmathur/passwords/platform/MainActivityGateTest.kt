package com.vayunmathur.passwords.platform

import android.view.WindowManager
import com.vayunmathur.passwords.MainActivity
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityGateTest {

    @Before fun setUp() = FakeAndroidKeyStore.install()

    @Test fun mainActivityWaitsAtBiometricGate() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        controller.create()
        val activity = controller.get()
        // Composition is deliberately held back (autoSetContent = false) until
        // the biometric gate passes: creating the activity must neither finish
        // it nor render the vault before unlock.
        assertEquals(false, activity.isFinishing)
        assertEquals(false, activity.isDestroyed)
        // FLAG_SECURE is applied before content so vault secrets cannot leak to Recents.
        assertTrue((activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)
        controller.pause().stop().destroy()
    }
}
