package com.vayunmathur.cast.intents

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.media.remotedisplay.RemoteDisplayProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastIntentContractTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `picker caller label rejects null, blank, and unknown packages`() {
        val pm = context.packageManager
        assertEquals("", CastIntentContract.resolvePickerCallerLabel(pm, null))
        assertEquals("", CastIntentContract.resolvePickerCallerLabel(pm, "   "))
        assertEquals("", CastIntentContract.resolvePickerCallerLabel(pm, "com.example.nonexistent.cast.caller"))
    }

    @Test
    fun `picker caller label resolves own installed package`() {
        val label = CastIntentContract.resolvePickerCallerLabel(context.packageManager, context.packageName)
        assertTrue(label.isNotBlank())
    }

    @Test
    fun `remote display bind validates exact service interface action`() {
        assertTrue(CastIntentContract.isRemoteDisplayBind(Intent(RemoteDisplayProvider.SERVICE_INTERFACE)))
        assertFalse(CastIntentContract.isRemoteDisplayBind(null))
        assertFalse(CastIntentContract.isRemoteDisplayBind(Intent("com.example.WRONG")))
    }
}
