package com.vayunmathur.cast.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** A fresh install: nothing stored yet, so every lookup answers empty. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastPrefsEmptyTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `no stored target or key on a fresh install`() =
        runTest {
            assertNull(CastPrefs.target(context))
            assertNull(CastPrefs.deviceKey(context, "fresh-tv"))
            assertFalse(CastPrefs.hasAskedNotifications(context))
        }
}
